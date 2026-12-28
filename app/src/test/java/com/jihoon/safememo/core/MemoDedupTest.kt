package com.jihoon.safememo.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * v1.5.5: 백업 가져오기 중복 방지 · 같은 ID 최신 내용 반영 · 기존 중복 정리 · 백업 순서 복원 ·
 * SMEMOAR6 전체 필드 왕복 테스트.
 */
class MemoDedupTest {

    private fun memo(
        id: String,
        title: String = "제목",
        body: String = "본문",
        tags: List<String> = emptyList(),
        pinned: Boolean = false,
        isSecret: Boolean = false,
        createdAt: Long = 1_000L,
        updatedAt: Long = 1_000L,
        photos: List<PhotoRef> = emptyList(),
        lockSalt: String? = null,
        lockHash: String? = null,
        lockIterations: Int = 0,
        lockHint: String? = null,
        lockDigits: Int = PinKeypad.FORMAT_UNKNOWN,
        icon: String = ""
    ) = MemoRecord(
        id = id, title = title, body = body, tags = tags, pinned = pinned, isSecret = isSecret,
        createdAt = createdAt, updatedAt = updatedAt, photos = photos,
        lockSalt = lockSalt, lockHash = lockHash, lockIterations = lockIterations,
        lockHint = lockHint, lockDigits = lockDigits, icon = icon
    )

    private val bytesA = byteArrayOf(1, 2, 3, 4)
    private val bytesB = byteArrayOf(9, 9, 9, 9)

    // ---------- 병합: 같은 ID ----------

    @Test
    fun sameId_equalUpdatedAt_isSkippedAndExistingKept() {
        val existing = memo("m1", title = "원본 제목", body = "원본 본문", updatedAt = 200)
        val incoming = memo("m1", title = "다른 제목", body = "다른 본문", updatedAt = 200)
        val r = MemoDedup.merge(listOf(existing), listOf(incoming))
        assertEquals(listOf(existing), r.merged)
        assertTrue(r.added.isEmpty())
        assertTrue(r.updated.isEmpty())
        assertEquals(1, r.skippedDuplicates)
        assertTrue(r.addedPhotoIds.isEmpty())
    }

    @Test
    fun sameId_olderUpdatedAt_isSkippedAndExistingNotOverwritten() {
        val existing = memo("m1", title = "원본", updatedAt = 500)
        val incoming = memo("m1", title = "옛날 내용", updatedAt = 499)
        val r = MemoDedup.merge(listOf(existing), listOf(incoming))
        assertEquals(listOf(existing), r.merged)
        assertEquals(0, r.added.size)
        assertEquals(0, r.updated.size)
        assertEquals(1, r.skippedDuplicates)
    }

    @Test
    fun sameId_newerUpdatedAt_updatesInsteadOfSkippingOrDuplicating() {
        val existing = memo("m1", title = "예전", body = "예전 본문", updatedAt = 100)
        val edited = memo(
            "m1", title = "수정된 제목", body = "수정된 본문", updatedAt = 101,
            tags = listOf("중요"), photos = listOf(PhotoRef("p-new", "new.jpg", "새 사진")),
            lockSalt = "s", lockHash = "h", lockIterations = 120_000, lockHint = "힌트",
            lockDigits = PinKeypad.FORMAT_FOUR_DIGITS, icon = "📧", pinned = true, isSecret = true,
            createdAt = existing.createdAt
        )
        val r = MemoDedup.merge(listOf(existing), listOf(edited), mapOf("p-new" to bytesA))
        assertEquals(1, r.merged.size)
        assertEquals(edited, r.merged[0])
        assertEquals(listOf(edited), r.updated)
        assertTrue(r.added.isEmpty())
        assertEquals(0, r.skippedDuplicates)
        // 수정된 메모가 참조하는 새 사진만 저장 대상
        assertEquals(listOf("p-new"), r.addedPhotoIds)
    }

