package com.jihoon.safememo.core

import java.util.Locale

/**
 * v1.5.0 온디바이스 번역 정책 (순수 Kotlin · Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * 규칙:
 * - 지원 언어는 한국어(ko) · 일본어(ja) · 영어(en) 세 가지뿐이다.
 * - [detectLanguage] 는 글자 종류(한글·가나·한자·라틴) 개수로 언어를 가볍게 추정한다.
 * - [isTranslatableText] 는 빈 문자열·숫자만·URL/이메일만·비밀번호/ID처럼 보이는 토큰을 번역 대상에서 뺀다.
 * - [shouldAutoTranslate] 는 **잠긴 메모(비밀 메모·개별 비밀번호)** 를 절대 번역하지 않도록 여기서 막는다.
 * - v1.5.1: 원문이 영어(EN)이고 대상이 일본어(JA)이면 번역하지 않는다 — 영어 제목·내용은 그대로 둔다.
 *   (KO↔JA · KO→EN · JA→EN · EN→KO 는 그대로 번역한다)
 * - [cacheKey] 는 메모 ID + 저장 시각(updatedAt) + 대상 언어로 만들어 메모를 수정하거나
 *   언어를 바꾸면 옛 번역 캐시가 자동으로 무효가 된다.
 */
object TranslationPolicy {
    const val LANG_KO = "ko"
    const val LANG_JA = "ja"
    const val LANG_EN = "en"

    val SUPPORTED_LANGUAGES: List<String> = listOf(LANG_KO, LANG_JA, LANG_EN)

    /** 번역 요청 한 덩어리의 최대 글자 수 — 긴 본문은 안전하게 나눠 번역한다 */
    const val MAX_CHUNK_CHARS = 1800

    private val URL_REGEX = Regex("""(?i)\b(?:https?://|www\.)\S+""")
    private val EMAIL_REGEX = Regex("""(?i)\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b""")
    private val BARE_DOMAIN_REGEX = Regex("""(?i)^(?:[a-z0-9-]+\.)+[a-z]{2,}(?:/\S*)?$""")
    private val DIGITS_ONLY_REGEX = Regex("""^[\d\s\-+().,/:#*]+$""")
    private const val SECRET_SYMBOLS = "!@#$%^&*_-+=?~`|\\/<>{}[]"

    /** "ko" / "ja" / "en" 만 남기고 나머지는 null */
    fun normalizeLang(tag: String?): String? {
        val t = tag?.trim()?.lowercase(Locale.ROOT) ?: return null
        val base = t.substringBefore('-').substringBefore('_')
        return if (base in SUPPORTED_LANGUAGES) base else null
    }

    /**
     * 앱 설정 언어("system" | "ka" ... 실제로는 "ko"|"ja"|"en"|"system")를 번역 대상 언어로 바꾼다.
     * "system" 이면 기기의 시스템 로케일 언어를 쓰고, ko/ja/en 이 아니면 영어(en)로 떨어뜨린다.
     */
    fun targetLangForApp(appLangTag: String?, systemLocaleTag: String? = null): String {
        normalizeLang(appLangTag)?.let { return it }
        normalizeLang(systemLocaleTag)?.let { return it }
        return LANG_EN
    }

