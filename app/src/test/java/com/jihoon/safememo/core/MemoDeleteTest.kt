package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.7 목록에서 선택한 메모 삭제 — 순수 Kotlin 계획([MemoDelete.plan]) 단위 테스트.
 * - 한 개 삭제, 여러 개 삭제, 남는 메모는 원래 순서·인스턴스 그대로
 * - 잠긴 메모(비밀 메모·개별 비밀번호)는 개수만 센다
 * - 모르는(오래된) 선택 ID 는 무시하고, 빈 선택은 아무것도 바꾸지 않는다
 */
class MemoDeleteTest {

    private fun memo(
        id: String,
        isSecret: Boolean = false,
        lockHash: String? = null,
        photos: List<PhotoRef> = emptyList(),
        title: String = "메모 $id"
    ) = MemoRecord(
        id = id,
        title = title,
        body = "본문 $id",
        tags = listOf("태그$id"),
        pinned = false,
        isSecret = isSecret,
        createdAt = 1_600_000_000_000L,
        updatedAt = 1_700_000_000_000L,
        photos = photos,
        lockSalt = if (lockHash != null) "c2FsdA" else null,
        lockHash = lockHash,
        lockIterations = if (lockHash != null) 120_000 else 0,
        lockHint = if (lockHash != null) "힌트" else null,
        lockDigits = if (lockHash != null) PinKeypad.FORMAT_FOUR_DIGITS else PinKeypad.FORMAT_UNKNOWN
    )

    @Test
    fun plan_singleDelete_removesOnlyThatMemo() {
        val a = memo("a")
        val b = memo("b")
        val c = memo("c")
        val plan = MemoDelete.plan(listOf(a, b, c), setOf("b"))
        assertEquals(listOf("b"), plan.targetIds)
        assertEquals(1, plan.deleteCount)
        assertEquals(0, plan.lockedCount)
        assertFalse(plan.hasLocked)
        assertFalse(plan.isEmpty)
        assertEquals(listOf(a, c), plan.remaining)
    }

    @Test
    fun plan_multiDelete_keepsRemainingInOriginalOrder() {
        val a = memo("a")
        val b = memo("b")
        val c = memo("c")
        val d = memo("d")
        val plan = MemoDelete.plan(listOf(a, b, c, d), linkedSetOf("d", "a"))
        // 대상은 메모 목록 순서 [a, d] 로 정리된다
        assertEquals(listOf("a", "d"), plan.targetIds)
        assertEquals(2, plan.deleteCount)
        assertEquals(listOf(b, c), plan.remaining)
    }

    @Test
    fun plan_countsLockedSecretAndPasswordMemos() {
        val plain = memo("plain")
        val secret = memo("secret", isSecret = true)
        val pwLocked = memo("pw", lockHash = "aGFzaA")
        val plan = MemoDelete.plan(listOf(plain, secret, pwLocked), setOf("plain", "secret", "pw"))
        assertEquals(3, plan.deleteCount)
        assertEquals(2, plan.lockedCount)
        assertTrue(plan.hasLocked)
        assertTrue(plan.remaining.isEmpty())
        // 잠긴 메모의 개수만 셀 뿐, 계획에는 내용이 따로 담기지 않는다
        assertEquals(listOf("plain", "secret", "pw"), plan.targetIds)
    }

    @Test
    fun plan_ignoresUnknownAndStaleIds() {
        val a = memo("a")
        val b = memo("b")
        val plan = MemoDelete.plan(listOf(a, b), setOf("a", "already-deleted", "not-a-memo", ""))
        assertEquals(listOf("a"), plan.targetIds)
        assertEquals(1, plan.deleteCount)
        assertEquals(listOf(b), plan.remaining)
    }

    @Test
    fun plan_onlyStaleIds_isEmptyPlanAndKeepsEverything() {
        val a = memo("a")
        val b = memo("b")
        val plan = MemoDelete.plan(listOf(a, b), setOf("gone-1", "gone-2"))
        assertTrue(plan.isEmpty)
        assertEquals(0, plan.deleteCount)
        assertEquals(0, plan.lockedCount)
        assertTrue(plan.targetIds.isEmpty())
        assertEquals(listOf(a, b), plan.remaining)
    }

    @Test
    fun plan_emptySelection_changesNothing() {
        val a = memo("a")
        val b = memo("b")
        val plan = MemoDelete.plan(listOf(a, b), emptySet())
        assertTrue(plan.isEmpty)
        assertEquals(0, plan.deleteCount)
        assertEquals(0, plan.lockedCount)
        assertFalse(plan.hasLocked)
        assertTrue(plan.photoIds.isEmpty())
        assertEquals(listOf(a, b), plan.remaining)
    }

    @Test
    fun plan_emptyMemoList_isEmptyPlan() {
        val plan = MemoDelete.plan(emptyList(), setOf("a"))
        assertTrue(plan.isEmpty)
        assertTrue(plan.remaining.isEmpty())
        assertEquals(0, plan.lockedCount)
    }

    @Test
    fun plan_keepsUnselectedMemosUntouched_sameInstances() {
        val keep1 = memo("k1", photos = listOf(PhotoRef("p1", "a.jpg", "설명")))
        val del = memo("del")
        val keep2 = memo("k2", isSecret = true)
        val all = listOf(keep1, del, keep2)
        val plan = MemoDelete.plan(all, setOf("del"))
        assertEquals(2, plan.remaining.size)
        assertSame(keep1, plan.remaining[0])
        assertSame(keep2, plan.remaining[1])
        assertEquals(keep1, plan.remaining[0])
        assertEquals(listOf(PhotoRef("p1", "a.jpg", "설명")), plan.remaining[0].photos)
        assertEquals(listOf("태그del"), del.tags) // 삭제 대상의 원본 객체도 변형하지 않는다
    }

    @Test
    fun plan_collectsPhotoIdsOfDeletedMemosOnly_distinctInOrder() {
        val a = memo("a", photos = listOf(PhotoRef("p1", "1.jpg", ""), PhotoRef("p2", "2.jpg", "설명")))
        val b = memo("b", photos = listOf(PhotoRef("p2", "2.jpg", "중복"), PhotoRef("p3", "3.jpg", "")))
        val keep = memo("keep", photos = listOf(PhotoRef("p9", "9.jpg", "")))
        val plan = MemoDelete.plan(listOf(a, b, keep), setOf("a", "b"))
        assertEquals(listOf("p1", "p2", "p3"), plan.photoIds)
        assertEquals(listOf(keep), plan.remaining)
        assertEquals(listOf("p9"), plan.remaining[0].photoIds)
    }

    @Test
    fun plan_duplicateSelectedIdsAndMemoIds_countedOnce() {
        val a = memo("a")
        val b = memo("b")
        val plan = MemoDelete.plan(listOf(a, a, b), listOf("a", "a", "b"))
        assertEquals(listOf("a", "b"), plan.targetIds)
        assertEquals(2, plan.deleteCount)
        assertTrue(plan.remaining.isEmpty())
    }
}
