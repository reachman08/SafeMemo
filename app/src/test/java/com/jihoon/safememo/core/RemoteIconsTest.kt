package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.7 GitHub 제목 아이콘 목록(releases/icons.json) 파싱·병합 단위 테스트.
 * - 정상 JSON 파싱(직접 이모지 + \uXXXX 이스케이프)
 * - 내장 + 원격 병합: 내장이 먼저, 중복 제거, 전체 최대 200개
 * - 빈 항목·제어문자·줄바꿈·8코드포인트 초과 항목 거부
 * - 망가진 JSON·빈 목록이면 null / 내장 아이콘만으로 동작
 */
class RemoteIconsTest {

    @Test
    fun parse_validJson_returnsIconsInOrder() {
        val json = """{"version":1,"icons":["🌐","📧","🔑","🇯🇵","☕"]}"""
        assertEquals(listOf("🌐", "📧", "🔑", "🇯🇵", "☕"), RemoteIcons.parse(json))
    }

    @Test
    fun parse_handlesUnicodeEscapesAndWhitespace() {
        // \uD83D\uDCDE = 📞, \uD83C\uDDEF\uD83C\uDDF5 = 🇯🇵
        val json = "{\n  \"version\": 1,\n  \"icons\": [ \"\\uD83D\\uDCDE\" , \"\\uD83C\\uDDEF\\uD83C\\uDDF5\" ]\n}"
        assertEquals(listOf("📞", "🇯🇵"), RemoteIcons.parse(json))
        // 앞뒤 공백이 있는 이모지는 정리해서 저장
        assertEquals(listOf("📧"), RemoteIcons.parse("""{"icons":["  📧  "]}"""))
    }

    @Test
    fun parse_emptyArray_isEmptyListNotNull() {
        val parsed = RemoteIcons.parse("""{"version":1,"icons":[]}""")
        assertNotNull(parsed)
        assertTrue(parsed!!.isEmpty())
    }

    @Test
    fun parse_dropsInvalidEntriesAndDuplicates() {
        val json = """{"icons":["📧","📧","", "   ", "📧\n", "🌐🌐🌐🌐🌐🌐🌐🌐🌐", "\u0000🔑", "☕"]}"""
        val parsed = RemoteIcons.parse(json)!!
        // "📧\n" → 정리하면 "📧" (이미 있음), 9개짜리는 8개로 잘려 통과(🌐×8), \u0000🔑 → 🔑
        assertEquals(listOf("📧", "🌐".repeat(8), "🔑", "☕"), parsed)
    }

    @Test
    fun parse_malformedJson_returnsNull() {
        assertNull(RemoteIcons.parse(null))
        assertNull(RemoteIcons.parse(""))
        assertNull(RemoteIcons.parse("not json"))
        assertNull(RemoteIcons.parse("""{"version":1}""")) // icons 없음
        assertNull(RemoteIcons.parse("""{"icons":"📧"}""")) // 배열이 아님
        assertNull(RemoteIcons.parse("""{"icons":["📧","🌐"]""")) // 닫히지 않음
        assertNull(RemoteIcons.parse("""{"icons":[123]}""")) // 문자열이 아닌 원소
        assertNull(RemoteIcons.parse("""{"icons":["📧",]}""")) // 끝 쉼표
        assertNull(RemoteIcons.parse("""{"icons":["📧\q"]}""")) // 잘못된 이스케이프
        assertNull(RemoteIcons.parse("{\"icons\":[\"📧" + "\\u12\"]}")) // 짧은 \u
        assertNull(RemoteIcons.parse("{" + " ".repeat(RemoteIcons.MAX_JSON_CHARS + 10) + "}"))
        // 문자열 안에 그대로 들어온 제어문자(줄바꿈)는 JSON 형식 오류
        assertNull(RemoteIcons.parse("{\"icons\":[\"📧\n\"]}"))
    }