    @Test
    fun sameId_newerUpdate_duplicatePhotoIdsAreReportedOnce() {
        val existing = memo("m1", updatedAt = 1)
        val edited = memo(
            "m1", updatedAt = 2,
            photos = listOf(PhotoRef("p1", "a.jpg", ""), PhotoRef("p2", "b.jpg", ""), PhotoRef("p1", "a.jpg", ""))
        )
        val r = MemoDedup.merge(listOf(existing), listOf(edited), mapOf("p1" to bytesA, "p2" to bytesB))
        assertEquals(listOf("p1", "p2"), r.addedPhotoIds)
    }

    // ---------- 병합: 다른 ID, 같은 내용 ----------

    @Test
    fun differentId_identicalTitleBodyAndPhotos_isSkippedAsDuplicate() {
        val existing = memo("m1", title = "여권", body = "번호 1234", photos = listOf(PhotoRef("p1", "a.jpg", "앞면")))
        val dup = memo("m2", title = "여권", body = "번호 1234", photos = listOf(PhotoRef("p2", "b.jpg", "앞면")))
        val calls = ArrayList<String>()
        val r = MemoDedup.merge(
            existing = listOf(existing),
            incoming = listOf(dup),
            incomingPhotos = mapOf("p2" to bytesA),
            existingPhotoLoader = { id -> calls.add(id); if (id == "p1") bytesA else null }
        )
        assertEquals(listOf(existing), r.merged)
        assertTrue(r.added.isEmpty())
        assertEquals(1, r.skippedDuplicates)
        assertTrue(r.addedPhotoIds.isEmpty())
        // 사진 바이트는 제목·본문·사진 개수가 같은 후보가 있을 때만 읽는다
        assertEquals(listOf("p1"), calls)
    }

    @Test
    fun differentId_identicalTextButDifferentPhotoBytes_isKept() {
        val existing = memo("m1", title = "사진 메모", body = "본문", photos = listOf(PhotoRef("p1", "a.jpg", "설명")))
        val incoming = memo("m2", title = "사진 메모", body = "본문", photos = listOf(PhotoRef("p2", "a.jpg", "설명")))
        val r = MemoDedup.merge(
            existing = listOf(existing),
            incoming = listOf(incoming),
            incomingPhotos = mapOf("p2" to bytesB),
            existingPhotoLoader = { bytesA }
        )
        assertEquals(2, r.merged.size)
        assertEquals(listOf(incoming), r.added)
        assertEquals(0, r.skippedDuplicates)
        assertEquals(listOf("p2"), r.addedPhotoIds)
    }

    @Test
    fun differentId_sameTitleDifferentBody_isKept() {
        val existing = memo("m1", title = "할 일", body = "월요일")
        val incoming = memo("m2", title = "할 일", body = "화요일")
        val r = MemoDedup.merge(listOf(existing), listOf(incoming))
        assertEquals(2, r.merged.size)
        assertEquals(listOf(incoming), r.added)
        assertEquals(0, r.skippedDuplicates)
    }

    @Test
    fun differentId_sameTitleBodyDifferentPhotoCaption_isKept() {
        val existing = memo("m1", photos = listOf(PhotoRef("p1", "a.jpg", "앞면")))
        val incoming = memo("m2", photos = listOf(PhotoRef("p2", "a.jpg", "뒷면")))
        val r = MemoDedup.merge(
            listOf(existing), listOf(incoming),
            incomingPhotos = mapOf("p2" to bytesA), existingPhotoLoader = { bytesA }
        )
        assertEquals(2, r.merged.size)
        assertEquals(listOf(incoming), r.added)
    }

    @Test
    fun differentId_samePhotoBytesInDifferentOrder_isKept() {
        val existing = memo("m1", photos = listOf(PhotoRef("p1", "a.jpg", ""), PhotoRef("p2", "b.jpg", "")))
        val incoming = memo("m2", photos = listOf(PhotoRef("q1", "b.jpg", ""), PhotoRef("q2", "a.jpg", "")))
        val r = MemoDedup.merge(
            listOf(existing), listOf(incoming),
            incomingPhotos = mapOf("q1" to bytesB, "q2" to bytesA),
            existingPhotoLoader = { if (it == "p1") bytesA else bytesB }
        )
        assertEquals(2, r.merged.size)
        assertEquals(listOf(incoming), r.added)
    }

