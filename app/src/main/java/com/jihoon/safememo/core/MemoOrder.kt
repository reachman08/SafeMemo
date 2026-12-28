package com.jihoon.safememo.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.charset.StandardCharsets

/**
 * v1.5.1: 사용자가 끌어서 정한 메모 순서 — 순수 Kotlin (Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * 사용자 요청: "전체에서 저장된 메모 목록 순서를 마음대로 움직일 수 있게 길게 눌러 아래로 위로 이동 시킬 수 있게 만들어"
 *
 * - 저장: 메모 ID 목록을 AES-256-GCM(AAD = "memo_order") 으로 암호화한 `files/vault/memo_order.enc`.
 *   디스크에는 어떤 메모 ID 도 평문으로 남지 않는다. 파일이 없거나 손상되면 빈 목록 → 기존 기본 정렬
 *   (📌 고정 먼저, 그다음 저장 시각 최신순)로 자연스럽게 돌아간다.
 * - 사용자가 직접 옮긴 순서가 📌 고정보다 우선한다 ("끌어서 놓은 자리에 그대로").
 * - 아직 순서 목록에 없는 새 메모는 목록 맨 위에 최신순으로 나타난다.
 * - 지워진 메모 ID 는 [prune] / 저장 시 조용히 정리된다.
 * - [move] · [moveUp] · [moveDown] 은 전체 순서 목록에서 안전하게 동작하고,
 *   [reorderVisible] · [moveInSubset] · [moveUpInSubset] · [moveDownInSubset] 은
 *   `전체` 또는 📁 그룹 폴더처럼 보이는 부분집합 안에서 옮기면서 보이지 않는 메모의 자리는 그대로 둔다.
 * - 잠긴 메모(비밀 메모·개별 비밀번호)도 ID 순서만 바꿀 뿐 내용·잠금 상태는 절대 건드리지 않는다.
 */
object MemoOrder {
    /** AesGcm 추가 인증 데이터 (vault/memo_order.enc) */
    const val AAD = "memo_order"
    const val FILE_NAME = "memo_order.enc"
    const val MAX_ORDER_IDS = 20_000
    const val MAX_ID_LENGTH = 64

    private const val MAGIC = "MEMORD1"

    /** 기본 정렬: 고정(📌) 먼저, 그다음 저장 시각 최신순 */
    private val DEFAULT_COMPARATOR: Comparator<MemoRecord> =
        compareByDescending<MemoRecord> { it.pinned }.thenByDescending { it.updatedAt }

    /** 메모 ID 로 안전한지 (VaultStore.isSafeId 와 같은 규칙 — 경로 이탈 차단) */
    fun isValidId(id: String): Boolean {
        if (id.isEmpty() || id.length > MAX_ID_LENGTH) return false
        if (id.contains("..")) return false
        return id.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' }
    }

    /** 앞뒤 공백·잘못된 ID·중복을 정리하고 최대 개수로 자른 순서 목록 */
    fun normalize(order: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>(minOf(order.size, 256))
        for (raw in order) {
            val id = raw.trim()
            if (!isValidId(id)) continue
            if (!seen.add(id)) continue
            out.add(id)
            if (out.size >= MAX_ORDER_IDS) break
        }
        return out
    }

    /** 지금 존재하는 메모 ID 만 남긴다 (지워진 메모 ID 정리) */
    fun prune(order: List<String>, existingIds: Collection<String>): List<String> {
        if (order.isEmpty()) return emptyList()
        val existing = existingIds.toHashSet()
        return normalize(order).filter { it in existing }
    }

    /** 기본 정렬(고정 먼저 → 저장 시각 최신순) */
    fun defaultOrder(memos: List<MemoRecord>): List<MemoRecord> =
        distinctById(memos).sortedWith(DEFAULT_COMPARATOR)

    private fun distinctById(memos: List<MemoRecord>): List<MemoRecord> {
        val byId = LinkedHashMap<String, MemoRecord>()
        for (m in memos) if (!byId.containsKey(m.id)) byId[m.id] = m
        return byId.values.toList()
    }

    /**
     * 목록에 보여 줄 최종 순서.
     * - [savedOrder] 에 있는 메모는 그 순서 그대로 (📌 고정보다 사용자가 끈 순서가 우선).
     * - [savedOrder] 에 아직 없는 새 메모는 맨 위에 기본 정렬(고정 먼저, 저장 시각 최신순)로.
     * - [savedOrder] 가 비어 있으면 전체를 기본 정렬로.
     * - [memos] 에 없는(지워졌거나 다른 필터로 안 보이는) ID 는 그냥 무시한다.
     */
    fun applyOrder(memos: List<MemoRecord>, savedOrder: List<String>): List<MemoRecord> {
        if (memos.isEmpty()) return emptyList()
        val byId = LinkedHashMap<String, MemoRecord>()
        for (m in memos) if (!byId.containsKey(m.id)) byId[m.id] = m
        val ordered = ArrayList<MemoRecord>(byId.size)
        val used = HashSet<String>()
        for (id in normalize(savedOrder)) {
            val m = byId[id] ?: continue
            if (used.add(id)) ordered.add(m)
        }
        if (ordered.size == byId.size) return ordered
        val fresh = byId.values.filter { it.id !in used }.sortedWith(DEFAULT_COMPARATOR)
        return fresh + ordered
    }

    /** 모든 메모를 현재 표시 규칙대로 줄 세운 전체 ID 순서 (새 메모는 맨 앞) */
    fun canonicalFullOrder(memos: List<MemoRecord>, savedOrder: List<String>): List<String> =
        applyOrder(memos, savedOrder).map { it.id }

