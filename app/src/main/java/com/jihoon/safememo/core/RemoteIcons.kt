package com.jihoon.safememo.core

/**
 * v1.4.7: GitHub 에서 내려받는 제목 옆 아이콘 목록 (`releases/icons.json`) — 순수 Kotlin (JVM 단위 테스트 가능).
 *
 * 사용자 요청: "Github에서 업데이트 할 때 추가할 수 있게 해주면"
 *
 * - 내장 기본 아이콘([MemoIcons.CURATED])은 오프라인일 때도 항상 그대로 보인다.
 * - 원격 목록은 사용자가 직접 누를 때만(설정의 `GitHub 업데이트 확인`, 아이콘 선택 창의 `↻`) 내려받는다.
 * - 원격 JSON 형식: `{ "version": 1, "icons": ["🌐", "📧", ...] }`
 * - 안전 규칙: 각 항목은 [MemoIcons.sanitize] 로 정리해 빈 것·줄바꿈·제어문자·8코드포인트 초과는 버리고,
 *   겹치는 것은 한 번만, 전체(내장 포함) 최대 [MAX_TOTAL_ICONS]개까지만 쓴다.
 *   형식이 깨진 JSON 이나 아이콘이 없는 목록이면 null / 빈 목록 → 내장 아이콘만으로 동작한다.
 */
object RemoteIcons {
    /** 내장 + 원격을 합친 전체 아이콘 최대 개수 (망가진 원격 JSON 이 화면·메모리를 망가뜨리지 못하게) */
    const val MAX_TOTAL_ICONS = 200
    /** icons.json 최대 길이 (문자) — 이보다 크면 거부 */
    const val MAX_JSON_CHARS = 64 * 1024

    /**
     * icons.json 문자열 → 안전하게 정리된 원격 아이콘 목록.
     * JSON 이 깨졌거나 `icons` 배열이 없으면 null (내장 아이콘만 사용).
     * `icons` 배열이 비어 있으면 빈 목록.
     */
    fun parse(json: String?): List<String>? {
        if (json == null) return null
        if (json.length > MAX_JSON_CHARS) return null
        val trimmed = json.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val raw = readStringArray(trimmed, "icons") ?: return null
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (item in raw) {
            val clean = MemoIcons.sanitize(item)
            if (clean.isEmpty() || !MemoIcons.isValid(clean)) continue
            if (seen.add(clean)) out.add(clean)
            if (out.size >= MAX_TOTAL_ICONS) break
        }
        return out
    }

    /**
     * 내장 아이콘(먼저) + 원격 아이콘(뒤, 중복 제거) — 항상 내장 아이콘이 들어 있고,
     * 정리되지 않은 원격 항목은 [parse] 와 같은 규칙으로 거르고, 합친 전체는 [MAX_TOTAL_ICONS]개 이하.
     */
    fun merge(builtIn: List<String>, remote: List<String>?): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        fun add(raw: String) {
            if (out.size >= MAX_TOTAL_ICONS) return
            val clean = MemoIcons.sanitize(raw)
            if (clean.isEmpty() || !MemoIcons.isValid(clean)) return
            if (seen.add(clean)) out.add(clean)
        }
        for (i in builtIn) add(i)
        if (remote != null) for (i in remote) add(i)
        return out
    }

    /** 원격 목록에 내장 목록에 없는 '새 아이콘' 이 몇 개인지 */
    fun countNew(builtIn: List<String>, remote: List<String>?): Int {
        val base = merge(builtIn, null).toSet()
        return merge(builtIn, remote).count { it !in base }
    }

    /** 아이콘 목록을 icons.json 형식 문자열로 — 기기에 받아 둔 목록을 저장할 때 쓴다 (다시 [parse] 로 읽는다) */
    fun encode(icons: List<String>): String {
        val sb = StringBuilder("{\"version\":1,\"icons\":[")
        icons.forEachIndexed { idx, raw ->
            if (idx > 0) sb.append(',')
            sb.append('"')
            for (ch in raw) {
                when {
                    ch == '"' -> sb.append("\\\"")
                    ch == '\\' -> sb.append("\\\\")
                    ch < ' ' -> sb.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    else -> sb.append(ch)
                }
            }
            sb.append('"')
        }
        sb.append("]}")
        return sb.toString()
    }

    // ---------------------------------------------------------------- 아주 작은 JSON 배열 추출기

    private class JsonError : Exception()

    /**
     * `{"key": [ "문자열", ... ], ...}` 에서 key 배열의 문자열들만 순서대로 꺼낸다.
     * 문자열이 아닌 원소·잘못된 이스케이프·닫히지 않은 배열은 형식 오류(null).
     */
    private fun readStringArray(json: String, key: String): List<String>? {
        return try {
            parseArrayBody(json, key)
        } catch (_: JsonError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseArrayBody(json: String, key: String): List<String> {
        val keyToken = "\"$key\""
        var i = json.indexOf(keyToken)
        if (i < 0) throw JsonError()
        i += keyToken.length
        i = skipWs(json, i)
        if (i >= json.length || json[i] != ':') throw JsonError()
        i = skipWs(json, i + 1)
        if (i >= json.length || json[i] != '[') throw JsonError()
        i++
        val out = ArrayList<String>()
        var expectValue = true
        while (true) {
            i = skipWs(json, i)
            if (i >= json.length) throw JsonError()
            val c = json[i]
            if (c == ']') {
                if (expectValue && out.isNotEmpty()) throw JsonError()
                return out
            }
            if (c == ',') {
                if (expectValue) throw JsonError()
                expectValue = true
                i++
                continue
            }
            if (c != '"') throw JsonError()
            if (!expectValue) throw JsonError()
            val (value, next) = readJsonString(json, i)
            out.add(value)
            expectValue = false
            i = next
        }
    }

    private fun skipWs(s: String, start: Int): Int {
        var i = start
        while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        return i
    }

    /** i 는 여는 큰따옴표 위치. (해독한 문자열, 닫는 큰따옴표 다음 위치) 를 돌려준다. */
    private fun readJsonString(s: String, start: Int): Pair<String, Int> {
        if (start >= s.length || s[start] != '"') throw JsonError()
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> return sb.toString() to (i + 1)
                c == '\\' -> {
                    if (i + 1 >= s.length) throw JsonError()
                    when (val e = s[i + 1]) {
                        '"' -> { sb.append('"'); i += 2 }
                        '\\' -> { sb.append('\\'); i += 2 }
                        '/' -> { sb.append('/'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'u' -> {
                            if (i + 6 > s.length) throw JsonError()
                            val hex = s.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16) ?: throw JsonError()
                            sb.append(code.toChar())
                            i += 6
                        }
                        else -> throw JsonError()
                    }
                }
                c < ' ' -> throw JsonError() // JSON 문자열 안에 그대로 들어온 제어문자는 형식 오류
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        throw JsonError() // 닫는 따옴표 없음
    }
}
