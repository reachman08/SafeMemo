package com.jihoon.safememo.core

import java.security.MessageDigest

/**
 * v1.5.5: 백업 가져오기 중복 방지 · 같은 ID 최신 내용 반영 · 기존 중복 정리 · 백업 순서 복원
 * — 순수 Kotlin (Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * 사용자 요청:
 *   "그리고 메모목록을 가져올때 같은 메모는 가져오지 않도록 2개씩 중복된다"
 *   "그리고 백업을 하면 내가 수정한 그대로 백업이 되고 가져오기도 똑같이 되게"
 *
 * 규칙:
 * 1. 같은 ID 가 이미 있으면
 *    - 백업 쪽 updatedAt 이 더 크면(더 최근에 수정된 내용) 그 내용으로 바꾸고 [ArchiveMergeResult.updated] 에 센다.
 *    - 그렇지 않으면(같거나 오래된 내용) 건너뛴다 — 기존 메모를 덮어쓰지 않는다.
 * 2. 다른 ID 라도 내용 지문이 같으면(제목 + 본문 + 사진 목록: 설명·사진 바이트 SHA-256) 중복으로 보고 건너뛴다.
 *    - 제목만 같고 본문·사진이 다르면 다른 메모로 둘 다 남긴다.
 *    - 제목·본문이 모두 비어 있고 사진도 없는 "빈 메모"는 내용으로 합치지 않고 ID 로만 중복을 판단한다.
 *    - 사진 바이트를 읽을 수 없으면(금고 사진 파일 손상 등) 파일 이름으로 대신 비교한다.
 * 3. 백업 파일 안에 같은 내용/같은 ID 가 두 번 들어 있어도 한 번만 가져온다.
 * 4. 기존 금고에 이미 생긴 중복 정리([planDuplicateCleanup])는 같은 지문 함수를 쓰고,
 *    📌 고정 > 잠금 > 정보가 더 많은 메모(태그·아이콘·힌트·개별 잠금) > 먼저 만든(createdAt 이 작은) 순으로 원본 1개를 남긴다.
 * 5. 백업의 사용자 지정 메모 순서([restoreMemoOrder])는 순서 그대로 복원하고, 백업에 없던 로컬 전용 메모는 뒤에 붙인다.
 *
 * 성능: 제목·본문·사진 개수가 같은 후보가 있을 때만 기존 금고의 사진 바이트를 읽는다
 * (일반적인 가져오기에서는 사진을 한 장도 디스크에서 읽지 않는다).
 */
data class ArchiveMergeResult(
    /** 병합 후 전체 메모 목록 (기존 순서 유지 + 새로 추가된 메모는 뒤에) */
    val merged: List<MemoRecord>,
    /** 새로 추가된 메모 */
    val added: List<MemoRecord>,
    /** 같은 ID 이면서 백업 쪽이 더 최근 수정(updatedAt 이 큼)이어서 내용을 바꾼 메모 */
    val updated: List<MemoRecord>,
    /** 중복이라 건너뛴 메모 수 (같은 ID 이며 더 새롭지 않음 + 다른 ID 이지만 내용이 같은 중복) */
    val skippedDuplicates: Int,
    /** 새로 추가되거나 수정된 메모가 참조하는 사진 ID (순서 유지, 중복 없음) — 이 사진들만 저장하면 된다 */
    val addedPhotoIds: List<String>
) {
    val hasMemoChanges: Boolean get() = added.isNotEmpty() || updated.isNotEmpty()
}

/** 기존 금고에 이미 생긴 중복 메모 정리 계획 (확인을 받은 뒤에만 실제로 지운다) */
data class DuplicateCleanupPlan(
    /** 남길 메모 (원래 순서 그대로) */
    val kept: List<MemoRecord>,
    /** 지울 중복 메모 */
    val removed: List<MemoRecord>,
    /** 지울 중복 메모 ID (원래 순서) */
    val removedIds: List<String>,
    /** 함께 지울 사진 ID — 지우는 메모에만 있고 남는 메모는 참조하지 않는 사진 */
    val removedPhotoIds: List<String>,
    /** 지울 중복 메모 수 */
    val duplicateCount: Int
) {
    val isEmpty: Boolean get() = duplicateCount == 0
}

