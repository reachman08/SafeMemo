package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.5.0 온디바이스 번역 정책 단위 테스트.
 * - KO/JA/EN 언어 감지 (섞인 글 포함)
 * - 숫자만·비밀번호·URL/이메일만 있는 글은 번역하지 않음
 * - 잠긴·비밀 메모는 자동 번역에서 완전히 제외
 * - 같은 언어는 건너뛰고, 메모 수정·언어 변경 시 캐시 키가 바뀜
 */
class TranslationPolicyTest {

    private fun memo(
        id: String = "m1",
        title: String = "회의 일정",
        body: String = "내일 오전 10시에 회의가 있습니다",
        isSecret: Boolean = false,
        lockHash: String? = null,
        updatedAt: Long = 1_700_000_000_000L
    ) = MemoRecord(
        id = id,
        title = title,
        body = body,
        tags = emptyList(),
        pinned = false,
        isSecret = isSecret,
        createdAt = 1_700_000_000_000L,
        updatedAt = updatedAt,
        photos = emptyList(),
        lockSalt = if (lockHash != null) "c2FsdA" else null,
        lockHash = lockHash,
        lockIterations = if (lockHash != null) 120_000 else 0
    )

    // ---------------------------------------------------------------- detectLanguage

    @Test
    fun detectLanguage_korean() {
        assertEquals("ko", TranslationPolicy.detectLanguage("안녕하세요"))
        assertEquals("ko", TranslationPolicy.detectLanguage("카드 비밀번호는 은행 앱에서 확인"))
        assertEquals("ko", TranslationPolicy.detectLanguage("회의는 내일 오전 10시에 시작합니다"))
    }

    @Test
    fun detectLanguage_japanese() {
        assertEquals("ja", TranslationPolicy.detectLanguage("こんにちは"))
        assertEquals("ja", TranslationPolicy.detectLanguage("明日の会議は10時からです"))
        assertEquals("ja", TranslationPolicy.detectLanguage("カタカナのテキスト"))
        // 가나 없이 한자만 있어도 지원 언어 중에서는 일본어로 본다
        assertEquals("ja", TranslationPolicy.detectLanguage("東京駅"))
    }

    @Test
    fun detectLanguage_english() {
        assertEquals("en", TranslationPolicy.detectLanguage("Hello world"))
        assertEquals("en", TranslationPolicy.detectLanguage("Meeting at 10am tomorrow"))
        assertEquals("en", TranslationPolicy.detectLanguage("Seoul"))
    }

    @Test
    fun detectLanguage_mixedText_picksDominantScript() {
        assertEquals("ko", TranslationPolicy.detectLanguage("회의는 내일 오전 10시에 시작합니다 (Meeting tomorrow)"))
        assertEquals("ja", TranslationPolicy.detectLanguage("明日の会議は10時からです Please join us"))
        assertEquals("en", TranslationPolicy.detectLanguage("Please check the schedule 안녕하세요"))
    }

    @Test
    fun detectLanguage_noLetters_returnsNull() {
        assertNull(TranslationPolicy.detectLanguage(null))
        assertNull(TranslationPolicy.detectLanguage(""))
        assertNull(TranslationPolicy.detectLanguage("   "))
        assertNull(TranslationPolicy.detectLanguage("1234-5678-9012"))
        assertNull(TranslationPolicy.detectLanguage("😀👍"))
        assertNull(TranslationPolicy.detectLanguage("3.14"))
    }

    // ---------------------------------------------------------------- isTranslatableText

    @Test
    fun translatableText_normalTextIsTrue() {
        assertTrue(TranslationPolicy.isTranslatableText("오늘의 회의"))
        assertTrue(TranslationPolicy.isTranslatableText("Buy milk"))
        assertTrue(TranslationPolicy.isTranslatableText("東京駅までの行き方"))
        assertTrue(TranslationPolicy.isTranslatableText("Hello!"))
    }

