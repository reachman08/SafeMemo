package com.jihoon.safememo.core

import java.util.Locale

/**
 * v1.4.0 빠른 묶기 (길게 눌러 여러 개 선택 → 입력 없이 한 번에 그룹으로 묶기) — 순수 Kotlin, JVM 단위 테스트 가능.
 *
 * 사용자 요청 (v1.4.0): "그룹으로 묶을 때 제목을 하나하나 입력하지 않고 목록을 길게 눌러 여러개 2부터 묶을 수 있게"
 * 사용자 요청 (v1.4.1): "아직 그룹 묶기가 제목 입력을 하도록 되어 있다 입력 창은 없애고 길게 눌러서 합쳐지면 그룹 제목 기입하도록"
 *   → '+ 그룹' · '+ 새 그룹' 은 제목 입력창 없이 바로 빠른 선택 모드([defaultPickMode]),
 *     제목 입력은 합쳐진 직후의 한 칸 대화상자에서만 묻는다.
 *
 * 동작 규칙:
 * - 2개 이상 선택했을 때만 묶을 수 있다 ([canBundle]).
 * - 카테고리 칩을 길게 눌러 2개 이상 고르면: 스마트 이름([smartName], 2개는 `A목록 · C목록`, 3개 이상은 `A목록 · B목록 +1`)으로
 *   그룹을 만든다. 이미 같은 이름의 그룹이 있으면 `A목록 · C목록 (2)` 처럼 번호를 붙인다 ([uniqueName]).
 * - 메모 카드를 길게 눌러 2개 이상 고르면:
 *   ① 고른 메모가 모두 태그를 가지고 있고 보이는 태그가 2개 이상이면 → 그 태그들로 그룹을 만든다 (메모는 그대로).
 *   ② 그렇지 않으면(태그가 없거나 1개뿐이거나, 잠긴 메모라 태그를 볼 수 없으면) → 새 기본 태그
 *      (`묶음 1` / `Group 1` / `グループ1` — [nextIndexedName])를 만들어 고른 메모 모두에 조용히 붙이고
 *      그 태그로 그룹을 만든다. 제목 입력 대화상자가 필요 없다.
 * - 개인정보 보호: 잠긴 메모(비밀 메모·개별 비밀번호)의 태그는 10분 빠른 확인 중이 아니면
 *   수집도, 이름 충돌 검사도 하지 않는다 → 자동 그룹 이름에 숨은 태그 이름이 절대 드러나지 않는다.
 * - 이름 길이는 항상 40자 이하 ([TagGroups.MAX_NAME_LENGTH]).
 */
/** v1.4.1: '+ 그룹' · '+ 새 그룹' 을 눌렀을 때 바로 들어갈 빠른 선택 모드 */
enum class QuickPickMode { TAGS, MEMOS, NONE }

/** v1.4.4: 고른 메모들을 기존 그룹에 넣은 결과 — 메모마다 붙인 그룹 대표 태그와 바뀐 메모 목록 */
data class GroupAddPlan(
    val tag: String,
    val updatedMemos: List<MemoRecord>
)

data class QuickGroupPlan(
    /** 새로 만들 그룹 (ID·이름·태그가 모두 채워져 있다) */
    val group: TagGroup,
    /** 태그를 새로 붙인 뒤의 선택 메모 목록 (태그를 붙이지 않았으면 원본 그대로의 선택 메모) */
    val updatedMemos: List<MemoRecord>,
    /** 고른 메모 모두에 붙인 기본 태그 (예: `묶음 1`). 태그를 붙이지 않았으면 null */
    val appliedTag: String?
)

object QuickGroups {
    /** 묶을 수 있는 최소 선택 개수 */
    const val MIN_SELECTION = 2
    /** 자동 이름에서 태그를 잇는 구분자 */
    const val NAME_SEPARATOR = " · "
    const val MAX_NAME_LENGTH = TagGroups.MAX_NAME_LENGTH
    /** 이름에 실제로 넣는 태그 개수 (나머지는 `+N`) */
    const val NAMED_TAGS = 2

