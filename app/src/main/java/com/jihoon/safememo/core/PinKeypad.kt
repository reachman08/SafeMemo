package com.jihoon.safememo.core

/**
 * v1.2.0: 4자리 숫자 PIN 자동 확인 키패드 상태 머신 (순수 Kotlin · JUnit 테스트 대상).
 *
 * - 숫자를 4개까지 넣으면 "확인" 버튼 없이 자동으로 검증을 시작한다.
 * - 검증 중(busy)에는 입력을 받지 않고, 틀리면 reset() 으로 점을 지워 바로 다시 입력할 수 있게 한다.
 * - 저장된 PIN/비밀번호가 4자리 숫자인지 아닌지(예전 5~6자리 PIN · 문자 비밀번호)를 구분해
 *   숫자 키패드 / 긴 암호·문자 입력 중 어느 쪽을 기본으로 보여 줄지 판단한다.
 */
object PinKeypad {
    /** 자동 확인 키패드의 자리 수 */
    const val PIN_LENGTH = 4

    /** 저장된 암호 형식을 모름 (v1.1.0 에서 만든 4~6자리 PIN) — 키패드를 보여 주되 긴 입력 링크를 크게 표시 */
    const val FORMAT_UNKNOWN = -1

    /** 4자리 숫자 — 숫자 키패드에서 자동 확인 */
    const val FORMAT_FOUR_DIGITS = 4

    /** 4자리 숫자가 아님 (5자리 이상 숫자 또는 문자 포함) — 문자 입력이 기본, 키패드에서 전환 가능 */
    const val FORMAT_LONG = 0

    /** 숫자 키 입력 상태. appendDigit 이 4번째 숫자에서 완성된 PIN 을 돌려준다. */
    class EntryState(val length: Int = PIN_LENGTH) {
        private val buf = StringBuilder()

        /** 검증 중이면 true — 입력을 막는다 */
        var busy: Boolean = false

        val text: String get() = buf.toString()
        val count: Int get() = buf.length
        val isComplete: Boolean get() = buf.length == length

        /**
         * 숫자 하나 추가. 길이가 가득 차면 완성된 PIN 을 돌려주고 busy=true 가 된다.
         * 아직 덜 찼거나, busy 거나, 숫자가 아니면 null.
         */
        fun appendDigit(d: Char): String? {
            if (busy) return null
            if (d !in '0'..'9') return null
            if (buf.length >= length) return null
            buf.append(d)
            if (buf.length == length) {
                busy = true
                return buf.toString()
            }
            return null
        }

        /** 마지막 숫자 하나 지우기. 지울 게 없거나 busy 면 false */
        fun backspace(): Boolean {
            if (busy) return false
            if (buf.isEmpty()) return false
            buf.deleteCharAt(buf.length - 1)
            return true
        }

        /** 입력한 숫자만 모두 지움 (busy 는 그대로) */
        fun clear() {
            buf.setLength(0)
        }

        /** 틀렸을 때: 입력과 busy 를 모두 초기화해 바로 다시 입력할 수 있게 한다 */
        fun reset() {
            buf.setLength(0)
            busy = false
        }
    }

    /** 새 PIN 정하기(입력 → 한 번 더 확인) 흐름 상태 */
    class SetupFlow(val length: Int = PIN_LENGTH) {
        var first: String? = null
            private set

        val hasFirst: Boolean get() = first != null

        /** 1단계: 새 PIN 저장. 길이가 맞지 않으면 false */
        fun submitFirst(pin: String): Boolean {
            if (pin.length != length || pin.any { it !in '0'..'9' }) return false
            first = pin
            return true
        }

        /**
         * 2단계: 확인 입력. 같으면 true (호출한 쪽에서 저장).
         * 다르면 first 를 지우고 false — 처음부터 다시 입력해야 한다.
         */
        fun submitConfirm(pin: String): Boolean {
            val f = first ?: return false
            if (pin == f) return true
            first = null
            return false
        }

        fun reset() {
            first = null
        }
    }

    fun isFourDigitPin(value: String?): Boolean =
        value != null && value.length == PIN_LENGTH && value.all { it in '0'..'9' }

    /** 새로 저장하는 암호의 형식 코드 */
    fun formatOf(value: String): Int = if (isFourDigitPin(value)) FORMAT_FOUR_DIGITS else FORMAT_LONG

    /** 숫자 키패드(4자리 자동 제출)를 기본 화면으로 보여 줄지 */
    fun usesKeypadByDefault(format: Int): Boolean = format != FORMAT_LONG

    /**
     * 키패드 화면에 '긴 암호/문자 입력' 대체 링크를 눈에 띄게 보여 줘야 하는지.
     * 4자리 숫자로 확인된 경우가 아니면(모름 · 긴 형식) 항상 링크를 보여 준다.
     */
    fun showsLongFallback(format: Int): Boolean = format != FORMAT_FOUR_DIGITS
}