    @Test
    fun translatableText_digitsAndSymbolsOnly_areFalse() {
        assertFalse(TranslationPolicy.isTranslatableText(""))
        assertFalse(TranslationPolicy.isTranslatableText("   "))
        assertFalse(TranslationPolicy.isTranslatableText("1234"))
        assertFalse(TranslationPolicy.isTranslatableText("010-1234-5678"))
        assertFalse(TranslationPolicy.isTranslatableText("12:30 - 14:00"))
        assertFalse(TranslationPolicy.isTranslatableText("3.14159"))
        assertFalse(TranslationPolicy.isTranslatableText("!!! ???"))
        assertFalse(TranslationPolicy.isTranslatableText("😀😀"))
    }

    @Test
    fun translatableText_urlsAndEmailsOnly_areFalse() {
        assertFalse(TranslationPolicy.isTranslatableText("https://example.com/path?q=1"))
        assertFalse(TranslationPolicy.isTranslatableText("http://naver.com"))
        assertFalse(TranslationPolicy.isTranslatableText("www.example.co.jp"))
        assertFalse(TranslationPolicy.isTranslatableText("naver.com"))
        assertFalse(TranslationPolicy.isTranslatableText("someone@example.com"))
        // URL 속에 글자가 섞여 있어도 URL·이메일만 있으면 번역하지 않는다
        assertFalse(TranslationPolicy.isTranslatableText("https://github.com/reachman08/SafeMemo"))
    }

    @Test
    fun translatableText_textWithUrl_isTrue() {
        // 문장 속에 URL 이 들어 있으면 나머지 글은 번역한다
        assertTrue(TranslationPolicy.isTranslatableText("Check https://example.com now"))
        assertTrue(TranslationPolicy.isTranslatableText("신청 링크 https://example.com 입니다"))
    }

    @Test
    fun translatableText_passwordsAndIds_areFalse() {
        assertFalse(TranslationPolicy.isTranslatableText("P@ssw0rd!"))
        assertFalse(TranslationPolicy.isTranslatableText("abc12345"))
        assertFalse(TranslationPolicy.isTranslatableText("MyPass_2026"))
        assertFalse(TranslationPolicy.isTranslatableText("Seoul2026"))
        assertTrue(TranslationPolicy.isSecretLike("P@ssw0rd!"))
        assertTrue(TranslationPolicy.isSecretLike("abc12345"))
        // 두 단어 이상이거나 글자만 있으면 비밀번호로 보지 않는다
        assertFalse(TranslationPolicy.isSecretLike("Hello world"))
        assertFalse(TranslationPolicy.isSecretLike("Hello!"))
        assertFalse(TranslationPolicy.isSecretLike("카드비밀번호1234"))
    }

    @Test
    fun shouldTranslateField_sameLanguageIsSkipped() {
        assertFalse(TranslationPolicy.shouldTranslateField("회의 일정", "ko"))
        assertFalse(TranslationPolicy.shouldTranslateField("Meeting schedule", "en"))
        assertFalse(TranslationPolicy.shouldTranslateField("会議の予定", "ja"))
        assertTrue(TranslationPolicy.shouldTranslateField("회의 일정", "ja"))
        assertTrue(TranslationPolicy.shouldTranslateField("회의 일정", "en"))
        assertTrue(TranslationPolicy.shouldTranslateField("Meeting schedule", "ko"))
        assertTrue(TranslationPolicy.shouldTranslateField("会議の予定", "en"))
        // 번역할 수 없는 글은 대상 언어와 달라도 false
        assertFalse(TranslationPolicy.shouldTranslateField("1234-5678", "en"))
        assertFalse(TranslationPolicy.shouldTranslateField("https://example.com", "en"))
        assertFalse(TranslationPolicy.shouldTranslateField("P@ssw0rd!", "ko"))
    }

    // ---------------------------------------------------------------- targetLangForApp

    @Test
    fun targetLangForApp_mapsExplicitLanguages() {
        assertEquals("ko", TranslationPolicy.targetLangForApp("ko", "en-US"))
        assertEquals("ja", TranslationPolicy.targetLangForApp("ja", "ko-KR"))
        assertEquals("en", TranslationPolicy.targetLangForApp("en", "ja-JP"))
    }