    /** 2개 이상 선택했을 때만 묶기 버튼이 활성화된다 */
    fun canBundle(selectedCount: Int): Boolean = selectedCount >= MIN_SELECTION

    /**
     * v1.4.1: '+ 그룹' · '+ 새 그룹' 진입 시 고를 빠른 선택 모드 (제목 입력창 없이 바로 선택 모드).
     * - 보이는 카테고리가 2개 이상 → 카테고리 칩 선택 ([QuickPickMode.TAGS])
     * - 카테고리가 2개 미만이고 메모가 2개 이상 → 메모 카드 선택 ([QuickPickMode.MEMOS])
     * - 항목이 1개뿐이어도 있으면 그 종류의 선택 모드로 들어가 안내 문구를 보여 준다
     * - 둘 다 없으면 [QuickPickMode.NONE] (묶을 항목이 없음)
     */
    fun defaultPickMode(tagCount: Int, memoCount: Int): QuickPickMode = when {
        tagCount >= MIN_SELECTION -> QuickPickMode.TAGS
        memoCount >= MIN_SELECTION -> QuickPickMode.MEMOS
        tagCount >= 1 -> QuickPickMode.TAGS
        memoCount >= 1 -> QuickPickMode.MEMOS
        else -> QuickPickMode.NONE
    }

    /**
     * 자동 그룹 이름 만들기.
     * - 태그 2개: `A목록 · C목록`
     * - 태그 3개 이상: `A목록 · B목록 +1` (`+N` = 처음 두 개를 뺀 나머지 개수)
     * - 태그 1개: 그 태그 이름 그대로
     * - 태그 없음: 빈 문자열
     * 결과는 항상 40자 이하.
     */
    fun smartName(tags: List<String>): String {
        val norm = TagGroups.normalizeTags(tags)
        if (norm.isEmpty()) return ""
        if (norm.size == 1) return truncateName(norm[0])
        val suffix = if (norm.size > NAMED_TAGS) " +${norm.size - NAMED_TAGS}" else ""
        val base = norm[0] + NAME_SEPARATOR + norm[1]
        val room = (MAX_NAME_LENGTH - suffix.length).coerceAtLeast(0)
        val head = if (base.length > room) truncateName(base, room) else base
        return truncateName((head + suffix).trim())
    }

    /**
     * 같은 이름(앞뒤 공백·대소문자 무시)이 이미 있으면 ` (2)`, ` (3)` … 을 붙여 겹치지 않는 이름을 돌려준다.
     * 결과는 항상 40자 이하 (번호가 붙어도 원래 이름 끝을 잘라 맞춘다).
     */
    fun uniqueName(base: String, existingNames: Collection<String>): String {
        val b = TagGroups.normalizeName(base)
        if (b.isEmpty()) return ""
        val taken = existingNames.map { it.trim().lowercase(Locale.ROOT) }.toHashSet()
        if (b.lowercase(Locale.ROOT) !in taken) return b
        var n = 2
        while (true) {
            val suffix = " ($n)"
            val room = (MAX_NAME_LENGTH - suffix.length).coerceAtLeast(0)
            val stem = truncateName(b, room)
            val candidate = truncateName((stem + suffix).trim())
            if (candidate.lowercase(Locale.ROOT) !in taken) return candidate
            n++
        }
    }

    /**
     * 번호 붙은 기본 이름 만들기 — 이미 쓰는 이름(그룹 이름·태그)과 겹치지 않는 가장 작은 번호를 고른다.
     * format 은 `%d` (또는 `%1$d`) 자리에 번호가 들어간다:
     * 한국어 `묶음 %d` → `묶음 1`, English `Group %d` → `Group 1`, 日本語 `グループ%d` → `グループ1`.
     */
    fun nextIndexedName(format: String, existingNames: Collection<String>): String {
        val taken = existingNames.map { it.trim().lowercase(Locale.ROOT) }.toHashSet()
        var n = 1
        while (true) {
            val candidate = truncateName(format.replace("%1\$d", n.toString()).replace("%d", n.toString()))
            if (candidate.isNotEmpty() && candidate.lowercase(Locale.ROOT) !in taken) return candidate
            n++
        }
    }

