package com.jihoon.safememo.core

import java.util.Locale

/**
 * v1.3.0 카테고리 그룹 모델 (순수 Kotlin — JVM 단위 테스트 가능).
 *
 * 사용자 요청: "카테고리 목록이 있으면 예를 들어 A목록 B목록 C목록 .... 카테고리를 그룹으로 묶을 수 있게
 * 예) A목록 C목록 그룹 묶다"
 *
 * - 메모의 기존 태그(tags)는 전혀 바꾸지 않는다. 그룹은 태그 이름을 묶어 두는 별도의 목록일 뿐이다.
 * - 한 카테고리(태그)가 여러 그룹에 동시에 들어갈 수 있다 (예: "중요"=[A, C], "전체업무"=[A, B, C]).
 * - 태그 비교는 앞뒤 공백·맨 앞 '#'·대소문자를 무시한다.
 * - 그룹 삭제는 그룹 목록에서만 빼는 것 — 메모와 태그는 절대 지우지 않는다.
 * - 잠긴 메모(비밀 메모·개별 비밀번호)의 태그는 빠른 확인(10분) 중이 아니면 필터에도 노출하지 않는다.
 */
data class TagGroup(
    val id: String,
    val name: String,
    val tags: List<String>
)

object TagGroups {
    const val MAX_NAME_LENGTH = 40
    const val MAX_TAG_LENGTH = 30
    const val MAX_TAGS = 60
    const val MAX_GROUPS = 200

    /** 태그 이름 정리: 앞뒤 공백 제거 → 맨 앞 '#' 제거 → 다시 공백 제거 → 30자 제한 */
    fun normalizeTag(raw: String): String =
        raw.trim().trimStart('#').trim().take(MAX_TAG_LENGTH).trim()

    /** 태그 목록 정리: 빈 것 버림, 대소문자 무시 중복 제거(먼저 나온 표기 유지), 최대 60개 */
    fun normalizeTags(raw: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (t in raw) {
            val n = normalizeTag(t)
            if (n.isEmpty()) continue
            val key = n.lowercase(Locale.ROOT)
            if (seen.add(key)) out.add(n)
            if (out.size >= MAX_TAGS) break
        }
        return out
    }

    /** 그룹 이름 정리: 앞뒤 공백 제거, 40자 제한 (빈 이름은 그대로 빈 문자열) */
    fun normalizeName(raw: String): String = raw.trim().take(MAX_NAME_LENGTH).trim()

    /** 새 그룹 만들기 — 빈 이름은 거부한다 */
    fun create(name: String, tags: List<String>, id: String): TagGroup {
        val n = normalizeName(name)
        require(n.isNotEmpty()) { "그룹 이름이 비어 있습니다" }
        return TagGroup(id = id, name = n, tags = normalizeTags(tags))
    }

    /** 기존 그룹의 이름·태그를 바꾼 새 그룹 — 빈 이름은 거부한다 */
    fun withChanges(group: TagGroup, name: String, tags: List<String>): TagGroup {
        val n = normalizeName(name)
        require(n.isNotEmpty()) { "그룹 이름이 비어 있습니다" }
        return group.copy(name = n, tags = normalizeTags(tags))
    }

    /** 파일 이름·그룹 ID 로 안전한지 (경로 이탈 차단) */
    fun isValidId(id: String): Boolean {
        if (id.isEmpty() || id.length > 64) return false
        if (id.contains("..")) return false
        return id.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' }
    }

    /** 저장소에서 읽은 목록 정리: 빈 이름·잘못된 ID 버림, 같은 ID 는 먼저 것만, 태그 정규화 */
    fun normalizeAll(groups: List<TagGroup>): List<TagGroup> {
        val seenIds = HashSet<String>()
        val out = ArrayList<TagGroup>()
        for (g in groups) {
            val name = normalizeName(g.name)
            if (name.isEmpty()) continue
            if (!isValidId(g.id)) continue
            if (!seenIds.add(g.id)) continue
            out.add(TagGroup(id = g.id, name = name, tags = normalizeTags(g.tags)))
            if (out.size >= MAX_GROUPS) break
        }
        return out
    }

