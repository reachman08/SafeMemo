package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.5.2 드래그 순서 이동 계산 단위 테스트 (순수 Kotlin)
 *
 * v1.5.1 크래시: 드래그 중 `host.removeView(card)` → 그 카드가 현재 터치 타깃이라 Android 가
 * ACTION_CANCEL 을 동기 전달 → 리스너가 finishCardDrag 를 재귀 호출해 dragViews 를 비움 →
 * 이어서 실행된 `dragViews[i] = ...` 에서 IndexOutOfBoundsException.
 * v1.5.2 는 드래그 중 자식 순서를 건드리지 않고 이 순수 함수들로만 계산한다.
 *
 * - host 자식(헤더·추가 알약·빈 안내 등 카드 아닌 자식 포함) → 카드 인덱스 매핑
 * - 카드 0 · 가운데 · 마지막 카드 · 98개 메모에서 위/아래 이동
 * - 형제 카드가 비켜줄 슬롯 수(shiftSlots)와 최종 ID 순서(moveIds, applyVisibleMove)
 * - 빈 목록·잘못된 인덱스·NaN·중복·카드 아닌 tag 같은 잘못된 입력의 안전한 처리
 */
class DragReorderTest {

    // ---------- host 자식 위치 ↔ 카드 인덱스 (비카드 헤더 오프셋) ----------

    @Test
    fun cardIndexOf_skipsNonCardHeaderPillAndEmptyViews() {
        // 예: 📁 그룹 폴더 안 목록 = [추가 알약, 카드 a, 카드 b, 카드 c]
        val tags = listOf<String?>(null, "a", "b", "c")
        assertEquals(0, DragReorder.cardIndexOf(tags, "a"))
        assertEquals(1, DragReorder.cardIndexOf(tags, "b"))
        assertEquals(2, DragReorder.cardIndexOf(tags, "c"))
    }

    @Test
    fun cardIndexOf_multipleNonCardChildrenAnywhere_areNeverCounted() {
        val tags = listOf<String?>(null, "", "a", null, "b", "", "c")
        assertEquals(0, DragReorder.cardIndexOf(tags, "a"))
        assertEquals(1, DragReorder.cardIndexOf(tags, "b"))
        assertEquals(2, DragReorder.cardIndexOf(tags, "c"))
        // 없는 메모·잘못된 입력
        assertEquals(-1, DragReorder.cardIndexOf(tags, "zzz"))
        assertEquals(-1, DragReorder.cardIndexOf(tags, ""))
        assertEquals(-1, DragReorder.cardIndexOf(tags, null))
        assertEquals(-1, DragReorder.cardIndexOf(emptyList(), "a"))
    }

    @Test
    fun cardIndexOfChild_mapsHostChildPositionNotMemoIndex() {
        // host 자식: [0]=알약(비카드), [1]=카드 a, [2]=카드 b, [3]=카드 c
        val tags = listOf<String?>(null, "a", "b", "c")
        assertEquals(-1, DragReorder.cardIndexOfChild(tags, 0)) // 알약은 카드가 아니다
        assertEquals(0, DragReorder.cardIndexOfChild(tags, 1))
        assertEquals(1, DragReorder.cardIndexOfChild(tags, 2))
        assertEquals(2, DragReorder.cardIndexOfChild(tags, 3))
        assertEquals(-1, DragReorder.cardIndexOfChild(tags, 4))
        assertEquals(-1, DragReorder.cardIndexOfChild(tags, -1))
        assertEquals(-1, DragReorder.cardIndexOfChild(emptyList(), 0))
    }

    @Test
    fun cardIndexOf_andCardIndexOfChild_agreeForEveryCard() {
        val tags = listOf<String?>(null, "a", null, "b", "c", "", "d")
        for (hostIndex in tags.indices) {
            val cardIndex = DragReorder.cardIndexOfChild(tags, hostIndex)
            if (cardIndex >= 0) {
                val memoId = tags[hostIndex]!!
                assertEquals(cardIndex, DragReorder.cardIndexOf(tags, memoId))
            }
        }
    }

    @Test
    fun isCardTag_blankAndNullAreNotCards() {
        assertTrue(DragReorder.isCardTag("m-1"))
        assertTrue(!DragReorder.isCardTag(null))
        assertTrue(!DragReorder.isCardTag(""))
    }

    // ---------- 슬롯 중심·목표 인덱스 ----------

