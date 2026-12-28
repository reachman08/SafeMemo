package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinKeypadTest {

    // ---------- 4자리 자동 확인 상태 머신 ----------

    @Test
    fun entry_autoSubmitsOnFourthDigit() {
        val s = PinKeypad.EntryState()
        assertEquals(PinKeypad.PIN_LENGTH, s.length)
        assertNull(s.appendDigit('1'))
        assertEquals(1, s.count)
        assertFalse(s.busy)
        assertNull(s.appendDigit('2'))
        assertNull(s.appendDigit('3'))
        assertEquals(3, s.count)
        assertFalse(s.isComplete)

        // 4번째 숫자에서 완성된 PIN 을 돌려주고 busy 가 된다 (확인 버튼 없음)
        val submitted = s.appendDigit('4')
        assertEquals("1234", submitted)
        assertTrue(s.busy)
        assertTrue(s.isComplete)
        assertEquals("1234", s.text)
    }

    @Test
    fun entry_ignoresInputWhileBusy() {
        val s = PinKeypad.EntryState()
        "1234".forEach { s.appendDigit(it) }
        assertTrue(s.busy)
        // 검증 중에는 추가 입력·삭제·전체 지움 모두 무시
        assertNull(s.appendDigit('5'))
        assertEquals("1234", s.text)
        assertFalse(s.backspace())
        assertEquals("1234", s.text)
    }

    @Test
    fun entry_ignoresNonDigitsAndOverflow() {
        val s = PinKeypad.EntryState()
        assertNull(s.appendDigit('a'))
        assertNull(s.appendDigit(' '))
        assertNull(s.appendDigit('*'))
        assertEquals(0, s.count)
        "1234".forEach { s.appendDigit(it) }
        assertNull(s.appendDigit('9'))
        assertEquals("1234", s.text)
    }

    @Test
    fun entry_backspaceRemovesLastDigit() {
        val s = PinKeypad.EntryState()
        s.appendDigit('1')
        s.appendDigit('2')
        assertTrue(s.backspace())
        assertEquals("1", s.text)
        assertTrue(s.backspace())
        assertFalse(s.backspace())
        assertEquals(0, s.count)
        assertNull(s.appendDigit('9'))
    }

    @Test
    fun entry_clearAllRemovesDigitsButKeepsBusy() {
        val s = PinKeypad.EntryState()
        s.appendDigit('1')
        s.appendDigit('2')
        s.clear()
        assertEquals(0, s.count)
        assertFalse(s.busy)
        // 전체 지우기 뒤 다시 입력 가능
        assertEquals("5678", listOf('5', '6', '7', '8').mapNotNull { s.appendDigit(it) }.single())
    }

    @Test
    fun entry_wrongAttemptReset_clearsDotsAndAllowsImmediateRetype() {
        val s = PinKeypad.EntryState()
        "1111".forEach { s.appendDigit(it) }
        assertTrue(s.busy)
        // 틀렸을 때: reset 으로 점을 지우고 잠금 해제
        s.reset()
        assertFalse(s.busy)
        assertEquals(0, s.count)
        assertFalse(s.isComplete)
        // 바로 다시 입력
        val retry = StringBuilder()
        "1234".forEach { retry.append(s.appendDigit(it) ?: "") }
        assertEquals("1234", retry.toString())
        assertTrue(s.busy)
    }

    // ---------- 입력 → 한 번 더 확인 흐름 ----------

    @Test
    fun setup_firstThenConfirmMatch_succeeds() {
        val flow = PinKeypad.SetupFlow()
        assertFalse(flow.hasFirst)
        assertTrue(flow.submitFirst("2468"))
        assertTrue(flow.hasFirst)
        assertEquals("2468", flow.first)
        assertTrue(flow.submitConfirm("2468"))
    }

    @Test
    fun setup_confirmMismatch_resetsFirst() {
        val flow = PinKeypad.SetupFlow()
        assertTrue(flow.submitFirst("2468"))
        assertFalse(flow.submitConfirm("2469"))
        assertFalse(flow.hasFirst)
        assertNull(flow.first)
        // 처음부터 다시
        assertTrue(flow.submitFirst("1357"))
        assertTrue(flow.submitConfirm("1357"))
    }

    @Test
    fun setup_rejectsWrongLengthOrNonDigits() {
        val flow = PinKeypad.SetupFlow()
        assertFalse(flow.submitFirst("123"))
        assertFalse(flow.submitFirst("12345"))
        assertFalse(flow.submitFirst("12a4"))
        assertFalse(flow.hasFirst)
        // first 없이 확인만 하면 실패
        assertFalse(flow.submitConfirm("1234"))
    }

    @Test
    fun setup_resetClearsFirst() {
        val flow = PinKeypad.SetupFlow()
        assertTrue(flow.submitFirst("0000"))
        flow.reset()
        assertFalse(flow.hasFirst)
        assertFalse(flow.submitConfirm("0000"))
    }

    // ---------- 옛 PIN 형식 / 긴 암호 대체 입력 판별 ----------

    @Test
    fun formatOf_fourDigitNumericOnly() {
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, PinKeypad.formatOf("0000"))
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, PinKeypad.formatOf("9876"))
        assertEquals(PinKeypad.FORMAT_LONG, PinKeypad.formatOf("12345"))
        assertEquals(PinKeypad.FORMAT_LONG, PinKeypad.formatOf("123456"))
        assertEquals(PinKeypad.FORMAT_LONG, PinKeypad.formatOf("12a4"))
        assertEquals(PinKeypad.FORMAT_LONG, PinKeypad.formatOf("open-sesame"))
        assertEquals(PinKeypad.FORMAT_LONG, PinKeypad.formatOf(""))
    }

    @Test
    fun isFourDigitPin_boundaries() {
        assertTrue(PinKeypad.isFourDigitPin("4321"))
        assertFalse(PinKeypad.isFourDigitPin(null))
        assertFalse(PinKeypad.isFourDigitPin(""))
        assertFalse(PinKeypad.isFourDigitPin("432"))
        assertFalse(PinKeypad.isFourDigitPin("43210"))
        assertFalse(PinKeypad.isFourDigitPin("43 1"))
    }

    @Test
    fun fallbackLink_shownUnlessKnownFourDigit() {
        // 4자리 숫자로 확인된 경우만 링크를 숨긴다
        assertFalse(PinKeypad.showsLongFallback(PinKeypad.FORMAT_FOUR_DIGITS))
        // v1.1.0 에서 만든 PIN(모름) · 긴/문자 비밀번호 → 링크를 보여 준다
        assertTrue(PinKeypad.showsLongFallback(PinKeypad.FORMAT_UNKNOWN))
        assertTrue(PinKeypad.showsLongFallback(PinKeypad.FORMAT_LONG))
        assertTrue(PinKeypad.showsLongFallback(99))
    }

    @Test
    fun keypadIsDefaultUnlessKnownLong() {
        assertTrue(PinKeypad.usesKeypadByDefault(PinKeypad.FORMAT_FOUR_DIGITS))
        assertTrue(PinKeypad.usesKeypadByDefault(PinKeypad.FORMAT_UNKNOWN))
        assertFalse(PinKeypad.usesKeypadByDefault(PinKeypad.FORMAT_LONG))
    }

    @Test
    fun formatConstants_areDistinct() {
        assertTrue(PinKeypad.FORMAT_UNKNOWN != PinKeypad.FORMAT_FOUR_DIGITS)
        assertTrue(PinKeypad.FORMAT_LONG != PinKeypad.FORMAT_FOUR_DIGITS)
        assertTrue(PinKeypad.FORMAT_UNKNOWN != PinKeypad.FORMAT_LONG)
        assertNotNull(PinKeypad.EntryState())
    }
}