    @Test
    fun crlfTrailingWhitespaceAndCaptionsAreNormalized() {
        val existing = memo(
            "m1",
            title = "제목\r\n둘째 줄  ",
            body = " 본문 첫 줄\r\n끝 줄 ",
            photos = listOf(PhotoRef("p1", "a.jpg", " 사진 설명 "))
        )
        val incoming = memo(
            "m2",
            title = "제목\n둘째 줄",
            body = "본문 첫 줄\n끝 줄",
            photos = listOf(PhotoRef("p2", "다른이름.png", "사진 설명"))
        )
        val r = MemoDedup.merge(
            listOf(existing), listOf(incoming),
            incomingPhotos = mapOf("p2" to bytesA), existingPhotoLoader = { bytesA }
        )
        assertTrue(r.added.isEmpty())
        assertEquals(1, r.skippedDuplicates)
        // 앞뒤 공백만 다른 제목도 같은 내용으로 본다
        assertEquals(MemoDedup.normalizeText("같은 제목"), MemoDedup.normalizeText("  같은 제목  "))
    }

    @Test
    fun differentId_noLoader_fallsBackToFileNameComparison() {
        val existing = memo("m1", photos = listOf(PhotoRef("p1", "a.jpg", "")))
        val sameName = memo("m2", photos = listOf(PhotoRef("p2", "a.jpg", "")))
        val r1 = MemoDedup.merge(listOf(existing), listOf(sameName), mapOf("p2" to bytesA))
        assertEquals(1, r1.merged.size)
        assertEquals(1, r1.skippedDuplicates)

        val otherName = memo("m3", photos = listOf(PhotoRef("p3", "b.jpg", "")))
        val r2 = MemoDedup.merge(listOf(existing), listOf(otherName), mapOf("p3" to bytesA))
        assertEquals(2, r2.merged.size)
        assertEquals(listOf(otherName), r2.added)
    }

    // ---------- 병합: 백업 내부 중복 ----------

    @Test
    fun internalDuplicatesInsideBackup_areDeduplicated() {
        val existing = memo("m1", title = "이미 있음", body = "내용", photos = listOf(PhotoRef("p1", "a.jpg", "")))
        val incExistingDup = memo("m2", title = "이미 있음", body = "내용", photos = listOf(PhotoRef("p2", "b.jpg", "")))
        val incExistingDup2 = memo("m3", title = "이미 있음", body = "내용", photos = listOf(PhotoRef("p3", "c.jpg", "")))
        val newMemo = memo("m4", title = "새 메모", body = "새 내용", photos = listOf(PhotoRef("p4", "d.jpg", "")))
        val newMemoDup = memo("m5", title = "새 메모", body = "새 내용", photos = listOf(PhotoRef("p5", "e.jpg", "")))
        val r = MemoDedup.merge(
            existing = listOf(existing),
            incoming = listOf(incExistingDup, incExistingDup2, newMemo, newMemoDup),
            incomingPhotos = mapOf("p2" to bytesA, "p3" to bytesA, "p4" to bytesB, "p5" to bytesB),
            existingPhotoLoader = { bytesA }
        )
        assertEquals(listOf("m1", "m4"), r.merged.map { it.id })
        assertEquals(listOf("m4"), r.added.map { it.id })
        assertEquals(3, r.skippedDuplicates)
        assertEquals(listOf("p4"), r.addedPhotoIds)
    }

    // ---------- 병합: 빈 메모 ----------

    @Test
    fun blankMemos_onlyDeduplicatedById() {
        val existingBlank = memo("b1", title = "", body = "", photos = emptyList(), updatedAt = 10)
        val otherBlank = memo("b2", title = "", body = "", photos = emptyList(), updatedAt = 10)
        val sameIdBlank = memo("b1", title = "", body = "", photos = emptyList(), updatedAt = 10)
        val r = MemoDedup.merge(listOf(existingBlank), listOf(otherBlank, sameIdBlank))
        assertEquals(listOf("b1", "b2"), r.merged.map { it.id })
        assertEquals(listOf(otherBlank), r.added)
        assertEquals(1, r.skippedDuplicates)

        // 빈 메모도 같은 ID 이며 더 최근 수정이면 바꾼다
        val newerBlank = existingBlank.copy(updatedAt = 11, tags = listOf("빈태그"))
        val r2 = MemoDedup.merge(listOf(existingBlank), listOf(newerBlank))
        assertEquals(listOf(newerBlank), r2.updated)
        assertEquals(listOf(newerBlank), r2.merged)
    }