    @Test
    fun targetLangForApp_systemFollowsSupportedLocaleElseEnglish() {
        assertEquals("ja", TranslationPolicy.targetLangForApp("system", "ja-JP"))
        assertEquals("ko", TranslationPolicy.targetLangForApp("system", "ko_KR"))
        assertEquals("en", TranslationPolicy.targetLangForApp("system", "en-GB"))
        // 지원하지 않는 시스템 언어(프랑스어 등)는 영어로 떨어뜨린다
        assertEquals("en", TranslationPolicy.targetLangForApp("system", "fr-FR"))
        assertEquals("en", TranslationPolicy.targetLangForApp("system", null))
        assertEquals("en", TranslationPolicy.targetLangForApp(null, "de-DE"))
    }

    // ---------------------------------------------------------------- shouldAutoTranslate

    @Test
    fun shouldAutoTranslate_unlockedDifferentLanguage_isTrue() {
        val m = memo() // 한국어 메모
        assertTrue(TranslationPolicy.shouldAutoTranslate(m, enabled = true, sourceLang = "ko", targetLang = "ja"))
        assertTrue(TranslationPolicy.shouldAutoTranslate(m, enabled = true, sourceLang = "ko", targetLang = "en"))
        // sourceLang 을 자동 감지하는 편의 함수도 같다
        assertTrue(TranslationPolicy.shouldAutoTranslate(m, enabled = true, targetLang = "en"))
    }

    @Test
    fun shouldAutoTranslate_disabled_isFalse() {
        val m = memo()
        assertFalse(TranslationPolicy.shouldAutoTranslate(m, enabled = false, sourceLang = "ko", targetLang = "ja"))
        assertFalse(TranslationPolicy.shouldAutoTranslate(m, enabled = false, targetLang = "ja"))
    }

    @Test
    fun shouldAutoTranslate_secretMemo_isAlwaysExcluded() {
        val secret = memo(isSecret = true)
        assertFalse(TranslationPolicy.shouldAutoTranslate(secret, enabled = true, sourceLang = "ko", targetLang = "ja"))
        assertFalse(TranslationPolicy.shouldAutoTranslate(secret, enabled = true, targetLang = "en"))
        // sourceLang 을 강제로 넘겨도 잠긴 메모는 절대 번역하지 않는다
        assertFalse(TranslationPolicy.shouldAutoTranslate(secret, enabled = true, sourceLang = "en", targetLang = "ja"))
    }

    @Test
    fun shouldAutoTranslate_individuallyLockedMemo_isAlwaysExcluded() {
        val locked = memo(lockHash = "aGFzaA")
        assertFalse(TranslationPolicy.shouldAutoTranslate(locked, enabled = true, sourceLang = "ko", targetLang = "ja"))
        assertFalse(TranslationPolicy.shouldAutoTranslate(locked, enabled = true, targetLang = "en"))
    }

    @Test
    fun shouldAutoTranslate_sameLanguage_isFalse() {
        val ko = memo()
        val en = memo(id = "m2", title = "Meeting", body = "Tomorrow at 10am")
        assertFalse(TranslationPolicy.shouldAutoTranslate(ko, enabled = true, sourceLang = "ko", targetLang = "ko"))
        assertFalse(TranslationPolicy.shouldAutoTranslate(en, enabled = true, targetLang = "en"))
        // 대상 언어가 다르면 true
        assertTrue(TranslationPolicy.shouldAutoTranslate(en, enabled = true, targetLang = "ko"))
    }

    @Test
    fun shouldAutoTranslate_nonTranslatableContent_isFalse() {
        val digits = memo(id = "d", title = "1234-5678", body = "010-1234-5678")
        assertFalse(TranslationPolicy.shouldAutoTranslate(digits, enabled = true, targetLang = "en"))
        val url = memo(id = "u", title = "https://example.com", body = "www.example.com")
        assertFalse(TranslationPolicy.shouldAutoTranslate(url, enabled = true, targetLang = "ja"))
        val password = memo(id = "p", title = "P@ssw0rd!", body = "")
        assertFalse(TranslationPolicy.shouldAutoTranslate(password, enabled = true, targetLang = "ja"))
    }