    @Test
    fun slotCenters_computesTopPlusHalfHeight_andHandlesEmpty() {
        assertEquals(
            listOf(50f, 150f, 250f),
            DragReorder.slotCenters(listOf(0, 100, 200), listOf(100, 100, 100))
        )
        assertEquals(emptyList<Float>(), DragReorder.slotCenters(emptyList(), emptyList()))
        // 길이가 다르면 짧은 쪽만큼만
        assertEquals(listOf(50f, 150f), DragReorder.slotCenters(listOf(0, 100, 200), listOf(100, 100)))
        assertEquals(emptyList<Float>(), DragReorder.slotCenters(listOf(0, 100), emptyList()))
    }

    @Test
    fun targetIndex_emptySlots_returnsMinusOne() {
        assertEquals(-1, DragReorder.targetIndex(120f, emptyList(), 0))
        assertEquals(-1, DragReorder.targetIndex(Float.NaN, emptyList(), 3))
    }

    @Test
    fun targetIndex_NaNOrWeirdCurrent_isCoercedSafely() {
        val centers = listOf(50f, 150f, 250f)
        assertEquals(0, DragReorder.targetIndex(Float.NaN, centers, -5))
        assertEquals(2, DragReorder.targetIndex(Float.NaN, centers, 99))
        assertEquals(1, DragReorder.targetIndex(Float.NaN, centers, 1))
    }

    @Test
    fun targetIndex_nearestSlotCenter_winsWithMidpointThreshold() {
        val centers = listOf(50f, 150f, 250f)
        // 슬롯 0의 중심 그대로
        assertEquals(0, DragReorder.targetIndex(50f, centers, 0))
        // 슬롯 0↔1 중간(100)보다 조금 못 미치면 아직 0
        assertEquals(0, DragReorder.targetIndex(99f, centers, 0))
        // 중간을 넘으면 1
        assertEquals(1, DragReorder.targetIndex(101f, centers, 0))
        // 슬롯 1↔2 중간(200)을 넘으면 2
        assertEquals(2, DragReorder.targetIndex(201f, centers, 1))
        assertEquals(1, DragReorder.targetIndex(199f, centers, 2))
    }

    // ---------- 카드 0 · 가운데 · 마지막 카드 · 98개 ----------

    @Test
    fun dragCard0_down_throughAllSlots_andUpClampsAtZero() {
        val n = 6
        val tops = (0 until n).map { it * 100 }
        val heights = List(n) { 80 }
        val centers = DragReorder.slotCenters(tops, heights) // 40, 140, 240, ...
        // 카드 0을 아래로: 슬롯 0 → 1 → 2 → ... → 마지막
        var current = 0
        for (targetY in listOf(45f, 150f, 250f, 350f, 450f, 600f)) {
            current = DragReorder.targetIndex(targetY, centers, current)
        }
        assertEquals(n - 1, current)
        // 카드 0을 위로: 0보다 위로 아무리 끌어도 0에서 멈춘다
        assertEquals(0, DragReorder.targetIndex(-500f, centers, 0))
        assertEquals(0, DragReorder.targetIndex(-1f, centers, 0))
    }

    @Test
    fun dragLastCard_upAndDown_lastSlotClamps() {
        val n = 5
        val centers = DragReorder.slotCenters((0 until n).map { it * 100 }, List(n) { 80 })
        // 마지막(4)을 위로
        var current = n - 1
        for (targetY in listOf(400f, 300f, 200f, 100f, 0f, -100f)) {
            current = DragReorder.targetIndex(targetY, centers, current)
        }
        assertEquals(0, current)
        // 마지막을 아래로는 마지막에서 멈춘다
        assertEquals(n - 1, DragReorder.targetIndex(10_000f, centers, n - 1))
        // 마지막 카드가 위로 한 칸: 슬롯 4 → 3 (슬롯 중심 240 ↔ 340 사이 중간 290을 넘으면 3)
        assertEquals(3, DragReorder.targetIndex(320f, centers, 4))
        assertEquals(4, DragReorder.targetIndex(395f, centers, 4))
    }