    /**
     * 선택한 메모에서 지금 보이는(개인정보 안전한) 태그만 모아 정리한다.
     * 잠긴 메모의 태그는 빠른 확인(10분) 중일 때만 포함한다.
     */
    fun visibleSelectionTags(selected: List<MemoRecord>, quickUnlocked: Boolean): List<String> =
        TagGroups.normalizeTags(
            selected.filter { quickUnlocked || !it.isLocked }.flatMap { it.tags }
        )

    /**
     * 카테고리 칩을 2개 이상 골랐을 때 만들 그룹 (입력 없음).
     * 2개 미만이면 null.
     */
    fun planForTags(selectedTags: List<String>, existingGroups: List<TagGroup>, newId: String): TagGroup? {
        val tags = TagGroups.normalizeTags(selectedTags)
        if (!canBundle(tags.size)) return null
        val name = uniqueName(smartName(tags), existingGroups.map { it.name })
        return TagGroups.create(name, tags, newId)
    }

    /**
     * 메모 카드를 2개 이상 골랐을 때 만들 그룹 계획 (입력 없음).
     * - 모두 태그가 있고 보이는 태그가 2개 이상이면 그 태그들로 그룹을 만든다 (메모는 바꾸지 않음).
     * - 아니면 기본 태그(예: `묶음 1`)를 만들어 선택한 모든 메모에 붙이고 그 태그로 그룹을 만든다.
     * 2개 미만이면 null.
     */
    fun planForMemos(
        selected: List<MemoRecord>,
        allMemos: List<MemoRecord>,
        existingGroups: List<TagGroup>,
        quickUnlocked: Boolean,
        defaultNameFormat: String,
        newId: String
    ): QuickGroupPlan? {
        val chosen = selected.distinctBy { it.id }
        if (!canBundle(chosen.size)) return null
        val existingNames = existingGroups.map { it.name }
        val visible = visibleSelectionTags(chosen, quickUnlocked)
        val everyMemoTagged = chosen.all { (quickUnlocked || !it.isLocked) && it.tags.isNotEmpty() }

        if (visible.size >= 2 && everyMemoTagged) {
            val name = uniqueName(smartName(visible), existingNames)
            return QuickGroupPlan(
                group = TagGroups.create(name, visible, newId),
                updatedMemos = chosen,
                appliedTag = null
            )
        }

        // 태그가 없거나 1개뿐이거나 잠겨서 태그를 볼 수 없을 때: 새 기본 태그를 선택한 메모 모두에 붙인다.
        // 이름 충돌 검사에는 그룹 이름과 '지금 보이는' 태그만 쓴다 (숨은 태그 이름이 새 이름에 영향을 주지 않음).
        val taken = existingNames + TagGroups.visibleTags(allMemos, quickUnlocked)
        val tag = nextIndexedName(defaultNameFormat, taken)
        val name = uniqueName(tag, existingNames)
        val updated = chosen.map { addTag(it, tag) }
        return QuickGroupPlan(
            group = TagGroups.create(name, listOf(tag), newId),
            updatedMemos = updated,
            appliedTag = tag
        )
    }

    /** 메모에 태그를 하나 붙인다 — 이미 같은 태그(대소문자 무시)가 있으면 그대로, 태그 상한(60)이면 그대로 */
    fun addTag(memo: MemoRecord, tag: String): MemoRecord {
        val n = TagGroups.normalizeTag(tag)
        if (n.isEmpty()) return memo
        val key = n.lowercase(Locale.ROOT)
        if (memo.tags.any { TagGroups.normalizeTag(it).lowercase(Locale.ROOT) == key }) return memo
        if (memo.tags.size >= TagGroups.MAX_TAGS) return memo
        return memo.copy(tags = memo.tags + n)
    }