object MemoDedup {

    /** 제목·본문·사진 설명 정규화: CRLF → LF, 앞뒤 공백 제거 */
    fun normalizeText(text: String): String = text.replace("\r\n", "\n").trim()

    /** 내용으로 중복 판단을 하지 않는 빈 메모(제목·본문·사진 모두 없음)인가 */
    fun isBlankForDedup(memo: MemoRecord): Boolean =
        normalizeText(memo.title).isEmpty() && normalizeText(memo.body).isEmpty() && memo.photos.isEmpty()

    /** 사진 바이트의 SHA-256 (소문자 16진수 64자) */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()

    private data class ContentKey(val title: String, val body: String, val photoCount: Int)

    private fun keyOf(memo: MemoRecord): ContentKey? =
        if (isBlankForDedup(memo)) null
        else ContentKey(normalizeText(memo.title), normalizeText(memo.body), memo.photos.size)

    /** 사진 ID → SHA-256. 한 번 계산한 값은 기억하고, 실패(null)도 기억한다. */
    private class HashCache(private val compute: (String) -> String?) {
        private val cache = HashMap<String, String?>()
        fun hash(photoId: String): String? {
            if (cache.containsKey(photoId)) return cache[photoId]
            val h = try {
                compute(photoId)
            } catch (_: Throwable) {
                null
            }
            cache[photoId] = h
            return h
        }
    }

    private fun incomingHashCache(photoBytes: Map<String, ByteArray>): HashCache {
        val computed = HashMap<String, String>()
        return HashCache { id ->
            photoBytes[id]?.let { bytes ->
                computed.getOrPut(id) { sha256Hex(bytes) }
            }
        }
    }

    private fun existingHashCache(loader: ((String) -> ByteArray?)?): HashCache {
        if (loader == null) return HashCache { null }
        val computed = HashMap<String, String>()
        return HashCache { id ->
            loader(id)?.let { bytes -> computed.getOrPut(id) { sha256Hex(bytes) } }
        }
    }

    /** 내용이 같은 메모인가 — 제목·본문·사진 개수가 먼저 같아야 하고, 사진은 순서대로 설명 + 바이트 해시 비교 */
    private fun contentMatches(
        a: MemoRecord, hashA: (String) -> String?,
        b: MemoRecord, hashB: (String) -> String?
    ): Boolean {
        if (normalizeText(a.title) != normalizeText(b.title)) return false
        if (normalizeText(a.body) != normalizeText(b.body)) return false
        if (a.photos.size != b.photos.size) return false
        for (i in a.photos.indices) {
            val pa = a.photos[i]
            val pb = b.photos[i]
            if (normalizeText(pa.caption) != normalizeText(pb.caption)) return false
            val ha = hashA(pa.id)
            val hb = hashB(pb.id)
            if (ha != null && hb != null) {
                if (ha != hb) return false
            } else {
                // 바이트를 읽을 수 없으면 파일 이름으로 대신 비교
                if (normalizeText(pa.fileName) != normalizeText(pb.fileName)) return false
            }
        }
        return true
    }

