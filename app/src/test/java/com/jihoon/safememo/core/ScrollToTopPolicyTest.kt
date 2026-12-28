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
 * - v1.4.6: '↑ 맨 위' 버튼은 편집기 안이면 스크롤 위치와 상관없이 항상 보인다(240dp 문턱 없음)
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

    // ---- v1.4.6: '↑ 맨 위' 버튼은 편집기에서 항상 보인다 ----

    @Test
    fun topButton_alwaysVisibleInsideEditor() {
        // 스크롤 위치·저장 전 여부·키보드 상태를 따지지 않는다 — 편집기 안이면 언제나 true
        assertTrue(ScrollToTopPolicy.shouldShowTopButton(inEditor = true))
    }

    @Test
    fun topButton_notShownOutsideEditor() {
        assertFalse(ScrollToTopPolicy.shouldShowTopButton(inEditor = false))
    }

    @Test
    fun topButton_alwaysScrollsToTop() {
        // 이미 맨 위에 있어도 눌리면 맨 위로 — 키보드가 열려 있어도, 저장 전이어도 동작한다
        assertTrue(ScrollToTopPolicy.shouldScrollOnTopButton())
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
        assertTrue(ScrollToTopPolicy.SETTLE_DELAY_MS == 120L)
    }
}