    /**
     * 전체 순서 목록에서 [fromId] 를 [toIndex] 로 옮긴 새 목록 (최종 위치 기준, 범위는 안전하게 잘라 준다).
     * 없는 ID·이미 그 자리면 변화 없는 복사본을 돌려준다.
     */
    fun move(order: List<String>, fromId: String, toIndex: Int): List<String> {
        if (order.isEmpty()) return emptyList()
        val from = order.indexOf(fromId)
        if (from < 0) return order.toList()
        val target = toIndex.coerceIn(0, order.lastIndex)
        if (target == from) return order.toList()
        val out = order.toMutableList()
        out.removeAt(from)
        out.add(target, fromId)
        return out
    }

    fun moveUp(order: List<String>, id: String): List<String> {
        val i = order.indexOf(id)
        if (i <= 0) return order.toList()
        return move(order, id, i - 1)
    }

    fun moveDown(order: List<String>, id: String): List<String> {
        val i = order.indexOf(id)
        if (i < 0 || i >= order.lastIndex) return order.toList()
        return move(order, id, i + 1)
    }

    /**
     * 보이는 부분집합(전체 또는 📁 그룹 폴더) 안의 순서만 바꾼 새 전체 순서.
     * 부분집합에 속한 메모들이 전체 순서에서 차지하던 '자리'만 새 보이는 순서로 채우고,
     * 보이지 않는 메모들은 원래 자리에 그대로 남는다.
     *
     * 예: 전체 [A,B,C,D,E], 보이는 [B,D] → 새 보이는 순서 [D,B] → 전체 [A,D,C,B,E]
     * 잘못된 입력(다른 집합·개수 불일치·빈 목록·전체 순서에 빠진 ID)은 안전하게 원본 그대로 돌려준다.
     */
    fun reorderVisible(
        fullOrder: List<String>,
        visibleIds: List<String>,
        newVisibleOrder: List<String>
    ): List<String> {
        if (visibleIds.isEmpty()) return fullOrder.toList()
        if (newVisibleOrder.size != visibleIds.size) return fullOrder.toList()
        val visibleSet = visibleIds.toHashSet()
        if (visibleSet.size != visibleIds.size) return fullOrder.toList()
        if (newVisibleOrder.toHashSet() != visibleSet) return fullOrder.toList()
        if (fullOrder.toHashSet().size != fullOrder.size) return fullOrder.toList()
        if (!fullOrder.containsAll(visibleSet)) return fullOrder.toList()
        val next = newVisibleOrder.iterator()
        return fullOrder.map { id -> if (id in visibleSet) next.next() else id }
    }

    /** 보이는 부분집합 안에서 [fromId] 를 [toVisibleIndex] 로 옮긴 새 전체 순서 */
    fun moveInSubset(
        order: List<String>,
        visibleIds: List<String>,
        fromId: String,
        toVisibleIndex: Int
    ): List<String> {
        if (visibleIds.isEmpty() || fromId !in visibleIds) return order.toList()
        val newVisible = move(visibleIds, fromId, toVisibleIndex)
        return reorderVisible(order, visibleIds, newVisible)
    }

    fun moveUpInSubset(order: List<String>, visibleIds: List<String>, id: String): List<String> {
        val i = visibleIds.indexOf(id)
        if (i <= 0) return order.toList()
        return moveInSubset(order, visibleIds, id, i - 1)
    }

    fun moveDownInSubset(order: List<String>, visibleIds: List<String>, id: String): List<String> {
        val i = visibleIds.indexOf(id)
        if (i < 0 || i >= visibleIds.lastIndex) return order.toList()
        return moveInSubset(order, visibleIds, id, i + 1)
    }

    // ---------- 암호화 저장 파일(vault/memo_order.enc) 평문 직렬화 ----------

    /** "MEMORD1" + 개수 + [길이 + UTF-8 ID] 반복. 정리된 ID 만 저장한다. */
    fun encode(order: List<String>): ByteArray {
        val clean = normalize(order)
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write(MAGIC.toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(clean.size)
            for (id in clean) {
                val b = id.toByteArray(StandardCharsets.UTF_8)
                out.writeInt(b.size)
                out.write(b)
            }
            out.flush()
        }
        return baos.toByteArray()
    }

    /**
     * 평문 바이트를 순서 목록으로. 매직이 다르거나 잘렸거나 잘못된 ID 가 있으면 [ArchiveFormatException].
     * (VaultStore 가 복호화 실패와 함께 catch 해 빈 목록 → 기본 정렬로 되돌린다)
     */
    fun decode(bytes: ByteArray): List<String> {
        if (bytes.size < MAGIC.length + 4) throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        val magic = String(bytes, 0, MAGIC.length, StandardCharsets.US_ASCII)
        if (magic != MAGIC) throw ArchiveFormatException("파일 형식이 맞지 않습니다")
        return try {
            val inp = DataInputStream(ByteArrayInputStream(bytes, MAGIC.length, bytes.size - MAGIC.length))
            val count = inp.readInt()
            if (count < 0 || count > MAX_ORDER_IDS) throw ArchiveFormatException("개수가 올바르지 않습니다")
            val out = ArrayList<String>(minOf(count, 256))
            val seen = HashSet<String>()
            repeat(count) {
                val len = inp.readInt()
                if (len < 0 || len > MAX_ID_LENGTH * 4) throw ArchiveFormatException("ID 길이가 올바르지 않습니다")
                val b = ByteArray(len)
                inp.readFully(b)
                val id = String(b, StandardCharsets.UTF_8)
                if (!isValidId(id)) throw ArchiveFormatException("메모 ID가 올바르지 않습니다")
                if (seen.add(id)) out.add(id)
            }
            out
        } catch (e: EOFException) {
            throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        }
    }
}
