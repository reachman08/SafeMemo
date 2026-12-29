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
 * - v1.4.3: 그룹(📁) 필터는 잠긴 메모(비밀 메모·개별 비밀번호)도 포함한다 — 카드에는 제목·🔒/🔑·저장 날짜만
 *   보여 주고 본문·사진·태그는 그대로 숨긴다. 잠긴 메모에만 있는 숨은 태그(#비밀태그)는 빠른 확인(10분) 중이 아니면
 *   태그 칩·검색으로 노출하지 않는다.
 * - v1.4.3 폴더 동작: 어떤 그룹에든 들어 있는 메모는 기본 '전체' 목록(그룹·태그 필터 없음 · 검색어 없음)에 보이지 않고
 *   그 그룹 안에서만 보인다. 검색(검색어 있음)은 그룹에 든 메모까지 전체에서 찾는다.
 * - v1.5.6 메모 ID 기반 그룹(memoIds): 메모 카드를 길게 눌러 묶은 그룹은 태그가 아니라 이 그룹에 넣은 메모 ID 목록
 *   ([memoIds])으로만 일치를 판단한다. 그래서 다른 그룹과 태그가 겹쳐도 메모가 섞이지 않는다. [memoIds] 가 비어 있으면
 *   (v1.5.6 이전에 만든 태그 기반 그룹 · 카테고리 칩으로 묶은 그룹) 예전처럼 태그 OR 일치로 판단한다.
 */
data class TagGroup(
    val id: String,
    val name: String,
    val tags: List<String>,
    /**
     * v1.5.6: 이 폴더에 직접 넣은 메모 ID 목록. 비어 있지 않으면 [TagGroups.matches] 는 태그를 보지 않고 이 목록만 본다.
     * 비어 있으면 예전 태그 OR 일치(v1.5.6 이전 그룹·카테고리 칩 묶기).
     */
    val memoIds: List<String> = emptyList()
)

object TagGroups {
    const val MAX_NAME_LENGTH = 40
    const val MAX_TAG_LENGTH = 30
    const val MAX_TAGS = 60
    const val MAX_GROUPS = 200
    /** v1.5.6: 한 그룹에 직접 담을 수 있는 메모 ID 최대 개수 */
    const val MAX_MEMO_IDS = 5_000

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

    /**
     * v1.5.6: 메모 ID 목록 정리 — 앞뒤 공백 제거, 빈 것 버림, 중복 제거(먼저 나온 것 유지), 최대 [MAX_MEMO_IDS] 개.
     */
    fun normalizeMemoIds(raw: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (r in raw) {
            val id = r.trim()
            if (id.isEmpty()) continue
            if (seen.add(id)) out.add(id)
            if (out.size >= MAX_MEMO_IDS) break
        }
        return out
    }

    /** 새 그룹 만들기 — 빈 이름은 거부한다 */
    fun create(name: String, tags: List<String>, id: String, memoIds: List<String> = emptyList()): TagGroup {
        val n = normalizeName(name)
        require(n.isNotEmpty()) { "그룹 이름이 비어 있습니다" }
        return TagGroup(id = id, name = n, tags = normalizeTags(tags), memoIds = normalizeMemoIds(memoIds))
    }

    /** 기존 그룹의 이름·태그를 바꾼 새 그룹 — 빈 이름은 거부한다. v1.5.6: memoIds 는 기본 그대로 보존한다 */
    fun withChanges(
        group: TagGroup,
        name: String,
        tags: List<String>,
        memoIds: List<String> = group.memoIds
    ): TagGroup {
        val n = normalizeName(name)
        require(n.isNotEmpty()) { "그룹 이름이 비어 있습니다" }
        return group.copy(name = n, tags = normalizeTags(tags), memoIds = normalizeMemoIds(memoIds))
    }

    /**
     * v1.4.4: 기존 그룹에 카테고리(태그)들을 합친 새 그룹.
     * - 기존 태그는 그대로 두고 뒤에 덧붙인다 (기존 순서 유지)
     * - 정규화(앞뒤 공백·'#' 제거) 후 대소문자 무시 중복 제거, 최대 60개
     * - 한 카테고리가 여러 그룹에 동시에 들어갈 수 있다 (다른 그룹은 건드리지 않음)
     */
    fun withAddedTags(group: TagGroup, tags: List<String>): TagGroup =
        group.copy(tags = normalizeTags(group.tags + tags))

    /**
     * v1.4.4: 그룹에 메모를 넣을 때 붙일 대표 태그.
     * - 그룹에 태그가 있으면 첫 번째 태그(정규화)
     * - 태그가 하나도 없으면 그룹 이름을 태그로 정규화한 것
     */
    fun primaryTag(group: TagGroup): String =
        normalizeTags(group.tags).firstOrNull() ?: normalizeTag(group.name)

    /**
     * v1.4.4: 그룹에 태그가 하나도 없으면 대표 태그(그룹 이름)를 그룹 자신의 태그로도 넣어 준다.
     * 그래야 대표 태그를 붙여 넣은 메모가 그 그룹 안에 실제로 보인다.
     */
    fun ensurePrimaryTag(group: TagGroup): TagGroup {
        if (normalizeTags(group.tags).isNotEmpty()) return group
        val t = normalizeTag(group.name)
        if (t.isEmpty()) return group
        return group.copy(tags = listOf(t))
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
            out.add(
                TagGroup(
                    id = g.id,
                    name = name,
                    tags = normalizeTags(g.tags),
                    memoIds = normalizeMemoIds(g.memoIds)
                )
            )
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

    /**
     * 메모가 이 그룹에 들어 있는가 (v1.5.6).
     * - [TagGroup.memoIds] 가 비어 있지 않으면: 오직 그 ID 목록에 있을 때만 true — 태그가 겹쳐도 다른 메모가 섞이지 않는다.
     * - 비어 있으면(옛 그룹·카테고리 칩 묶기): 예전처럼 메모의 어떤 태그든 하나라도 있으면 true (OR 일치).
     */
    fun matches(memo: MemoRecord, group: TagGroup): Boolean =
        if (group.memoIds.isNotEmpty()) group.memoIds.contains(memo.id)
        else memo.tags.any { containsTag(group, it) }

    /** 이 그룹이 메모 ID 기반(폴더 격리)인가 — false 면 옛 태그 기반 그룹 */
    fun isMemoBased(group: TagGroup): Boolean = group.memoIds.isNotEmpty()

    /**
     * v1.5.6: 이 그룹에 지금 들어 있는 메모 ID 목록.
     * - 메모 ID 기반 그룹: 저장된 memoIds 그대로
     * - 옛 태그 기반 그룹: 전체 메모 중 지금 태그가 맞는 메모 ID 를 모아서 돌려준다 (아직 저장은 하지 않음)
     */
    fun memberIds(group: TagGroup, allMemos: List<MemoRecord>): List<String> =
        if (group.memoIds.isNotEmpty()) normalizeMemoIds(group.memoIds)
        else normalizeMemoIds(allMemos.filter { matches(it, group) }.map { it.id })

    /**
     * v1.5.6: 옛 태그 기반 그룹을 메모 ID 기반으로 바꾼다(현재 맞는 메모를 memoIds 로 고정, 태그는 비움).
     * 이미 메모 ID 기반이면 그대로 돌려준다.
     */
    fun withMaterializedMemoIds(group: TagGroup, allMemos: List<MemoRecord>): TagGroup {
        if (group.memoIds.isNotEmpty()) return group
        val ids = normalizeMemoIds(allMemos.filter { matches(it, group) }.map { it.id })
        return group.copy(tags = emptyList(), memoIds = ids)
    }

    /**
     * v1.5.6 '그룹에서 빼기': 지금 그룹에 들어 있는 메모 ID 를 memoIds 로 고정한 뒤 고른 ID 만 뺀다.
     * 태그도 비우므로 뺀 메모가 태그가 겹친다는 이유로 다시 들어오지 않는다.
     */
    fun removeMemosFromGroup(group: TagGroup, allMemos: List<MemoRecord>, removeIds: Collection<String>): TagGroup {
        val base = withMaterializedMemoIds(group, allMemos)
        val remove = removeIds.map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        val kept = normalizeMemoIds(base.memoIds.filterNot { it in remove })
        return base.copy(tags = emptyList(), memoIds = kept)
    }

    /** v1.5.6: 메모가 영구 삭제되면 모든 그룹의 memoIds 에서 그 ID 를 정리한다 (옛 태그 기반 그룹은 건드리지 않음) */
    fun pruneMemoIds(groups: List<TagGroup>, removedIds: Collection<String>): List<TagGroup> {
        if (removedIds.isEmpty()) return groups
        val removed = removedIds.map { it.trim() }.filter { it.isNotEmpty() }.toHashSet()
        if (removed.isEmpty()) return groups
        return groups.map { g ->
            if (g.memoIds.isEmpty() || g.memoIds.none { it in removed }) g
            else g.copy(memoIds = g.memoIds.filterNot { it in removed })
        }
    }

    /** 그룹 삭제: 그룹 목록에서만 뺀다 — 메모·태그는 절대 건드리지 않는다 */
    fun without(groups: List<TagGroup>, id: String): List<TagGroup> =
        groups.filterNot { it.id == id }

    /**
     * 백업 복원 병합: 기존 그룹 순서·태그를 그대로 두고, 백업의 그룹을 더한다.
     * - 같은 ID 가 이미 있으면: 내용이 같으면 그대로 두고, 다르면 백업(수정된 내용)으로 바꾼다.
     * - 다른 ID 라도 정리된 이름 + 정리해서 정렬한 태그가 완전히 같으면 중복으로 보고 기존 그룹을 유지한다 (v1.5.5).
     * - 백업 안에 같은 그룹이 두 번 있어도 한 번만 더한다.
     * - 백업에 그룹이 없으면(v1.0.0~v1.2.0 백업) 기존 그룹을 그대로 둔다.
     */
    fun merge(existing: List<TagGroup>, incoming: List<TagGroup>): List<TagGroup> {
        if (incoming.isEmpty()) return existing
        val out = ArrayList(normalizeAll(existing))
        val indexById = HashMap<String, Int>()
        val seenFingerprints = HashSet<String>()
        for ((i, g) in out.withIndex()) {
            indexById[g.id] = i
            seenFingerprints.add(fingerprint(g))
        }
        for (raw in incoming) {
            if (out.size >= MAX_GROUPS) break
            val cleaned = normalizeAll(listOf(raw))
            if (cleaned.isEmpty()) continue
            var g = cleaned[0]
            val at = indexById[g.id]
            if (at != null) {
                // v1.5.6: 같은 ID 의 그룹은 백업의 내용을 따르되, memoIds 는 합집합으로 모아 어느 쪽 메모도 잃지 않는다
                val mergedIds = normalizeMemoIds(out[at].memoIds + g.memoIds)
                if (mergedIds != g.memoIds) g = g.copy(memoIds = mergedIds)
                if (out[at] != g) {
                    out[at] = g
                    seenFingerprints.add(fingerprint(g))
                }
                continue
            }
            val fp = fingerprint(g)
            if (!seenFingerprints.add(fp)) continue
            indexById[g.id] = out.size
            out.add(g)
        }
        return out
    }

    /** 그룹 지문: 정리된 이름(대소문자 무시) + 정리된 태그를 정렬한 목록(대소문자 무시) + v1.5.6 memoIds 를 정렬한 목록 */
    fun fingerprint(group: TagGroup): String {
        val name = normalizeName(group.name).lowercase(Locale.ROOT)
        val tags = normalizeTags(group.tags).map { it.lowercase(Locale.ROOT) }.sorted()
        val ids = normalizeMemoIds(group.memoIds).sorted()
        return name + "\u0000" + tags.joinToString("\u001F") + "\u0000" + ids.joinToString("\u001F")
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

    /** 이 메모가 어느 그룹에든(하나라도) 들어 있는가 — [matches] 를 따르므로 memoIds 그룹이면 ID 로만 판단한다 */
    fun belongsToAnyGroup(memo: MemoRecord, groups: List<TagGroup>): Boolean =
        groups.any { matches(memo, it) }

    /**
     * 메모 목록 필터링 (v1.4.3).
     * - 기본 '전체' 목록(그룹·태그 필터 없음, 검색어 없음): 어느 그룹에도 들어 있지 않은 메모만 보인다.
     *   그룹에 넣은 메모는 그 그룹(📁) 안에서만 보인다 — 그룹을 지우면(메모·태그는 남음) 다시 '전체'에 나타난다.
     *   잠긴 메모도 제목만 보인다(기존 동작 그대로).
     * - 그룹 필터(📁): 그룹의 어떤 태그든 하나라도 있는 메모 (OR 일치).
     *   **잠긴 메모(비밀 메모·개별 비밀번호)도 빠른 확인 중이 아니어도 포함한다** — 사용자가 직접 넣은 그룹에서
     *   메모가 0개로 사라지던 버그 수정. 카드 렌더링 쪽([MemoCardPrivacy])이 잠긴 메모의 본문·사진·태그를 계속 숨기고
     *   제목·🔒/🔑·저장 날짜만 보여 준다.
     * - 카테고리(#태그) 필터: 그 태그가 있는 메모(그룹에 든 메모 포함). 잠긴 메모는 그 태그가 이미 보이는 태그
     *   (잠기지 않은 메모에도 있는 태그)일 때만 포함한다 — 잠긴 메모에만 있는 숨은 태그(#비밀태그)는
     *   빠른 확인 중이 아니면 절대 드러나지 않는다.
     * - 검색어가 있으면 그룹에 든 메모까지 전체에서 찾는다. 잠긴 메모(빠른 확인 전)는 제목으로만 검색된다 —
     *   본문·태그는 검색으로도 드러나지 않는다.
     */
    fun filter(
        memos: List<MemoRecord>,
        activeTag: String?,
        activeGroup: TagGroup?,
        query: String,
        quickUnlocked: Boolean,
        /** 폴더 동작에 쓰는 전체 그룹 목록 — '전체' 목록에서 그룹에 든 메모를 숨기기 위해 필요하다 */
        allGroups: List<TagGroup> = emptyList()
    ): List<MemoRecord> {
        val q = query.trim()
        val rootView = activeTag == null && activeGroup == null && q.isEmpty()
        // 빠른 확인 중이 아니면 '지금 화면에 보이는 태그'(잠기지 않은 메모의 태그)만 공개된 태그다.
        // 잠긴 메모에만 있는 숨은 태그로는 잠긴 메모가 걸리지 않게 한다.
        val visibleTagKeys: Set<String>? = if (quickUnlocked) null else
            visibleTags(memos, quickUnlocked = false)
                .map { normalizeTag(it).lowercase(Locale.ROOT) }
                .toHashSet()
        val activeTagKey = activeTag?.let { normalizeTag(it).lowercase(Locale.ROOT) }
        return memos.filter { m ->
            val locked = m.isLocked && !quickUnlocked
            // v1.4.3 폴더 동작: 기본 '전체' 목록에는 어느 그룹에도 안 들어간 메모만 보인다
            if (rootView && allGroups.isNotEmpty() && belongsToAnyGroup(m, allGroups)) return@filter false
            val filterOk = when {
                activeGroup != null -> matches(m, activeGroup)
                activeTag != null -> {
                    val hasTag = m.tags.any { normalizeTag(it).lowercase(Locale.ROOT) == activeTagKey }
                    if (!hasTag) false
                    else !locked || visibleTagKeys == null || activeTagKey in visibleTagKeys
                }
                else -> true
            }
            if (!filterOk) return@filter false
            if (q.isEmpty()) return@filter true
            // 잠긴 메모(빠른 확인 전)는 제목으로만 검색된다 — 본문·태그는 검색으로도 드러나지 않는다
            if (locked) m.title.contains(q, true)
            else m.title.contains(q, true) || m.body.contains(q, true) || m.tags.any { it.contains(q, true) }
        }
    }
}