    @Test
    fun shouldAutoTranslate_titleAndBodyInDifferentLanguages_translatesWhatDiffers() {
        // 제목은 한국어, 본문은 영어 — 일본어로 바꾸면 둘 다 번역 대상이다
        val mixed = memo(title = "회의 일정", body = "Meeting tomorrow at 10am")
        assertTrue(TranslationPolicy.shouldAutoTranslate(mixed, enabled = true, targetLang = "ja"))
        // 영어로 바꾸면 제목만 번역 대상 (본문은 이미 영어)
        assertTrue(TranslationPolicy.shouldTranslateField(mixed.title, "en"))
        assertFalse(TranslationPolicy.shouldTranslateField(mixed.body, "en"))
        // 한국어로 바꾸면 본문만 번역 대상
        assertFalse(TranslationPolicy.shouldTranslateField(mixed.title, "ko"))
        assertTrue(TranslationPolicy.shouldTranslateField(mixed.body, "ko"))
    }

    // ---------------------------------------------------------------- v1.5.1: 영어(EN) → 일본어(JA) 건너뜀 (사용자 #15608)

    @Test
    fun shouldAutoTranslate_englishToJapanese_isFalse_otherPairsStayTrue() {
        val en = memo(id = "m-en", title = "Meeting schedule", body = "Tomorrow at 10am")
        // EN → JA: false — 영어 제목·본문은 일본어로 바꾸지 않고 그대로 둔다
        assertTrue(TranslationPolicy.isSkippedPair("en", "ja"))
        assertFalse(TranslationPolicy.shouldAutoTranslate(en, enabled = true, sourceLang = "en", targetLang = "ja"))
        assertFalse(TranslationPolicy.shouldAutoTranslate(en, enabled = true, targetLang = "ja"))
        assertFalse(TranslationPolicy.shouldTranslateField(en.title, "ja"))
        assertFalse(TranslationPolicy.shouldTranslateField(en.body, "ja"))

        // KO → JA: true
        val ko = memo(id = "m-ko", title = "회의 일정", body = "내일 오전 10시에 회의가 있습니다")
        assertTrue(TranslationPolicy.shouldAutoTranslate(ko, enabled = true, sourceLang = "ko", targetLang = "ja"))
        assertTrue(TranslationPolicy.shouldAutoTranslate(ko, enabled = true, targetLang = "ja"))

        // JA → KO: true
        val ja = memo(id = "m-ja", title = "会議の予定", body = "明日の会議は10時からです")
        assertTrue(TranslationPolicy.shouldAutoTranslate(ja, enabled = true, sourceLang = "ja", targetLang = "ko"))
        assertTrue(TranslationPolicy.shouldAutoTranslate(ja, enabled = true, targetLang = "ko"))

        // KO → EN: true
        assertTrue(TranslationPolicy.shouldAutoTranslate(ko, enabled = true, sourceLang = "ko", targetLang = "en"))
        assertTrue(TranslationPolicy.shouldAutoTranslate(ko, enabled = true, targetLang = "en"))

        // JA → EN: true
        assertTrue(TranslationPolicy.shouldAutoTranslate(ja, enabled = true, sourceLang = "ja", targetLang = "en"))
        assertTrue(TranslationPolicy.shouldAutoTranslate(ja, enabled = true, targetLang = "en"))

        // EN → KO: true (기존 동작 그대로)
        assertTrue(TranslationPolicy.shouldAutoTranslate(en, enabled = true, sourceLang = "en", targetLang = "ko"))
        assertTrue(TranslationPolicy.shouldAutoTranslate(en, enabled = true, targetLang = "ko"))
        assertTrue(TranslationPolicy.shouldTranslateField(en.title, "ko"))
        assertTrue(TranslationPolicy.shouldTranslateField(en.body, "ko"))
    }