    @Test
    fun blankMemoWithPhoto_isNotBlank_andComparedByPhoto() {
        val existing = memo("m1", title = "", body = "", photos = listOf(PhotoRef("p1", "a.jpg", "")))
        val incoming = memo("m2", title = "", body = "", photos = listOf(PhotoRef("p2", "a.jpg", "")))
        assertFalse(MemoDedup.isBlankForDedup(existing))
        val r = MemoDedup.merge(
            listOf(existing), listOf(incoming),
            incomingPhotos = mapOf("p2" to bytesA), existingPhotoLoader = { bytesA }
        )
        assertEquals(1, r.merged.size)
        assertEquals(1, r.skippedDuplicates)
    }

    @Test
    fun normalImport_neverReadsExistingPhotosFromDisk() {
        var calls = 0
        val existing = (1..5).map { i ->
            memo("e$i", title = "기존 $i", body = "본문 $i", photos = listOf(PhotoRef("ep$i", "e$i.jpg", "")))
        }
        val incoming = (1..5).map { i ->
            memo("n$i", title = "새 $i", body = "다른 본문 $i", photos = listOf(PhotoRef("np$i", "n$i.jpg", "")))
        }
        val r = MemoDedup.merge(
            existing = existing,
            incoming = incoming,
            incomingPhotos = incoming.associate { it.photos[0].id to bytesA },
            existingPhotoLoader = { calls++; bytesB }
        )
        assertEquals(5, r.added.size)
        assertEquals(0, r.skippedDuplicates)
        assertEquals(0, calls)
    }

    // ---------- 기존 금고 중복 정리 ----------

    @Test
    fun cleanup_keepsPinnedDuplicateAndRemovesExtras() {
        val original = memo("a", title = "같은 제목", body = "같은 본문", createdAt = 100, updatedAt = 100)
        val pinnedCopy = memo("b", title = "같은 제목", body = "같은 본문", pinned = true, createdAt = 200, updatedAt = 200)
        val other = memo("c", title = "다른 제목", body = "다른 본문")
        val plan = MemoDedup.planDuplicateCleanup(listOf(original, pinnedCopy, other))
        assertEquals(1, plan.duplicateCount)
        assertEquals(listOf("b", "c"), plan.kept.map { it.id })
        assertEquals(listOf("a"), plan.removedIds)
        assertFalse(plan.isEmpty)
    }

    @Test
    fun cleanup_withoutPinned_keepsEarliestCreatedMemo() {
        val later = memo("b", title = "같은 제목", body = "같은 본문", createdAt = 200, updatedAt = 200)
        val earliest = memo("a", title = "같은 제목", body = "같은 본문", createdAt = 100, updatedAt = 300)
        val plan = MemoDedup.planDuplicateCleanup(listOf(later, earliest))
        assertEquals(listOf("a"), plan.kept.map { it.id })
        assertEquals(listOf("b"), plan.removedIds)
    }

    @Test
    fun cleanup_prefersLockedDuplicateAndCountsRemovedPhotos() {
        val plain = memo("a", title = "제목", body = "본문", photos = listOf(PhotoRef("p-plain", "a.jpg", "")), createdAt = 10)
        val locked = memo(
            "b", title = "제목", body = "본문", photos = listOf(PhotoRef("p-locked", "b.jpg", "")), createdAt = 20,
            lockSalt = "s", lockHash = "h", lockIterations = 120_000, lockDigits = PinKeypad.FORMAT_FOUR_DIGITS
        )
        val shared = memo("c", title = "제목", body = "본문", photos = listOf(PhotoRef("p-shared", "c.jpg", "")), createdAt = 30)
        // 같은 사진을 남는 메모(locked)가 참조하면 그 사진은 지우지 않는다
        val plan = MemoDedup.planDuplicateCleanup(
            listOf(plain, locked, shared),
            photoLoader = { id -> if (id == "p-locked") bytesA else bytesA }
        )
        assertEquals(2, plan.duplicateCount)
        assertEquals(listOf("b"), plan.kept.map { it.id })
        assertEquals(listOf("a", "c"), plan.removedIds)
        assertEquals(listOf("p-plain", "p-shared"), plan.removedPhotoIds)
    }