    /**
     * v1.4.3: 묶은 직후 그 그룹 필터를 켤지 정한다.
     * v1.4.3부터 그룹(📁) 필터는 잠긴 메모(비밀 메모·개별 비밀번호)도 포함해 제목·🔒·날짜만 보여 주므로
     * (카드의 본문·사진·태그는 계속 숨김), 잠긴 메모만 묶었어도 2개 이상 묶었으면 그룹 필터를 켠다 —
     * 방금 묶은 메모가 새 📁 그룹 칩을 눌렀을 때 그대로 보인다.
     */
    fun shouldActivateGroupFilter(selected: List<MemoRecord>, quickUnlocked: Boolean): Boolean =
        selected.distinctBy { it.id }.size >= MIN_SELECTION

    /** v1.4.2: 새로 만든 그룹을 맨 앞에 둔다 — 필터 바에서 새 📁 그룹 칩이 바로 보이도록 */
    fun prependGroup(existing: List<TagGroup>, group: TagGroup): List<TagGroup> =
        listOf(group) + existing.filterNot { it.id == group.id }

    // ---------------------------------------------------------------- v1.4.4 기존 그룹에 추가

    /**
     * v1.4.4: 기존 그룹에 추가는 1개 이상 선택 + 그룹이 1개 이상 있을 때 가능.
     * (새 그룹으로 묶기 [canBundle] 는 계속 2개 이상)
     */
    fun canAddToExistingGroup(selectedCount: Int, groupCount: Int): Boolean =
        selectedCount >= 1 && groupCount >= 1

    /**
     * v1.4.4: 그룹 폴더에 아직 들어 있지 않은 후보 메모 목록.
     * - 이 그룹의 어떤 태그든 하나라도 가진 메모([TagGroups.matches])는 제외
     * - 어느 그룹에도 없는 메모(폴더 없음)를 먼저, 다른 그룹에 들어 있는 메모를 뒤에
     * - 각 묶음 안에서는 고정 우선, 최근 저장 순
     */
    fun candidatesForGroup(
        allMemos: List<MemoRecord>,
        group: TagGroup,
        allGroups: List<TagGroup>
    ): List<MemoRecord> {
        val otherGroups = allGroups.filterNot { it.id == group.id }
        return allMemos
            .distinctBy { it.id }
            .filterNot { TagGroups.matches(it, group) }
            .sortedWith(
                compareBy<MemoRecord> { if (TagGroups.belongsToAnyGroup(it, otherGroups)) 1 else 0 }
                    .thenByDescending { it.pinned }
                    .thenByDescending { it.updatedAt }
            )
    }

    /**
     * v1.4.4: 고른 메모들을 기존 그룹에 넣는다 — 그룹 대표 태그([TagGroups.primaryTag])를
     * 기존 태그를 지우지 않고 덧붙인다(이미 있으면 그대로). 잠금 상태·isSecret·나머지 필드는 그대로.
     */
    fun addMemosToGroup(selected: List<MemoRecord>, group: TagGroup): GroupAddPlan {
        val tag = TagGroups.primaryTag(group)
        val chosen = selected.distinctBy { it.id }
        return GroupAddPlan(tag = tag, updatedMemos = chosen.map { addTag(it, tag) })
    }

    /** v1.4.4: 고른 카테고리(태그)들을 기존 그룹에 합친 새 그룹 목록 (다른 그룹은 그대로) */
    fun addTagsToGroup(groups: List<TagGroup>, groupId: String, tags: List<String>): List<TagGroup> =
        groups.map { if (it.id == groupId) TagGroups.withAddedTags(it, tags) else it }

    /** v1.4.4: 그룹에 들어 있는 메모 수 — 그룹 목록의 `📁 이름 (N)` 표시용 */
    fun countMemosInGroup(memos: List<MemoRecord>, group: TagGroup): Int =
        memos.count { TagGroups.matches(it, group) }

    /** 이름을 max 자 이하로 자른다 (서로게이트 쌍을 반으로 가르지 않고, 끝 공백 제거) */
    private fun truncateName(raw: String, max: Int = MAX_NAME_LENGTH): String {
        val s = raw.trim()
        if (s.length <= max) return s
        var end = max
        if (end > 0 && s[end - 1].isHighSurrogate()) end--
        return s.substring(0, end).trimEnd()
    }
}