    /**
     * 글자 종류 비율로 언어를 추정한다. 해당 언어 글자가 하나도 없으면 null.
     * - 한글: 2점 / 가나: 3점 / 한자: 1점 / 라틴 글자: 1점
     * - 동점이면 한글 → 일본어 → 영어 순서로 고른다.
     */
    fun detectLanguage(text: String?): String? {
        if (text.isNullOrBlank()) return null
        var hangul = 0
        var kana = 0
        var han = 0
        var latin = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                isHangul(cp) -> hangul++
                isKana(cp) -> kana++
                isHan(cp) -> han++
                isLatinLetter(cp) -> latin++
            }
        }
        val koScore = hangul * 2
        val jaScore = kana * 3 + han
        val enScore = latin
        val max = maxOf(koScore, jaScore, enScore)
        if (max <= 0) return null
        return when (max) {
            koScore -> LANG_KO
            jaScore -> LANG_JA
            else -> LANG_EN
        }
    }

    /**
     * 비밀번호·ID·토큰처럼 보이는 한 덩어리인가?
     * 공백이 없고, (4자 이상) ASCII 글자와 숫자(또는 기호)가 섞여 있으면 번역하지 않는다.
     * 끝의 문장 부호(. ! ? , : ;)는 먼저 떼어 "Hello!" 같은 보통 제목이 걸리지 않게 한다.
     */
    fun isSecretLike(text: String?): Boolean {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || t.length < 4) return false
        if (t.any { it.isWhitespace() }) return false
        val core = t.trimEnd('.', '!', '?', ',', ':', ';')
        if (core.length < 4) return false
        var hasAsciiLetter = false
        var hasDigit = false
        var hasSymbol = false
        for (c in core) {
            if (c in 'A'..'Z' || c in 'a'..'z') hasAsciiLetter = true
            else if (c in '0'..'9') hasDigit = true
            else if (SECRET_SYMBOLS.indexOf(c) >= 0) hasSymbol = true
        }
        return hasAsciiLetter && (hasDigit || hasSymbol)
    }

    /**
     * 이 글자가 번역할 가치가 있는 내용인가?
     * 빈 문자열, 숫자/기호만, URL·이메일만, 비밀번호·ID 같은 토큰은 false.
     * 글자가 2개 미만이면(예: "A", "1") false.
     */
    fun isTranslatableText(text: String?): Boolean {
        val original = text?.trim().orEmpty()
        if (original.isEmpty()) return false
        if (DIGITS_ONLY_REGEX.matches(original)) return false
        if (BARE_DOMAIN_REGEX.matches(original)) return false
        if (isSecretLike(original)) return false
        // URL·이메일을 지운 뒤에도 글자가 남아 있어야 한다 (URL/이메일만 있는 메모는 번역하지 않음)
        val stripped = EMAIL_REGEX.replace(URL_REGEX.replace(original, " "), " ")
        var letters = 0
        var i = 0
        while (i < stripped.length) {
            val cp = stripped.codePointAt(i)
            i += Character.charCount(cp)
            if (isHangul(cp) || isKana(cp) || isHan(cp) || isLatinLetter(cp)) letters++
        }
        return letters >= 2
    }

    /**
     * v1.5.1: 번역하지 않고 그대로 두는 언어 쌍인가?
     * 사용자 요청: "만약 제목과 내용이 영어일 경우 일본어로 변하는 하지 않아도 되니까"
     * — 영어(EN) → 일본어(JA) 만 건너뛴다. 다른 쌍(KO↔JA, KO↔EN, JA→EN, EN→KO)은 그대로 번역한다.
     */
    fun isSkippedPair(sourceLang: String?, targetLang: String?): Boolean {
        val src = normalizeLang(sourceLang) ?: return false
        val target = normalizeLang(targetLang) ?: return false
        return src == LANG_EN && target == LANG_JA
    }

    /** 한 필드(제목 또는 본문)를 번역할지: 번역 가능한 글이고, 감지 언어가 대상 언어와 다를 때만.
     *  v1.5.1: 영어(EN) 필드는 일본어(JA)로 번역하지 않는다. */
    fun shouldTranslateField(text: String?, targetLang: String): Boolean {
        val target = normalizeLang(targetLang) ?: return false
        if (!isTranslatableText(text)) return false
        val src = detectLanguage(text) ?: return false
        if (isSkippedPair(src, target)) return false
        return src != target
    }

    /** 제목 + 본문을 합쳐 감지 */
    fun detectTextLanguage(title: String, body: String): String? {
        val combined = when {
            title.isBlank() -> body
            body.isBlank() -> title
            else -> "$title\n$body"
        }
        return detectLanguage(combined)
    }

    fun detectMemoLanguage(memo: MemoRecord): String? = detectTextLanguage(memo.title, memo.body)

    /**
     * 이 메모를 자동으로 번역해야 하는가?
     * - 기능이 꺼져 있으면 false
     * - **잠긴·비밀 메모(isLocked)는 언제나 false**
     * - 원본 언어와 대상 언어가 같으면 false
     * - v1.5.1: 제목·본문을 필드별로 판단 — 영어(EN) 필드는 일본어(JA)로 번역하지 않으므로
     *   영어 메모(제목·본문 모두 영어)는 일본어 대상일 때 false (그대로 둠).
     * - 제목·본문 모두 숫자/URL/비밀번호 같은 번역 불가 글이면 false
     */
    fun shouldAutoTranslate(memo: MemoRecord, enabled: Boolean, sourceLang: String?, targetLang: String): Boolean {
        if (!enabled) return false
        if (memo.isLocked) return false
        val target = normalizeLang(targetLang) ?: return false
        val source = normalizeLang(sourceLang) ?: return false
        if (source == target) return false
        // EN → JA 는 shouldTranslateField 가 필드마다 false 로 막는다 (영어 제목·내용은 그대로)
        return shouldTranslateField(memo.title, target) || shouldTranslateField(memo.body, target)
    }

    /** 편의용: sourceLang 을 메모 글에서 직접 감지해서 판단 */
    fun shouldAutoTranslate(memo: MemoRecord, enabled: Boolean, targetLang: String): Boolean =
        shouldAutoTranslate(memo, enabled, detectMemoLanguage(memo), targetLang)

    /**
     * 번역 캐시 키. 메모 ID + 저장 시각 + 대상 언어.
     * 메모를 고치거나(updatedAt 변경) 언어를 바꾸면(대상 언어 변경) 새 키가 되어 옛 번역은 쓰이지 않는다.
     */
    fun cacheKey(memoId: String, updatedAt: Long, targetLang: String): String {
        val t = normalizeLang(targetLang) ?: targetLang.trim().lowercase(Locale.ROOT)
        return "tr1|$memoId|$updatedAt|$t"
    }

    /**
     * 긴 글을 최대 [maxChars] 글자 이하의 덩어리로 나눈다.
     * 줄바꿈 경계를 우선하고, 한 줄이 너무 길면 문장 부호 → 공백 → 안전한 하드 컷(서로게이트 쌍 보존) 순서로 자른다.
     */
    fun chunkText(text: String, maxChars: Int = MAX_CHUNK_CHARS): List<String> {
        if (maxChars <= 0 || text.length <= maxChars) return listOf(text)
        val chunks = ArrayList<String>()
        val sb = StringBuilder()
        fun flush() {
            if (sb.isNotEmpty()) {
                chunks.add(sb.toString())
                sb.setLength(0)
            }
        }
        val lines = text.split("\n")
        for ((index, line) in lines.withIndex()) {
            val piece = if (index < lines.size - 1) "$line\n" else line
            if (sb.length + piece.length <= maxChars) {
                sb.append(piece)
                continue
            }
            flush()
            if (piece.length <= maxChars) {
                sb.append(piece)
                continue
            }
            var rest = piece
            while (rest.length > maxChars) {
                val cut = safeCutIndex(rest, maxChars)
                chunks.add(rest.substring(0, cut))
                rest = rest.substring(cut)
            }
            sb.append(rest)
        }
        flush()
        return if (chunks.isEmpty()) listOf(text) else chunks
    }

    private fun safeCutIndex(s: String, maxChars: Int): Int {
        val min = maxChars / 2
        for (i in maxChars downTo min) {
            val c = s[i - 1]
            if (c == '.' || c == '。' || c == '!' || c == '?' || c == '！' || c == '？' || c == ';' || c == '；') return i
        }
        for (i in maxChars downTo min) {
            if (s[i - 1].isWhitespace()) return i
        }
        var idx = maxChars
        if (idx > 0 && Character.isHighSurrogate(s[idx - 1])) idx--
        return if (idx <= 0) maxChars else idx
    }

    // ---------------------------------------------------------------- 글자 분류

    private fun isHangul(cp: Int): Boolean =
        cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3130..0x318F ||
            cp in 0xA960..0xA97F || cp in 0xD7B0..0xD7FF

    private fun isKana(cp: Int): Boolean =
        cp in 0x3040..0x309F || cp in 0x30A0..0x30FF || cp in 0x31F0..0x31FF || cp in 0xFF66..0xFF9F

    private fun isHan(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x2A6DF || cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F ||
            cp in 0x2B820..0x2CEAF || cp in 0x2F800..0x2FA1F

    private fun isLatinLetter(cp: Int): Boolean =
        try {
            Character.isLetter(cp) && Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN
        } catch (_: Throwable) {
            cp in 'A'.code..'Z'.code || cp in 'a'.code..'z'.code
        }
}