    @Test
    fun cleanup_sharedPhotoReferencedByKeptMemo_isNotRemoved() {
        val keep = memo("a", title = "제목", body = "본문", photos = listOf(PhotoRef("p-keep", "a.jpg", "")), createdAt = 10)
        val dup = memo("b", title = "제목", body = "본문", photos = listOf(PhotoRef("p-keep", "a.jpg", "")), createdAt = 20)
        val plan = MemoDedup.planDuplicateCleanup(listOf(keep, dup), photoLoader = { bytesA })
        assertEquals(listOf("a"), plan.kept.map { it.id })
        assertEquals(listOf("b"), plan.removedIds)
        assertTrue(plan.removedPhotoIds.isEmpty())
    }

    @Test
    fun cleanup_noDuplicates_returnsEmptyPlan() {
        val memos = listOf(
            memo("a", title = "제목", body = "본문 1"),
            memo("b", title = "제목", body = "본문 2"),
            memo("c", title = "", body = "", photos = emptyList()),
            memo("d", title = "", body = "", photos = emptyList()) // 빈 메모는 내용으로 합치지 않는다
        )
        val plan = MemoDedup.planDuplicateCleanup(memos)
        assertTrue(plan.isEmpty)
        assertEquals(0, plan.duplicateCount)
        assertEquals(memos.map { it.id }, plan.kept.map { it.id })
        assertTrue(plan.removedIds.isEmpty())
        assertTrue(plan.removedPhotoIds.isEmpty())
    }

    @Test
    fun cleanup_usesSameFingerprintAndLazyPhotoBytes() {
        val memos = listOf(
            memo("a", title = "제목\r\n끝 ", body = "본문 ", photos = listOf(PhotoRef("p1", "x.jpg", "설명 ")), createdAt = 10),
            memo("b", title = "제목\n끝", body = "본문", photos = listOf(PhotoRef("p2", "y.jpg", "설명")), createdAt = 20),
            memo("c", title = "제목\n끝", body = "본문", photos = listOf(PhotoRef("p3", "z.jpg", "설명")), createdAt = 30)
        )
        // p2 는 p1 과 같은 바이트, p3 는 다른 바이트 → a·b 만 중복
        val bytes = mapOf("p1" to bytesA, "p2" to bytesA, "p3" to bytesB)
        val plan = MemoDedup.planDuplicateCleanup(memos, photoLoader = { bytes[it] })
        assertEquals(1, plan.duplicateCount)
        assertEquals(listOf("a", "c"), plan.kept.map { it.id })
        assertEquals(listOf("b"), plan.removedIds)
        assertEquals(listOf("p2"), plan.removedPhotoIds)
    }

    // ---------- 백업 메모 순서 복원 ----------

    @Test
    fun restoreMemoOrder_reproducesExactDraggedOrderFromBackup() {
        val a = memo("a", title = "첫 번째", updatedAt = 3)
        val b = memo("b", title = "두 번째", updatedAt = 2)
        val c = memo("c", title = "세 번째", updatedAt = 1)
        val merged = listOf(a, b, c)
        val dragged = listOf("c", "a", "b")

        // 빈 금고에 복원: 백업의 순서 그대로
        val restoredIntoEmpty = MemoDedup.restoreMemoOrder(emptyList(), dragged, merged)
        assertEquals(dragged, restoredIntoEmpty)
        assertEquals(dragged, MemoOrder.applyOrder(merged, restoredIntoEmpty).map { it.id })

        // 기존 로컬 메모(x)가 있으면 백업 순서 뒤에 붙는다
        val x = memo("x", title = "로컬 전용")
        val merged2 = listOf(a, b, c, x)
        val restored2 = MemoDedup.restoreMemoOrder(listOf("x"), dragged, merged2)
        assertEquals(listOf("c", "a", "b", "x"), restored2)
    }