    @Test
    fun dragWith98Memos_firstToLastAndMiddle() {
        val n = 98
        val pitch = 120
        val tops = (0 until n).map { it * pitch }
        val heights = List(n) { 100 }
        val centers = DragReorder.slotCenters(tops, heights)
        assertEquals(n, centers.size)

        // 카드 0을 맨 아래로
        assertEquals(n - 1, DragReorder.targetIndex(centers.last(), centers, 0))
        // 카드 97을 맨 위로
        assertEquals(0, DragReorder.targetIndex(centers.first(), centers, n - 1))
        // 가운데 카드 49 → 50 → 48
        assertEquals(50, DragReorder.targetIndex(centers[50], centers, 49))
        assertEquals(48, DragReorder.targetIndex(centers[48], centers, 49))
        // 아주 먼 좌표도 범위 안
        val farDown = DragReorder.targetIndex(1_000_000f, centers, 0)
        val farUp = DragReorder.targetIndex(-1_000_000f, centers, 0)
        assertEquals(n - 1, farDown)
        assertEquals(0, farUp)
    }

    // ---------- 형제 카드가 비켜줄 슬롯 수 ----------

    @Test
    fun shiftSlots_draggingDown_siblingsMoveUp() {
        // [A,B,C,D] 에서 A(0)를 C(2) 자리로
        assertEquals(0, DragReorder.shiftSlots(0, 0, 2))  // 끌고 있는 카드 자신
        assertEquals(-1, DragReorder.shiftSlots(1, 0, 2)) // B 위로
        assertEquals(-1, DragReorder.shiftSlots(2, 0, 2)) // C 위로
        assertEquals(0, DragReorder.shiftSlots(3, 0, 2))  // D 그대로
    }

    @Test
    fun shiftSlots_draggingUp_siblingsMoveDown() {
        // [A,B,C,D] 에서 D(3)를 B(1) 자리로
        assertEquals(0, DragReorder.shiftSlots(0, 3, 1))  // A 그대로
        assertEquals(1, DragReorder.shiftSlots(1, 3, 1))  // B 아래로
        assertEquals(1, DragReorder.shiftSlots(2, 3, 1))  // C 아래로
        assertEquals(0, DragReorder.shiftSlots(3, 3, 1))  // D 자신
    }

    @Test
    fun shiftSlots_noChangeAndInvalidInputs_areZero() {
        assertEquals(0, DragReorder.shiftSlots(1, 2, 2))
        assertEquals(0, DragReorder.shiftSlots(-1, 0, 2))
        assertEquals(0, DragReorder.shiftSlots(1, -1, 2))
        assertEquals(0, DragReorder.shiftSlots(1, 0, -1))
    }

    @Test
    fun shiftSlots_dragFromFirstToLastWith98Memos_everyoneElseMovesUpByOne() {
        val n = 98
        val from = 0
        val to = n - 1
        assertEquals(0, DragReorder.shiftSlots(0, from, to))
        for (i in 1 until n) {
            assertEquals(-1, DragReorder.shiftSlots(i, from, to))
        }
    }

    // ---------- 최종 ID 순서 ----------