    @Test
    fun merge_builtInFirstThenRemoteWithoutDuplicates() {
        val builtIn = listOf("🌐", "📧", "🔑")
        val merged = RemoteIcons.merge(builtIn, listOf("📧", "🇯🇵", "🌐", "☕", "🇯🇵"))
        assertEquals(listOf("🌐", "📧", "🔑", "🇯🇵", "☕"), merged)
    }

    @Test
    fun merge_nullOrEmptyRemote_keepsBuiltIn() {
        val builtIn = listOf("🌐", "📧")
        assertEquals(builtIn, RemoteIcons.merge(builtIn, null))
        assertEquals(builtIn, RemoteIcons.merge(builtIn, emptyList()))
    }

    @Test
    fun merge_sanitizesRemoteAndCapsTotalAt200() {
        val builtIn = listOf("🌐", "📧")
        val dirty = listOf("", "  ", "🇯🇵\n", "☕")
        assertEquals(listOf("🌐", "📧", "🇯🇵", "☕"), RemoteIcons.merge(builtIn, dirty))

        // 서로 다른 이모지 300개를 넣어도 전체는 200개 이하
        val many = (0 until 300).map { "a$it" } // 서로 다른 문자열
        val merged = RemoteIcons.merge(builtIn, many)
        assertEquals(RemoteIcons.MAX_TOTAL_ICONS, merged.size)
        assertEquals("🌐", merged[0])
        assertEquals("📧", merged[1])
    }

    @Test
    fun countNew_countsRemoteIconsNotInBuiltIn() {
        val builtIn = listOf("🌐", "📧", "🔑")
        assertEquals(0, RemoteIcons.countNew(builtIn, emptyList()))
        assertEquals(0, RemoteIcons.countNew(builtIn, null))
        assertEquals(0, RemoteIcons.countNew(builtIn, listOf("📧", "🌐")))
        assertEquals(2, RemoteIcons.countNew(builtIn, listOf("📧", "🇯🇵", "☕", "🇯🇵")))
    }

    @Test
    fun merge_withRealBuiltInCurated_keepsAll32AndAddsRemote() {
        val merged = RemoteIcons.merge(MemoIcons.CURATED, listOf("🇯🇵", "☕", "📧"))
        assertTrue(merged.containsAll(MemoIcons.CURATED))
        assertEquals(MemoIcons.CURATED.size + 2, merged.size)
        assertEquals(2, RemoteIcons.countNew(MemoIcons.CURATED, listOf("🇯🇵", "☕", "📧")))
    }

    @Test
    fun encode_thenParse_roundTripsSanitizedIcons() {
        val icons = RemoteIcons.parse("""{"version":1,"icons":["🌐","📧","🇯🇵","☕"]}""")!!
        val text = RemoteIcons.encode(icons)
        assertTrue(text.startsWith("{"))
        assertEquals(icons, RemoteIcons.parse(text))
    }

    @Test
    fun encode_escapesQuotesAndBackslashesSoParseStaysSafe() {
        // 원격 목록에 특수문자가 들어와도 저장 형식이 깨지지 않는다
        val weird = listOf("\"", "\\", "a\"b")
        val text = RemoteIcons.encode(weird)
        assertEquals(weird, RemoteIcons.parse(text))
    }

    @Test
    fun repoIconsJsonFile_isValidAndOnlyAddsIcons() {
        // 저장소의 releases/icons.json 이 실제로 존재하면(작업 폴더 기준) 같은 규칙으로 읽힌다
        val f = java.io.File("../releases/icons.json")
        if (!f.isFile) return
        val parsed = RemoteIcons.parse(f.readText(Charsets.UTF_8))
        assertNotNull(parsed)
        assertTrue(parsed!!.size >= MemoIcons.CURATED.size)
        assertTrue(parsed.containsAll(MemoIcons.CURATED))
        assertEquals(parsed.size, parsed.toSet().size)
        assertTrue(parsed.all { MemoIcons.isValid(it) })
        assertFalse(RemoteIcons.merge(MemoIcons.CURATED, parsed).size > RemoteIcons.MAX_TOTAL_ICONS)
    }
}