    @Test
    fun shouldAutoTranslate_mixedKoreanTitleEnglishBody_toJapanese_onlyKoreanFieldIsTranslated() {
        val mixed = memo(id = "m-mix", title = "회의 일정", body = "Meeting tomorrow at 10am")
        assertTrue(TranslationPolicy.shouldAutoTranslate(mixed, enabled = true, targetLang = "ja"))
        assertTrue(TranslationPolicy.shouldTranslateField(mixed.title, "ja"))
        assertFalse(TranslationPolicy.shouldTranslateField(mixed.body, "ja"))
    }

    // ---------------------------------------------------------------- cacheKey

    @Test
    fun cacheKey_sameInputsGiveSameKey() {
        val a = TranslationPolicy.cacheKey("m1", 1234L, "ja")
        val b = TranslationPolicy.cacheKey("m1", 1234L, "ja")
        assertEquals(a, b)
        // 대소문자·지역 태그가 달라도 같은 대상 언어면 같은 키
        assertEquals(a, TranslationPolicy.cacheKey("m1", 1234L, "JA"))
        assertEquals(a, TranslationPolicy.cacheKey("m1", 1234L, "ja-JP"))
    }

    @Test
    fun cacheKey_changesWhenMemoEditedOrLanguageChanges() {
        val base = TranslationPolicy.cacheKey("m1", 1234L, "ja")
        // 메모를 수정하면 updatedAt 이 바뀌어 캐시가 무효화된다
        assertNotEquals(base, TranslationPolicy.cacheKey("m1", 1235L, "ja"))
        // 언어를 바꾸면 대상 언어가 바뀌어 캐시가 무효화된다
        assertNotEquals(base, TranslationPolicy.cacheKey("m1", 1234L, "en"))
        assertNotEquals(base, TranslationPolicy.cacheKey("m1", 1234L, "ko"))
        // 다른 메모는 다른 키
        assertNotEquals(base, TranslationPolicy.cacheKey("m2", 1234L, "ja"))
    }

    // ---------------------------------------------------------------- chunkText

    @Test
    fun chunkText_shortTextStaysWhole() {
        val text = "짧은 메모입니다."
        assertEquals(listOf(text), TranslationPolicy.chunkText(text, 1800))
        assertEquals(listOf(text), TranslationPolicy.chunkText(text, 0))
    }

    @Test
    fun chunkText_longTextSplitsWithinLimitAndPreservesContent() {
        val text = buildString {
            repeat(40) { i ->
                append("문장 번호 $i 입니다. ")
                if (i % 5 == 4) append("\n")
            }
        }
        val chunks = TranslationPolicy.chunkText(text, 120)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 120 })
        // 나눈 조각을 이어 붙이면 원문의 글자(공백 제외)가 그대로 남는다
        assertEquals(text.filter { !it.isWhitespace() }, chunks.joinToString("").filter { !it.isWhitespace() })
    }

    @Test
    fun chunkText_longLineWithoutBreaks_stillSplitsAndKeepsSurrogatesIntact() {
        val emoji = "😀"
        val text = "a".repeat(50) + emoji.repeat(100)
        val chunks = TranslationPolicy.chunkText(text, 41)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 41 })
        assertEquals(text, chunks.joinToString(""))
        // 서로게이트 쌍이 조각 경계에서 반으로 잘리지 않는다
        for (c in chunks) {
            assertFalse(Character.isHighSurrogate(c.last()))
            assertTrue(c.codePoints().noneMatch { it == 0xFFFD })
        }
    }

    @Test
    fun chunkText_mixedNewlines_splitsAtLineBoundaries() {
        val line = "가".repeat(30)
        val text = (1..10).joinToString("\n") { line }
        val chunks = TranslationPolicy.chunkText(text, 100)
        assertTrue(chunks.size in 4..6)
        assertTrue(chunks.all { it.length <= 100 })
        assertEquals(10, chunks.joinToString("").count { it == '가' } / 30)
    }
}
