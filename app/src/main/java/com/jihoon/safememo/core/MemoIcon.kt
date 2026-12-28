package com.jihoon.safememo.core

/**
 * v1.4.7: 메모 제목 옆 아이콘 — 순수 Kotlin (JVM 단위 테스트 가능).
 *
 * 사용자 요청: "그리고 여러가지 아이콘을 제목옆에 넣을 수 있게 e-mail, internet, 등등"
 *
 * - 아이콘은 [MemoRecord.icon] 에 짧은 글자(이모지)로 저장된다. 비어 있으면 아이콘 없음.
 * - [CURATED] 는 편집기 아이콘 선택 창에 보여 주는 32개 기본 아이콘 (메일·인터넷·비밀번호·은행·쇼핑·업무·여행·건강·집 등).
 * - [sanitize] 는 저장·표시 전에 항상 거치는 안전 정리:
 *     · 줄바꿈·탭을 포함한 제어문자(ISO control), 공백, 줄/문단 구분자(U+2028·U+2029),
 *       양방향 제어문자, 제로폭 문자, BOM, 짝 없는 서로게이트를 없앤다.
 *     · 코드 포인트 기준 최대 [MAX_CODE_POINTS] 개까지만 남긴다 (이모지가 반으로 잘리지 않음).
 *   정리 결과가 비면 아이콘 없음("")으로 본다.
 * - [isValid] 는 이미 정리된 안전한 아이콘인지(비어 있지 않고, [sanitize] 결과가 그대로인지) 알려 준다.
 */
object MemoIcons {
    /** 아이콘 하나에 허용하는 최대 코드 포인트 수 (☁️·❤️·✈️·⚙️ 같은 변형 선택자 포함 이모지도 2개) */
    const val MAX_CODE_POINTS = 8

    /** 편집기 아이콘 선택 창의 기본 아이콘 목록 — 모두 [isValid] 를 통과하고 서로 겹치지 않는다 */
    val CURATED: List<String> = listOf(
        "🌐", "📧", "🔑", "🔐", "🆔", "📱", "💻", "☁️",
        "💳", "🏦", "💰", "🛒", "🧾", "📦", "📝", "📂",
        "⭐", "📌", "❤️", "🏠", "🏢", "✈️", "🚗", "🏥",
        "💊", "🎓", "🎵", "📷", "🎮", "💡", "⚙️", "✅"
    )

    /** 아이콘으로 쓸 수 없는 코드 포인트인가 (제어문자·공백·줄 구분자·양방향/제로폭·서로게이트) */
    private fun isUnsafe(cp: Int): Boolean {
        if (Character.isISOControl(cp)) return true
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) return true
        if (Character.isSurrogate(cp.toChar()) && cp <= 0xFFFF) return true
        if (cp == 0xFEFF) return true
        if (cp == 0x2028 || cp == 0x2029) return true
        if (cp in 0x200B..0x200F) return true // ZWSP · ZWNJ · ZWJ · LRM · RLM
        if (cp in 0x202A..0x202E) return true // 양방향 제어
        if (cp in 0x2060..0x206F) return true // 단어 결합자 · 양방향 제어
        return false
    }

    /** 안전하게 정리된 아이콘 문자열 (없으면 "") */
    fun sanitize(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val sb = StringBuilder()
        var count = 0
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (isUnsafe(cp)) continue
            if (count >= MAX_CODE_POINTS) break
            sb.appendCodePoint(cp)
            count++
        }
        return sb.toString()
    }

    /** 이미 안전하게 정리된, 비어 있지 않은 아이콘인가 */
    fun isValid(raw: String): Boolean = raw.isNotEmpty() && sanitize(raw) == raw

    /** 목록 카드·편집기에서 실제로 보여 줄 아이콘 (정리 후 비면 "") */
    fun display(icon: String?): String = sanitize(icon)
}