    /** 이 태그가 그룹에 들어 있는가 (앞뒤 공백·'#'·대소문자 무시) */
    fun containsTag(group: TagGroup, tag: String): Boolean {
        val key = normalizeTag(tag).lowercase(Locale.ROOT)
        if (key.isEmpty()) return false
        return group.tags.any { normalizeTag(it).lowercase(Locale.ROOT) == key }
    }

    /** 메모가 그룹의 어떤 태그든 하나라도 가지고 있는가 (OR 일치) */
    fun matches(memo: MemoRecord, group: TagGroup): Boolean =
        memo.tags.any { containsTag(group, it) }

    /** 그룹 삭제: 그룹 목록에서만 뺀다 — 메모·태그는 절대 건드리지 않는다 */
    fun without(groups: List<TagGroup>, id: String): List<TagGroup> =
        groups.filterNot { it.id == id }

    /**
     * 백업 복원 병합: 기존 그룹 유지 + 백업의 그룹은 같은 ID 면 덮어쓰고 새 ID 면 추가.
     * 백업에 그룹이 없으면(v1.0.0~v1.2.0 백업) 기존 그룹을 그대로 둔다.
     */
    fun merge(existing: List<TagGroup>, incoming: List<TagGroup>): List<TagGroup> {
        if (incoming.isEmpty()) return existing
        val map = LinkedHashMap<String, TagGroup>()
        for (g in existing) map[g.id] = g
        for (g in incoming) map[g.id] = g
        return normalizeAll(map.values.toList())
    }

    /**
     * 목록 필터 칩에 보여 줄 태그 목록.
     * 잠긴 메모(비밀 메모·개별 비밀번호)의 태그는 빠른 확인(10분) 중이 아니면 노출하지 않는다.
     */
    fun visibleTags(memos: List<MemoRecord>, quickUnlocked: Boolean): List<String> =
        memos.filter { quickUnlocked || !it.isLocked }
            .flatMap { it.tags }
            .distinct()
            .sorted()

    /**
     * 메모 목록 필터링.
     * - 필터 없음: 모든 메모(잠긴 메모는 제목으로만 검색 — 기존 동작 그대로)
     * - 카테고리 필터: 그 태그가 있는 메모만 (잠긴 메모는 빠른 확인 중일 때만)
     * - 그룹 필터: 그룹의 어떤 태그든 하나라도 있는 메모만 (OR 일치, 잠긴 메모는 빠른 확인 중일 때만)
     * - 잠긴 메모의 태그가 필터를 통해 드러나지 않도록, 잠겨 있고 빠른 확인 중이 아니면 제외한다.
     */
    fun filter(
        memos: List<MemoRecord>,
        activeTag: String?,
        activeGroup: TagGroup?,
        query: String,
        quickUnlocked: Boolean
    ): List<MemoRecord> {
        val q = query.trim()
        return memos.filter { m ->
            val searchable = !m.isLocked || quickUnlocked
            if (!searchable) {
                // 잠긴 메모: 태그·그룹 필터가 걸려 있으면 보이지 않고, 없으면 제목으로만 검색된다
                activeTag == null && activeGroup == null && (q.isEmpty() || m.title.contains(q, true))
            } else {
                val tagOk = when {
                    activeTag != null -> m.tags.any { it.equals(activeTag, ignoreCase = true) }
                    activeGroup != null -> matches(m, activeGroup)
                    else -> true
                }
                val queryOk = q.isEmpty() || m.title.contains(q, true) || m.body.contains(q, true) ||
                    m.tags.any { it.contains(q, true) }
                tagOk && queryOk
            }
        }
    }
}