    @Test
    fun restoreMemoOrder_withoutArchiveOrder_keepsExistingOrderPrunedToMerged() {
        val a = memo("a")
        val b = memo("b")
        val merged = listOf(a, b)
        // 옛 백업(순서 없음) → 기존 로컬 순서 유지, 사라진 ID·없는 ID 정리
        assertEquals(listOf("b", "a"), MemoDedup.restoreMemoOrder(listOf("b", "gone", "a"), emptyList(), merged))
        assertEquals(emptyList<String>(), MemoDedup.restoreMemoOrder(emptyList(), emptyList(), merged))
        // 백업 순서에 병합 결과에 없는 ID 가 섞여 있으면 걸러낸다
        assertEquals(listOf("b", "a"), MemoDedup.restoreMemoOrder(emptyList(), listOf("ghost", "b", "a"), merged))
    }

    // ---------- SMEMOAR6: 모든 필드 · 그룹 순서 · 메모 순서 왕복 ----------

    private fun fullMemo(id: String, updatedAt: Long = 1_700_000_100_000L) = MemoRecord(
        id = id,
        title = "제목 \uD83D\uDD12 CRLF\r\n둘째 줄",
        body = "본문 line1\nline2 — 日本語 테스트 \uD83D\uDD12",
        tags = listOf("가족", "카드", "travel"),
        pinned = true,
        isSecret = true,
        createdAt = 1_700_000_000_000L,
        updatedAt = updatedAt,
        photos = listOf(
            PhotoRef("p1", "passport-front.jpg", "여권 앞면 — 日本語 キャプション \uD83D\uDD12"),
            PhotoRef("p2", "card.png", "")
        ),
        lockSalt = "c2FsdDE2Ynl0ZXNzYWx0",
        lockHash = "aGFzaDMyYnl0ZXNoYXNoMzJieXRlc2hhc2gzMg",
        lockIterations = 120_000,
        lockHint = "우리 집 강아지 이름",
        lockDigits = PinKeypad.FORMAT_FOUR_DIGITS,
        icon = "📧"
    )

    @Test
    fun smemoar6_roundTrip_preservesEveryMemoFieldGroupsOrderAndMemoOrder() {
        val memos = listOf(
            fullMemo("m-1"),
            fullMemo("m-2", updatedAt = 1_700_000_200_000L).copy(
                isSecret = false, pinned = false, lockSalt = "bG9uZ3NhbHRsb25nc2FsdA", lockHash = "bG9uZ2hhc2hsb25naGFzaGxvbmdhc2g",
                lockHint = null, lockDigits = PinKeypad.FORMAT_LONG, icon = "🌐", tags = emptyList(),
                photos = listOf(PhotoRef("p3", "only.jpg", "설명"))
            ),
            MemoRecord(
                id = "m-3", title = "", body = "", tags = emptyList(), pinned = false, isSecret = false,
                createdAt = 5L, updatedAt = 6L, photos = emptyList(), icon = ""
            )
        )
        val photos = listOf(
            ArchivePhoto("p1", "passport-front.jpg", "여권 앞면 — 日本語 キャプション \uD83D\uDD12", bytesA),
            ArchivePhoto("p2", "card.png", "", bytesB),
            ArchivePhoto("p3", "only.jpg", "설명", ByteArray(2048) { (it % 251).toByte() })
        )
        val groups = listOf(
            TagGroup("group-z", "나중에 만든 그룹", listOf("travel", "가족")),
            TagGroup("group-a", "먼저 만든 그룹", listOf("카드"))
        )
        // 사용자가 끌어서 정한 순서 (생성 순서와 다름)
        val order = listOf("m-3", "m-1", "m-2")
        val archive = ArchiveData(memos, photos, groups, order)

        val bytes = ArchiveCodec.encodeArchive(archive)
        assertEquals("SMEMOAR6", String(bytes, 0, 8, StandardCharsets.US_ASCII))

        val decoded = ArchiveCodec.decodeArchive(bytes)
        assertEquals(memos, decoded.memos)
        assertEquals(groups, decoded.tagGroups)
        assertEquals(order, decoded.memoOrder)
        assertEquals(archive, decoded)

        // 필드 하나하나 명시적으로 확인
        val m = decoded.memos[0]
        assertEquals("m-1", m.id)
        assertEquals(memos[0].title, m.title)
        assertEquals(memos[0].body, m.body)
        assertEquals(listOf("가족", "카드", "travel"), m.tags)
        assertTrue(m.pinned)
        assertTrue(m.isSecret)
        assertTrue(m.isLocked)
        assertEquals(1_700_000_000_000L, m.createdAt)
        assertEquals(1_700_000_100_000L, m.updatedAt)
        assertEquals(memos[0].photos, m.photos)
        assertEquals("c2FsdDE2Ynl0ZXNzYWx0", m.lockSalt)
        assertEquals("aGFzaDMyYnl0ZXNoYXNoMzJieXRlc2hhc2gzMg", m.lockHash)
        assertEquals(120_000, m.lockIterations)
        assertEquals("우리 집 강아지 이름", m.lockHint)
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, m.lockDigits)
        assertEquals("📧", m.icon)
        // 그룹 순서·태그 순서 그대로
        assertEquals(listOf("group-z", "group-a"), decoded.tagGroups.map { it.id })
        assertEquals(listOf("travel", "가족"), decoded.tagGroups[0].tags)