    @Test
    fun moveIds_card0DownOne_andBackUp() {
        val ids = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), DragReorder.moveIds(ids, 0, 1))
        assertEquals(listOf("b", "c", "a"), DragReorder.moveIds(ids, 0, 2))
        assertEquals(listOf("a", "b", "c"), DragReorder.moveIds(ids, 0, 0))
        // 원본 불변
        assertEquals(listOf("a", "b", "c"), ids)
    }

    @Test
    fun moveIds_lastCardToTop_andTopToLast() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(listOf("d", "a", "b", "c"), DragReorder.moveIds(ids, 3, 0))
        assertEquals(listOf("b", "c", "d", "a"), DragReorder.moveIds(ids, 0, 3))
    }

    @Test
    fun moveIds_invalidOrEmpty_returnsCopyWithoutCrash() {
        val ids = listOf("a", "b")
        assertEquals(ids, DragReorder.moveIds(ids, -1, 1))
        assertEquals(ids, DragReorder.moveIds(ids, 0, 2))
        assertEquals(ids, DragReorder.moveIds(ids, 5, 0))
        assertEquals(emptyList<String>(), DragReorder.moveIds(emptyList(), 0, 1))
        val out = DragReorder.moveIds(ids, 0, 0)
        assertNotSame(ids, out)
        assertEquals(ids, out)
    }

    @Test
    fun moveIds_with98Memos_firstToLastAndBack() {
        val ids = (0 until 98).map { "m-$it" }
        val down = DragReorder.moveIds(ids, 0, 97)
        assertEquals(98, down.size)
        assertEquals("m-1", down.first())
        assertEquals("m-0", down.last())
        assertEquals(ids, DragReorder.moveIds(down, 97, 0))

        val middle = DragReorder.moveIds(ids, 49, 50)
        assertEquals("m-50", middle[49])
        assertEquals("m-49", middle[50])
        assertEquals(98, middle.toSet().size)
        assertEquals(98, middle.size)
    }

    // ---------- 보이는 부분집합(전체 · 📁 그룹 폴더) → 전체 순서에 반영 ----------

    @Test
    fun applyVisibleMove_fullList_movesLikeDrag() {
        val full = listOf("a", "b", "c", "d")
        val out = DragReorder.applyVisibleMove(full, full, 0, 2)
        assertEquals(listOf("b", "c", "a", "d"), out)
    }

    @Test
    fun applyVisibleMove_groupFolderSubset_keepsHiddenMemosInTheirSlots() {
        // 전체 [A,B,C,D,E], 이 📁 그룹 폴더에 보이는 메모는 [B,D] 뿐
        val full = listOf("A", "B", "C", "D", "E")
        val visible = listOf("B", "D")
        // B(보이는 0번)를 D 자리로 → 보이는 순서 [D,B] → 전체 [A,D,C,B,E]
        assertEquals(listOf("A", "D", "C", "B", "E"), DragReorder.applyVisibleMove(full, visible, 0, 1))
        // 제자리면 그대로
        assertEquals(full, DragReorder.applyVisibleMove(full, visible, 0, 0))
    }

    @Test
    fun applyVisibleMove_invalidInputs_returnFullOrderUnchanged() {
        val full = listOf("a", "b")
        assertEquals(full, DragReorder.applyVisibleMove(full, emptyList(), 0, 1))
        assertEquals(emptyList<String>(), DragReorder.applyVisibleMove(emptyList(), emptyList(), 0, 1))
        assertEquals(full, DragReorder.applyVisibleMove(full, listOf("a", "b"), -1, 1))
        assertEquals(full, DragReorder.applyVisibleMove(full, listOf("a", "b"), 0, 5))
        // 보이는 목록에 없는 ID·중복·부분집합 크기 불일치는 MemoOrder.reorderVisible 이 원본을 돌려준다
        assertEquals(full, DragReorder.applyVisibleMove(full, listOf("x", "y"), 0, 1))
        assertEquals(full, DragReorder.applyVisibleMove(full, listOf("a", "a"), 0, 1))
    }

    @Test
    fun applyVisibleMove_with98Memos_matchesExpectedOrder() {
        val full = (0 until 98).map { "m-$it" }
        val out = DragReorder.applyVisibleMove(full, full, 0, 97)
        assertEquals(98, out.size)
        assertEquals("m-1", out.first())
        assertEquals("m-0", out.last())
        // 나머지 96개 순서는 그대로
        for (i in 1..96) assertEquals("m-$i", out[i - 1])
    }

    // ---------- v1.5.1 크래시 재현 방지: 드래그 중에는 아무것도 변형하지 않는다 ----------

    @Test
    fun dragSequence_neverMutatesInputLists_andLastStepGivesFinalOrder() {
        val startTags = listOf<String?>("a", "b", "c", "d")
        val startSnapshot = startTags.toList()
        val startIds = startTags.filterNotNull()
        val full = listOf("a", "b", "c", "d")

        // 카드 0(a)을 아래로 끌며 여러 tick 계산 (드래그 중 리스트/자식 순서는 그대로)
        val tops = listOf(0, 120, 240, 360)
        val heights = listOf(100, 100, 100, 100)
        val centers = DragReorder.slotCenters(tops, heights)
        var index = 0
        for (y in listOf(120f, 250f, 380f)) {
            index = DragReorder.targetIndex(y, centers, index)
            // 비켜줄 슬롯 계산은 순수 함수 — 입력(startTags)을 바꾸지 않는다
            for (j in startTags.indices) DragReorder.shiftSlots(j, 0, index)
            assertEquals(startSnapshot, startTags)
            assertEquals(listOf("a", "b", "c", "d"), startIds)
        }
        assertEquals(3, index)
        // 손을 뗄 때 한 번만 최종 순서 확정
        val finalOrder = DragReorder.applyVisibleMove(full, startIds, 0, index)
        assertEquals(listOf("b", "c", "d", "a"), finalOrder)
        // 원본은 여전히 그대로
        assertEquals(listOf("a", "b", "c", "d"), full)
    }
}