    /**
     * 백업의 메모 목록([incoming])을 기존 금고([existing])에 병합한다.
     *
     * @param incomingPhotos 백업에 들어 있는 사진 ID → 원본 바이트 (내용 비교·사진 해시 계산용)
     * @param existingPhotoLoader 기존 금고의 사진 바이트를 읽는 함수. 제목·본문·사진 개수가 같은 후보가 있을 때만 부른다.
     *   null 이면 기존 사진은 파일 이름으로만 비교한다.
     */
    fun merge(
        existing: List<MemoRecord>,
        incoming: List<MemoRecord>,
        incomingPhotos: Map<String, ByteArray> = emptyMap(),
        existingPhotoLoader: ((String) -> ByteArray?)? = null
    ): ArchiveMergeResult {
        val inHash = incomingHashCache(incomingPhotos)
        val exHash = existingHashCache(existingPhotoLoader)

        val merged = ArrayList<MemoRecord>(existing.size + incoming.size)
        val idIndex = HashMap<String, Int>() // 메모 ID → merged 안 위치
        val entryHash = HashMap<String, (String) -> String?>() // 메모 ID → 그 메모 사진 해시 계산기
        val buckets = HashMap<ContentKey, MutableList<MemoRecord>>()

        for (m in existing) {
            if (idIndex.containsKey(m.id)) continue // 같은 ID 중복은 먼저 것만
            idIndex[m.id] = merged.size
            merged.add(m)
            entryHash[m.id] = { id -> exHash.hash(id) }
            keyOf(m)?.let { k -> buckets.getOrPut(k) { ArrayList() }.add(m) }
        }

        val added = ArrayList<MemoRecord>()
        val updated = ArrayList<MemoRecord>()
        var skipped = 0

        for (m in incoming) {
            val sameIdAt = idIndex[m.id]
            if (sameIdAt != null) {
                val existingSameId = merged[sameIdAt]
                if (m.updatedAt > existingSameId.updatedAt) {
                    // 같은 ID 이면서 백업이 더 최근에 수정한 내용 → 그 내용으로 바꾼다
                    merged[sameIdAt] = m
                    entryHash[m.id] = { id -> inHash.hash(id) }
                    keyOf(existingSameId)?.let { k -> buckets[k]?.removeAll { it.id == existingSameId.id } }
                    keyOf(m)?.let { k -> buckets.getOrPut(k) { ArrayList() }.add(m) }
                    updated.add(m)
                } else {
                    // 같거나 오래된 내용 → 기존 메모를 그대로 둔다
                    skipped++
                }
                continue
            }

            val key = keyOf(m)
            if (key != null) {
                val candidates = buckets[key]
                val duplicate = candidates?.any { c ->
                    contentMatches(c, entryHash.getValue(c.id), m) { id -> inHash.hash(id) }
                } == true
                if (duplicate) {
                    skipped++
                    continue
                }
            }

            idIndex[m.id] = merged.size
            merged.add(m)
            added.add(m)
            entryHash[m.id] = { id -> inHash.hash(id) }
            if (key != null) buckets.getOrPut(key) { ArrayList() }.add(m)
        }

        val photoIds = (added + updated).flatMap { m -> m.photos.map { it.id } }.distinct()
        return ArchiveMergeResult(
            merged = merged,
            added = added,
            updated = updated,
            skippedDuplicates = skipped,
            addedPhotoIds = photoIds
        )
    }

    // ---------- 기존 금고의 중복 메모 정리 ----------

    /**
     * 기존 금고 메모들 중 내용이 완전히 같은 중복을 찾아, 각 묶음마다 원본 1개만 남기는 계획을 만든다.
     * [memos] 순서가 "먼저 보이는 순서"로 동점일 때의 기준이 된다(보통 화면 표시 순서).
     * 빈 메모(제목·본문·사진 모두 없음)와 ID 가 같은 메모(파일이 하나뿐이라 생길 수 없음)는 정리 대상이 아니다.
     */
    fun planDuplicateCleanup(
        memos: List<MemoRecord>,
        photoLoader: ((String) -> ByteArray?)? = null
    ): DuplicateCleanupPlan {
        val distinct = ArrayList<MemoRecord>(memos.size)
        val seenIds = HashSet<String>()
        for (m in memos) if (seenIds.add(m.id)) distinct.add(m)

        val hash = existingHashCache(photoLoader)
        val hashOf: (MemoRecord) -> (String) -> String? = { { id -> hash.hash(id) } }

        val buckets = LinkedHashMap<ContentKey, MutableList<MemoRecord>>()
        for (m in distinct) keyOf(m)?.let { k -> buckets.getOrPut(k) { ArrayList() }.add(m) }

        val removeIds = HashSet<String>()
        for (group in buckets.values) {
            if (group.size < 2) continue
            // 내용이 정확히 같은 것끼리 묶는다 (제목·본문·사진 개수만 같은 경우도 있어서)
            val clusters = ArrayList<MutableList<MemoRecord>>()
            for (m in group) {
                var placed = false
                for (c in clusters) {
                    val rep = c[0]
                    if (contentMatches(rep, hashOf(rep), m, hashOf(m))) {
                        c.add(m)
                        placed = true
                        break
                    }
                }
                if (!placed) clusters.add(mutableListOf(m))
            }
            for (c in clusters) {
                if (c.size < 2) continue
                val canonical = c.reduce { best, cur -> if (betterCanonical(cur, best)) cur else best }
                for (m in c) if (m.id != canonical.id) removeIds.add(m.id)
            }
        }

        if (removeIds.isEmpty()) {
            return DuplicateCleanupPlan(distinct, emptyList(), emptyList(), emptyList(), 0)
        }
        val kept = distinct.filter { it.id !in removeIds }
        val removed = distinct.filter { it.id in removeIds }
        val keptPhotoIds = kept.flatMap { it.photoIds }.toHashSet()
        val removedPhotoIds = removed.flatMap { it.photoIds }.filter { it !in keptPhotoIds }.distinct()
        return DuplicateCleanupPlan(
            kept = kept,
            removed = removed,
            removedIds = removed.map { it.id },
            removedPhotoIds = removedPhotoIds,
            duplicateCount = removed.size
        )
    }