        // 사진 순서·메타·바이트 그대로
        assertEquals(listOf("p1", "p2", "p3"), decoded.photos.map { it.id })
        assertEquals("passport-front.jpg", decoded.photos[0].fileName)
        assertEquals("여권 앞면 — 日本語 キャプション \uD83D\uDD12", decoded.photos[0].caption)
        assertArrayEquals(bytesA, decoded.photos[0].bytes)
        assertArrayEquals(bytesB, decoded.photos[1].bytes)
        assertArrayEquals(photos[2].bytes, decoded.photos[2].bytes)
    }

    @Test
    fun smemoar6_roundTrip_throughBackupCrypto_keepsMemoOrder() {
        val memos = listOf(fullMemo("m-1"), fullMemo("m-2").copy(isSecret = false, pinned = false))
        val order = listOf("m-2", "m-1")
        val archive = ArchiveData(memos, emptyList(), emptyList(), order)
        val blob = BackupCrypto.encrypt(ArchiveCodec.encodeArchive(archive), "pw-v155".toCharArray(), 12_000)
        val decoded = ArchiveCodec.decodeArchive(BackupCrypto.decrypt(blob, "pw-v155".toCharArray()))
        assertEquals(memos, decoded.memos)
        assertEquals(order, decoded.memoOrder)
    }

    @Test
    fun smemoar6_encode_normalizesMemoOrderIds() {
        val archive = ArchiveData(listOf(fullMemo("m-1")), emptyList(), emptyList(), listOf(" m-1 ", "m-1", "bad id!", "m-2"))
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(archive))
        assertEquals(listOf("m-1", "m-2"), decoded.memoOrder)
    }

    // ---------- 옛 백업(SMEMOAR1~5) 디코딩 하위 호환 ----------

    private fun writeStr(out: DataOutputStream, s: String) {
        val b = s.toByteArray(StandardCharsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
    }

    /** vN(1~5) 백업을 테스트에서 직접 만든다 (SMEMOAR1~5 레이아웃) */
    private fun legacyArchive(
        version: Int,
        memos: List<MemoRecord>,
        photos: List<ArchivePhoto>,
        groups: List<TagGroup>
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMOAR$version".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(memos.size)
            for (m in memos) {
                writeStr(out, m.id); writeStr(out, m.title); writeStr(out, m.body)
                out.writeInt(m.tags.size); for (t in m.tags) writeStr(out, t)
                out.writeBoolean(m.pinned); out.writeBoolean(m.isSecret)
                out.writeLong(m.createdAt); out.writeLong(m.updatedAt)
                out.writeInt(m.photos.size)
                for (p in m.photos) { writeStr(out, p.id); writeStr(out, p.fileName); writeStr(out, p.caption) }
                if (version >= 2) {
                    var flags = 0
                    if (m.lockSalt != null) flags = flags or 1
                    if (m.lockHash != null) flags = flags or 2
                    if (m.lockHint != null) flags = flags or 4
                    out.writeInt(flags)
                    if (m.lockSalt != null) writeStr(out, m.lockSalt)
                    if (m.lockHash != null) writeStr(out, m.lockHash)
                    out.writeInt(m.lockIterations)
                    if (m.lockHint != null) writeStr(out, m.lockHint)
                }
                if (version >= 3) out.writeInt(m.lockDigits)
                if (version >= 5) writeStr(out, m.icon)
            }
            out.writeInt(photos.size)
            for (p in photos) {
                writeStr(out, p.id); writeStr(out, p.fileName); writeStr(out, p.caption)
                out.writeInt(p.bytes.size); out.write(p.bytes)
            }
            if (version >= 4) {
                out.writeInt(groups.size)
                for (g in groups) {
                    writeStr(out, g.id); writeStr(out, g.name)
                    out.writeInt(g.tags.size); for (t in g.tags) writeStr(out, t)
                }
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun legacySmemoar1Through5_stillDecodeWithEmptyMemoOrder() {
        val photos = listOf(ArchivePhoto("p1", "a.jpg", "설명", bytesA))
        val groups = listOf(TagGroup("group-1", "중요", listOf("가족", "카드")))
        val plain = fullMemo("m-1").copy(
            isSecret = false, pinned = false, icon = "",
            lockSalt = null, lockHash = null, lockIterations = 0, lockHint = null, lockDigits = PinKeypad.FORMAT_UNKNOWN
        )
        val locked = fullMemo("m-2").copy(photos = emptyList(), icon = "📧")

        for (version in 1..5) {
            val memos = when (version) {
                1 -> listOf(plain)
                2 -> listOf(locked.copy(lockDigits = PinKeypad.FORMAT_UNKNOWN, icon = "")) // v1.1.0 에는 형식·아이콘 정보가 없다
                3 -> listOf(locked.copy(icon = ""))
                4 -> listOf(locked.copy(icon = ""))
                else -> listOf(locked)
            }
            val legacyGroups = if (version >= 4) groups else emptyList()
            val bytes = legacyArchive(version, memos, if (version == 1) photos else emptyList(), legacyGroups)
            val decoded = ArchiveCodec.decodeArchive(bytes)
            assertEquals("v$version memos", memos, decoded.memos)
            assertEquals("v$version groups", legacyGroups, decoded.tagGroups)
            assertTrue("v$version memoOrder", decoded.memoOrder.isEmpty())
            if (version == 1) {
                assertArrayEquals(bytesA, decoded.photos[0].bytes)
                assertFalse(decoded.memos[0].isLocked)
            } else {
                assertTrue(decoded.memos[0].hasIndividualLock)
            }
        }
    }

    @Test
    fun smemoar5Decoded_restoreMemoOrderKeepsLocalOrder() {
        // 옛 백업(SMEMOAR5)에는 순서가 없으므로 빈 순서로 읽히고, 기존 로컬 순서를 그대로 쓴다
        val memo = memo("m-1", title = "제목", body = "본문")
        val legacy = legacyArchive(5, listOf(memo), emptyList(), emptyList())
        val decoded = ArchiveCodec.decodeArchive(legacy)
        assertTrue(decoded.memoOrder.isEmpty())
        val merged = MemoDedup.merge(emptyList(), decoded.memos).merged
        // 순서 정보가 전혀 없으면 빈 목록 → 기본 정렬(그대로 보임)
        assertEquals(emptyList<String>(), MemoDedup.restoreMemoOrder(emptyList(), decoded.memoOrder, merged))
        assertEquals(listOf("m-1"), MemoOrder.applyOrder(merged, emptyList()).map { it.id })
    }
}
