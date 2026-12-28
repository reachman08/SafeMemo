package com.jihoon.safememo.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.5: 제목 맨 위로 스크롤 정책 단위 테스트.
 * - 손으로 한 글자씩 치는 타이핑은 절대 스크롤을 건드리지 않는다
 * - 삼성/지보드 클립보드·붙여넣기로 여러 글자가 들어오면 맨 위로
 * - 줄바꿈이 섞인 여러 글자 삽입도 맨 위로
 * - 붙여넣기 메뉴 · 저장 · 열기 같은 명시적 동작은 항상 맨 위로
 * - 240dp 넘게 내려갔을 때만 '↑ 맨 위' 알약 버튼 표시
 */
class ScrollToTopPolicyTest {

    // ---- 손 타이핑: 절대 건드리지 않는다 ----

    @Test
    fun normalSingleCharTyping_neverScrolls() {
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("a"))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("가"))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("1"))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert(" "))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert(" "))
    }

    @Test
    fun singleEnterKey_doesNotScroll() {
        // 직접 Enter 한 번은 손 타이핑의 일부 — 화면이 튀지 않는다
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("\n"))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("\r"))
    }

    @Test
    fun emptyOrNullInsert_doesNotScroll() {
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert(null))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert(""))
    }

    // ---- 삼성/지보드 클립보드에서 한 번에 여러 글자 넣기 ----

    @Test
    fun samsungClipboardMultiCharInsert_scrolls() {
        val clipboard = "오늘 회의에서 정한 내용을 메모장에 붙여넣기 합니다"
        assertTrue(clipboard.length >= ScrollToTopPolicy.LARGE_INSERT_THRESHOLD)
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert(clipboard))
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("a".repeat(20)))
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("01234567890123456789"))
    }

    @Test
    fun shortSingleLineInsert_underThreshold_doesNotScroll() {
        // 20자 미만의 한 줄 삽입은 자동 스크롤하지 않는다 (짧은 단어 자동 완성·오타 수정을 방해하지 않게)
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("안녕하세요"))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("a".repeat(19)))
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("a".repeat(20)))
    }

    @Test
    fun customThreshold_isHonored() {
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("abcde", threshold = 5))
        assertFalse(ScrollToTopPolicy.shouldScrollOnInsert("abcd", threshold = 5))
    }

    // ---- 줄바꿈이 섞인 삽입 ----

    @Test
    fun multilineInsert_scrollsEvenIfShort() {
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("첫 줄\n둘째 줄"))
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("a\n"))
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("a\r\nb"))
        assertTrue(ScrollToTopPolicy.shouldScrollOnInsert("\n\n"))
    }

    // ---- 명시적 동작: 붙여넣기 메뉴 · 저장 · 열기 ----

    @Test
    fun explicitPasteSaveOpenAlwaysScroll() {
        assertTrue(ScrollToTopPolicy.shouldScrollOnPasteAction())
        assertTrue(ScrollToTopPolicy.shouldScrollOnSave())
        assertTrue(ScrollToTopPolicy.shouldScrollOnOpen())
    }

    @Test
    fun keyboardClose_scrollsOnlyAfterAddingContent() {
        assertTrue(ScrollToTopPolicy.shouldScrollOnKeyboardClose(hadInsert = true))
        assertFalse(ScrollToTopPolicy.shouldScrollOnKeyboardClose(hadInsert = false))
    }

    // ---- '↑ 맨 위' 알약 버튼 ----

    @Test
    fun quickButton_showsOnlyWhenScrolledDown() {
        val threshold = 240 * 3 // 예: 240dp × density 3
        assertFalse(ScrollToTopPolicy.shouldShowQuickButton(0, threshold))
        assertFalse(ScrollToTopPolicy.shouldShowQuickButton(240, threshold))
        assertFalse(ScrollToTopPolicy.shouldShowQuickButton(threshold, threshold))
        assertTrue(ScrollToTopPolicy.shouldShowQuickButton(threshold + 1, threshold))
        assertTrue(ScrollToTopPolicy.shouldShowQuickButton(5000, threshold))
    }

    @Test
    fun isAtTop_matchesZeroAndNegative() {
        assertTrue(ScrollToTopPolicy.isAtTop(0))
        assertTrue(ScrollToTopPolicy.isAtTop(-1))
        assertFalse(ScrollToTopPolicy.isAtTop(1))
    }

    @Test
    fun constants_areStable() {
        assertTrue(ScrollToTopPolicy.LARGE_INSERT_THRESHOLD == 20)
        assertTrue(ScrollToTopPolicy.QUICK_BUTTON_THRESHOLD_DP == 240)
        assertTrue(ScrollToTopPolicy.SETTLE_DELAY_MS == 120L)
    }
}