    /** 묶음 안에서 남길 원본 1개 고르기: 📌 고정 > 잠금 > 정보 많음 > 먼저 만든(createdAt 작음) > 더 최근 수정 > 먼저 보인 순 */
    private fun betterCanonical(cur: MemoRecord, best: MemoRecord): Boolean {
        if (cur.pinned != best.pinned) return cur.pinned
        if (cur.isLocked != best.isLocked) return cur.isLocked
        val mCur = metadataScore(cur)
        val mBest = metadataScore(best)
        if (mCur != mBest) return mCur > mBest
        if (cur.createdAt != best.createdAt) return cur.createdAt < best.createdAt
        if (cur.updatedAt != best.updatedAt) return cur.updatedAt > best.updatedAt
        return false // 동점이면 먼저 나온 것을 유지
    }

    private fun metadataScore(m: MemoRecord): Int {
        var score = minOf(m.tags.size, 60)
        if (m.icon.isNotBlank()) score++
        if (!m.lockHint.isNullOrBlank()) score++
        if (!m.lockSalt.isNullOrBlank() || !m.lockHash.isNullOrBlank()) score++
        return score
    }

    // ---------- 백업의 사용자 지정 메모 순서 복원 ----------

    /**
     * 백업에서 가져온 메모 순서([archiveOrder])를 병합된 메모([mergedMemos])에 맞춰 정리한다.
     * - 백업에 사용자 지정 순서가 있으면: 백업 순서 그대로(병합된 메모에 있는 ID 만) → 그 뒤에 백업에 없던 로컬 전용 메모
     *   (기존 로컬 순서 → 병합 순서).
     * - 백업에 사용자 지정 순서가 없으면(옛 백업 · 끌어서 옮긴 적 없음): 기존 로컬 순서를 그대로 둔다(없는 ID 만 정리).
     */
    fun restoreMemoOrder(
        existingOrder: List<String>,
        archiveOrder: List<String>,
        mergedMemos: List<MemoRecord>
    ): List<String> {
        val mergedIds = ArrayList<String>(mergedMemos.size)
        val mergedSet = HashSet<String>()
        for (m in mergedMemos) if (mergedSet.add(m.id)) mergedIds.add(m.id)

        val base = MemoOrder.normalize(existingOrder).filter { it in mergedSet }
        val fromBackup = MemoOrder.normalize(archiveOrder).filter { it in mergedSet }
        if (fromBackup.isEmpty()) return base

        val seen = HashSet<String>(fromBackup)
        val rest = ArrayList<String>()
        for (id in base) if (seen.add(id)) rest.add(id)
        for (id in mergedIds) if (seen.add(id)) rest.add(id)
        return MemoOrder.normalize(fromBackup + rest)
    }
}
