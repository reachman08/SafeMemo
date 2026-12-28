package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.0 빠른 묶기 단위 테스트
 * - 길게 눌러 2개부터 묶기: 2개 미만이면 묶기 불가([QuickGroups.canBundle])
 * - 스마트 자동 이름: 2개 `A목록 · C목록` / 3개 이상 `A목록 · B목록 +1` / 겹치면 ` (2)` / 항상 40자 이하
 * - 태그 없는 메모 묶기: 기본 태그 `묶음 1` / `Group 1` / `グループ1` 번호 매기기, 선택한 메모 모두에 태그 적용
 * - 개인정보 보호: 잠긴 메모의 숨은 태그는 자동 그룹 이름에 절대 드러나지 않는다
 * - 메모의 기존 필드(제목·본문·고정·잠금·사진·시각)는 그대로 보존된다
 */
class QuickGroupTest {

    private fun memo(
        id: String,
        tags: List<String> = emptyList(),
        title: String = "메모 $id",
        body: String = "본문 $id",
        pinned: Boolean = false,
        isSecret: Boolean = false,
        lockHash: String? = null,
        photos: List<PhotoRef> = emptyList(),
        updatedAt: Long = 1_700_000_000_000L
    ) = MemoRecord(
        id = id, title = title, body = body, tags = tags, pinned = pinned, isSecret = isSecret,
        createdAt = 1_600_000_000_000L, updatedAt = updatedAt, photos = photos,
        lockSalt = if (lockHash != null) "c2FsdA" else null,
        lockHash = lockHash,
        lockIterations = if (lockHash != null) 120_000 else 0,
        lockHint = if (lockHash != null) "힌트" else null,
        lockDigits = if (lockHash != null) PinKeypad.FORMAT_FOUR_DIGITS else PinKeypad.FORMAT_UNKNOWN
    )

    private val fmtKo = "묶음 %d"
    private val fmtEn = "Group %d"
    private val fmtJa = "グループ%d"

    // ---------- 선택 개수 문턱 ----------

    @Test
    fun canBundle_onlyFromTwoSelected() {
        assertFalse(QuickGroups.canBundle(0))
        assertFalse(QuickGroups.canBundle(1))
        assertTrue(QuickGroups.canBundle(2))
        assertTrue(QuickGroups.canBundle(3))
        assertTrue(QuickGroups.canBundle(10))
    }

    // ---------- 스마트 자동 이름 ----------

    @Test
    fun smartName_twoTagsJoinedByMiddleDot() {
        assertEquals("A목록 · C목록", QuickGroups.smartName(listOf("A목록", "C목록")))
    }

    @Test
    fun smartName_threeOrMoreTagsAddsPlusCount() {
        assertEquals("A목록 · B목록 +1", QuickGroups.smartName(listOf("A목록", "B목록", "C목록")))
        assertEquals("A목록 · B목록 +3", QuickGroups.smartName(listOf("A목록", "B목록", "C목록", "D목록", "E목록")))
    }

    @Test
    fun smartName_singleTagAndEmpty() {
        assertEquals("A목록", QuickGroups.smartName(listOf("#A목록 ")))
        assertEquals("", QuickGroups.smartName(emptyList()))
        assertEquals("", QuickGroups.smartName(listOf("  ", "#")))
    }

    @Test
    fun smartName_normalizesAndDedupesBeforeNaming() {
        assertEquals("A목록 · C목록", QuickGroups.smartName(listOf(" #A목록 ", "a목록", "C목록", "")))
    }

    @Test
    fun smartName_neverExceeds40Chars() {
        val longA = "가".repeat(30)
        val longB = "나".repeat(30)
        val two = QuickGroups.smartName(listOf(longA, longB))
        assertTrue(two.length <= 40)
        val three = QuickGroups.smartName(listOf(longA, longB, "다목록"))
        assertTrue(three.length <= 40)
        assertTrue(three.endsWith(" +1"))
    }

    private fun hasUnpairedSurrogate(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return true
                i += 2
            } else if (c.isLowSurrogate()) {
                return true
            } else {
                i++
            }
        }
        return false
    }

    @Test
    fun smartName_truncationDoesNotSplitSurrogatePair() {
        // 이모지 하나 = UTF-16 2칸. 20개(40칸) + 구분자 + 다른 태그 → 잘릴 때 서로게이트 쌍이 반으로 잘리면 안 된다.
        val emojiTag = "😀".repeat(20)
        val name = QuickGroups.smartName(listOf(emojiTag, "C목록"))
        assertTrue(name.length <= 40)
        assertFalse(hasUnpairedSurrogate(name))
        // 앞쪽에서 잘리는 경우(3개 이상 +1 붙음)도 서로게이트가 남지 않아야 한다
        val otherEmojiTag = "😀".repeat(14) + "😎"
        val name2 = QuickGroups.smartName(listOf(emojiTag, otherEmojiTag, "C목록"))
        assertTrue(name2.length <= 40)
        assertTrue(name2.endsWith(" +1"))
        assertFalse(hasUnpairedSurrogate(name2))
        // 번호 붙이기로 끝을 자를 때도 마찬가지
        val base = "😀".repeat(20)
        val numbered = QuickGroups.uniqueName(base, listOf(base))
        assertTrue(numbered.length <= 40)
        assertTrue(numbered.endsWith(" (2)"))
        assertFalse(hasUnpairedSurrogate(numbered))
    }

    // ---------- 중복 이름 번호 붙이기 ----------

    @Test
    fun uniqueName_returnsBaseWhenNoCollision() {
        assertEquals("A목록 · C목록", QuickGroups.uniqueName("A목록 · C목록", emptyList()))
        assertEquals("A목록 · C목록", QuickGroups.uniqueName(" A목록 · C목록 ", listOf("중요", "미팅")))
    }

    @Test
    fun uniqueName_appendsNumberedSuffixOnCollision() {
        assertEquals("A목록 · C목록 (2)", QuickGroups.uniqueName("A목록 · C목록", listOf("A목록 · C목록")))
        assertEquals(
            "A목록 · C목록 (3)",
            QuickGroups.uniqueName("A목록 · C목록", listOf("A목록 · C목록", "A목록 · C목록 (2)"))
        )
        // 대소문자·앞뒤 공백 무시
        assertEquals("group a (2)", QuickGroups.uniqueName("group a", listOf("  Group A ")))
    }

    @Test
    fun uniqueName_suffixStillFitsIn40Chars() {
        val longBase = "가".repeat(40)
        val name = QuickGroups.uniqueName(longBase, listOf(longBase))
        assertTrue(name.length <= 40)
        assertTrue(name.endsWith(" (2)"))
    }

    // ---------- 기본 이름 번호 매기기 (KO/EN/JA) ----------

    @Test
    fun nextIndexedName_koreanStartsAtOneAndSkipsUsed() {
        assertEquals("묶음 1", QuickGroups.nextIndexedName(fmtKo, emptyList()))
        assertEquals("묶음 2", QuickGroups.nextIndexedName(fmtKo, listOf("묶음 1")))
        assertEquals("묶음 3", QuickGroups.nextIndexedName(fmtKo, listOf("묶음 1", "묶음 2")))
        // 다른 그룹 이름 사이에 번호가 비면 그 번호를 먼저 쓴다
        assertEquals("묶음 2", QuickGroups.nextIndexedName(fmtKo, listOf("중요", "묶음 1", "미팅")))
    }

    @Test
    fun nextIndexedName_englishAndJapaneseFormats() {
        assertEquals("Group 1", QuickGroups.nextIndexedName(fmtEn, emptyList()))
        assertEquals("Group 2", QuickGroups.nextIndexedName(fmtEn, listOf("Group 1")))
        assertEquals("グループ1", QuickGroups.nextIndexedName(fmtJa, emptyList()))
        assertEquals("グループ2", QuickGroups.nextIndexedName(fmtJa, listOf("グループ1")))
        assertEquals("グループ10", QuickGroups.nextIndexedName(fmtJa, (1..9).map { "グループ$it" }))
    }

    @Test
    fun nextIndexedName_acceptsPositionalPlaceholderToo() {
        assertEquals("묶음 1", QuickGroups.nextIndexedName("묶음 %1\$d", emptyList()))
        assertEquals("묶음 4", QuickGroups.nextIndexedName("묶음 %1\$d", listOf("묶음 1", "묶음 2", "묶음 3")))
    }

    // ---------- 카테고리 칩 묶기 (입력 없음) ----------

    @Test
    fun planForTags_twoChipsCreatesGroupWithZeroTyping() {
        val g = QuickGroups.planForTags(listOf("A목록", "C목록"), emptyList(), "g-new")
        assertNotNull(g)
        assertEquals("g-new", g!!.id)
        assertEquals("A목록 · C목록", g.name)
        assertEquals(listOf("A목록", "C목록"), g.tags)
    }

    @Test
    fun planForTags_threeChipsUsesPlusCountName() {
        val g = QuickGroups.planForTags(listOf("A목록", "B목록", "C목록"), emptyList(), "g-3")
        assertEquals("A목록 · B목록 +1", g!!.name)
        assertEquals(listOf("A목록", "B목록", "C목록"), g.tags)
    }

    @Test
    fun planForTags_lessThanTwoReturnsNull() {
        assertNull(QuickGroups.planForTags(emptyList(), emptyList(), "g"))
        assertNull(QuickGroups.planForTags(listOf("A목록"), emptyList(), "g"))
        // 같은 태그를 두 번 골라도 실제로는 1개
        assertNull(QuickGroups.planForTags(listOf("A목록", " a목록 "), emptyList(), "g"))
    }

    @Test
    fun planForTags_existingGroupNameGetsSuffix() {
        val existing = listOf(TagGroup("g-old", "A목록 · C목록", listOf("A목록", "C목록")))
        val g = QuickGroups.planForTags(listOf("A목록", "C목록"), existing, "g-2")
        assertEquals("A목록 · C목록 (2)", g!!.name)
        assertEquals("g-2", g.id)
    }

    // ---------- 메모 카드 묶기 : 태그가 있는 메모 ----------

    @Test
    fun planForMemos_twoTaggedMemos_createsGroupFromTagsWithoutChangingMemos() {
        val a = memo("m-a", listOf("A목록"))
        val c = memo("m-c", listOf("C목록"))
        val plan = QuickGroups.planForMemos(
            selected = listOf(a, c), allMemos = listOf(a, c), existingGroups = emptyList(),
            quickUnlocked = false, defaultNameFormat = fmtKo, newId = "g-ac"
        )
        assertNotNull(plan)
        assertEquals("A목록 · C목록", plan!!.group.name)
        assertEquals(listOf("A목록", "C목록"), plan.group.tags)
        assertNull(plan.appliedTag)
        assertEquals(listOf(a, c), plan.updatedMemos)
    }

    @Test
    fun planForMemos_moreThanTwoVisibleTagsUsesPlusCountName() {
        val a = memo("m-a", listOf("A목록", "공통"))
        val c = memo("m-c", listOf("C목록", "공통"))
        val plan = QuickGroups.planForMemos(
            listOf(a, c), listOf(a, c), emptyList(), false, fmtKo, "g-3"
        )!!
        assertEquals("A목록 · 공통 +1", plan.group.name)
        assertEquals(listOf("A목록", "공통", "C목록"), plan.group.tags)
        assertNull(plan.appliedTag)
    }

    // ---------- 메모 카드 묶기 : 태그가 없는 메모 ----------

    @Test
    fun planForMemos_twoUntaggedMemos_createsNumberedTagAndGroup() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val plan = QuickGroups.planForMemos(
            listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtKo, "g-1"
        )!!
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("묶음 1"), plan.group.tags)
        assertEquals("묶음 1", plan.appliedTag)
        assertEquals(2, plan.updatedMemos.size)
        assertEquals(listOf("묶음 1"), plan.updatedMemos[0].tags)
        assertEquals(listOf("묶음 1"), plan.updatedMemos[1].tags)
        // 태그 외의 모든 필드는 그대로다
        assertEquals(m1.copy(tags = listOf("묶음 1")), plan.updatedMemos[0])
        assertEquals(m2.copy(tags = listOf("묶음 1")), plan.updatedMemos[1])
    }

    @Test
    fun planForMemos_numberingSkipsExistingGroupNamesAndVisibleTags() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val other = memo("m-other", listOf("묶음 2"))
        val existing = listOf(TagGroup("g-old", "묶음 1", listOf("묶음 1")))
        val plan = QuickGroups.planForMemos(
            listOf(m1, m2), listOf(m1, m2, other), existing, false, fmtKo, "g-new"
        )!!
        // 묶음 1 = 기존 그룹 이름, 묶음 2 = 다른 메모의 태그 → 다음은 묶음 3
        assertEquals("묶음 3", plan.appliedTag)
        assertEquals("묶음 3", plan.group.name)
        assertEquals(listOf("묶음 3"), plan.group.tags)
    }

    @Test
    fun planForMemos_secondBundleContinuesNumbering() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val first = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtKo, "g-1")!!
        val m3 = memo("m-3", emptyList())
        val m4 = memo("m-4", emptyList())
        val all = listOf(first.updatedMemos[0], first.updatedMemos[1], m3, m4)
        val second = QuickGroups.planForMemos(
            listOf(m3, m4), all, listOf(first.group), false, fmtKo, "g-2"
        )!!
        assertEquals("묶음 2", second.group.name)
        assertEquals("묶음 2", second.appliedTag)
    }

    @Test
    fun planForMemos_englishAndJapaneseDefaultNames() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val en = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtEn, "g-en")!!
        assertEquals("Group 1", en.group.name)
        assertEquals("Group 1", en.appliedTag)
        val ja = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtJa, "g-ja")!!
        assertEquals("グループ1", ja.group.name)
        assertEquals("グループ1", ja.appliedTag)
    }

    @Test
    fun planForMemos_mixedTaggedAndUntagged_fallsBackToGenericTagForAll() {
        val tagged = memo("m-a", listOf("A목록"))
        val untagged = memo("m-u", emptyList())
        val plan = QuickGroups.planForMemos(
            listOf(tagged, untagged), listOf(tagged, untagged), emptyList(), false, fmtKo, "g-x"
        )!!
        // 일부에 태그가 없으면 모든 선택 메모가 새 그룹에 들어가도록 기본 태그를 모두에게 붙인다
        assertEquals("묶음 1", plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("A목록", "묶음 1"), plan.updatedMemos[0].tags)
        assertEquals(listOf("묶음 1"), plan.updatedMemos[1].tags)
    }

    @Test
    fun planForMemos_singleSharedTag_fallsBackToGenericTagWithoutDuplicatingTag() {
        val m1 = memo("m-1", listOf("공통"))
        val m2 = memo("m-2", listOf("공통"))
        val plan = QuickGroups.planForMemos(
            listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtKo, "g-1"
        )!!
        assertEquals("묶음 1", plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("묶음 1"), plan.group.tags)
        assertEquals(listOf("공통", "묶음 1"), plan.updatedMemos[0].tags)
        assertEquals(listOf("공통", "묶음 1"), plan.updatedMemos[1].tags)
    }

    @Test
    fun planForMemos_lessThanTwoOrDuplicateSelectionReturnsNull() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", listOf("A목록", "B목록"))
        assertNull(QuickGroups.planForMemos(emptyList(), listOf(m1, m2), emptyList(), false, fmtKo, "g"))
        assertNull(QuickGroups.planForMemos(listOf(m1), listOf(m1, m2), emptyList(), false, fmtKo, "g"))
        // 같은 메모를 두 번 넣어도 1개로 센다
        assertNull(QuickGroups.planForMemos(listOf(m1, m1), listOf(m1, m2), emptyList(), false, fmtKo, "g"))
    }

    // ---------- 개인정보 보호 : 잠긴 메모의 숨은 태그 ----------

    @Test
    fun planForMemos_lockedMemosWhileLocked_neverLeakHiddenTagNames() {
        val secretA = memo("m-s1", listOf("비밀태그", "A목록"), isSecret = true)
        val secretB = memo("m-s2", listOf("C목록"), isSecret = true)
        val lockedC = memo("m-l1", listOf("숨은태그", "C목록"), lockHash = "aGFzaA")
        val lockedD = memo("m-l2", listOf("A목록"), lockHash = "aGFzaA")
        val all = listOf(secretA, secretB, lockedC, lockedD)

        val plan = QuickGroups.planForMemos(all, all, emptyList(), quickUnlocked = false, defaultNameFormat = fmtKo, newId = "g")!!
        // 잠긴 메모의 태그(비밀태그·A목록·C목록·숨은태그)는 하나도 이름·그룹 태그에 나오면 안 된다
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("묶음 1"), plan.group.tags)
        assertEquals("묶음 1", plan.appliedTag)
        for (leak in listOf("비밀태그", "숨은태그", "A목록", "C목록")) {
            assertFalse(plan.group.name.contains(leak))
            assertFalse(plan.group.tags.any { it.contains(leak) })
        }
        // 태그는 조용히 붙지만 기존 태그·잠금 필드는 그대로다
        assertEquals(listOf("비밀태그", "A목록", "묶음 1"), plan.updatedMemos[0].tags)
        assertTrue(plan.updatedMemos[0].isSecret)
        assertEquals("aGFzaA", plan.updatedMemos[2].lockHash)
        assertEquals(120_000, plan.updatedMemos[2].lockIterations)
    }

    @Test
    fun planForMemos_lockedMemosWhileQuickUnlocked_canUseTheirTags() {
        val secretA = memo("m-s1", listOf("A목록"), isSecret = true)
        val lockedB = memo("m-l1", listOf("C목록"), lockHash = "aGFzaA")
        val plan = QuickGroups.planForMemos(
            listOf(secretA, lockedB), listOf(secretA, lockedB), emptyList(),
            quickUnlocked = true, defaultNameFormat = fmtKo, newId = "g"
        )!!
        assertEquals("A목록 · C목록", plan.group.name)
        assertEquals(listOf("A목록", "C목록"), plan.group.tags)
        assertNull(plan.appliedTag)
    }

    @Test
    fun planForMemos_mixedLockedAndVisibleTagged_doesNotLeakAndTagsEveryoneGenerically() {
        val visible = memo("m-a", listOf("A목록", "C목록"))
        val locked = memo("m-l", listOf("비밀태그", "D목록"), lockHash = "aGFzaA")
        val plan = QuickGroups.planForMemos(
            listOf(visible, locked), listOf(visible, locked), emptyList(), false, fmtKo, "g"
        )!!
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("묶음 1"), plan.group.tags)
        assertEquals(listOf("A목록", "C목록", "묶음 1"), plan.updatedMemos[0].tags)
        assertEquals(listOf("비밀태그", "D목록", "묶음 1"), plan.updatedMemos[1].tags)
        assertFalse(plan.group.name.contains("비밀태그"))
    }

    @Test
    fun planForMemos_hiddenLockedTagDoesNotAffectNumbering() {
        // 잠긴 메모에만 있는 '묶음 1' 태그는 보이지 않으므로 번호 충돌로 세지 않는다 (숨은 이름을 간접적으로 드러내지 않음)
        val locked = memo("m-l", listOf("묶음 1", "숨은태그"), isSecret = true)
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val all = listOf(locked, m1, m2)
        val plan = QuickGroups.planForMemos(listOf(m1, m2), all, emptyList(), false, fmtKo, "g")!!
        assertEquals("묶음 1", plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
    }

    // ---------- 메모 필드 보존 ----------

    @Test
    fun planForMemos_preservesTitleBodyPinnedPhotosTimestampsAndLock() {
        val photos = listOf(PhotoRef("p1", "a.jpg", "사진 설명"))
        val m1 = memo(
            "m-1", emptyList(), title = "제목 1", body = "본문 1", pinned = true,
            photos = photos, updatedAt = 1_800_000_000_000L
        )
        val m2 = memo("m-2", emptyList(), title = "제목 2", body = "본문 2", isSecret = true)
        val plan = QuickGroups.planForMemos(
            listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtKo, "g"
        )!!
        val u1 = plan.updatedMemos[0]
        val u2 = plan.updatedMemos[1]
        assertEquals("제목 1", u1.title)
        assertEquals("본문 1", u1.body)
        assertTrue(u1.pinned)
        assertEquals(photos, u1.photos)
        assertEquals(1_800_000_000_000L, u1.updatedAt)
        assertEquals(1_600_000_000_000L, u1.createdAt)
        assertEquals("제목 2", u2.title)
        assertTrue(u2.isSecret)
        assertEquals("m-1", u1.id)
        assertEquals("m-2", u2.id)
    }

    // ---------- addTag ----------

    @Test
    fun addTag_dedupesCaseInsensitively() {
        val m = memo("m", listOf("A목록"))
        val same = QuickGroups.addTag(m, " #a목록 ")
        assertEquals(m, same)
        val added = QuickGroups.addTag(m, "묶음 1")
        assertEquals(listOf("A목록", "묶음 1"), added.tags)
    }

    @Test
    fun addTag_keepsTagLimit() {
        val many = (1..TagGroups.MAX_TAGS).map { "태그$it" }
        val m = memo("m", many)
        val out = QuickGroups.addTag(m, "새태그")
        assertEquals(TagGroups.MAX_TAGS, out.tags.size)
        assertEquals(m, out)
        assertEquals(m, QuickGroups.addTag(m, "   "))
    }

    // ---------- 결과 그룹은 그대로 필터에 쓸 수 있다 ----------

    @Test
    fun bundleResult_worksWithExistingGroupFilter_andSkipsDuplicateName() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val first = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtKo, "g-1")!!
        // 첫 번째 묶음의 그룹(태그 묶음 1)으로 필터하면 두 메모가 모두 나온다
        val filtered = TagGroups.filter(
            first.updatedMemos, activeTag = null, activeGroup = first.group, query = "", quickUnlocked = false
        )
        assertEquals(listOf("m-1", "m-2"), filtered.map { it.id })

        // 같은 이름의 그룹이 이미 있으면 두 번째 태그 묶기는 ` (2)` 가 붙는다
        val g2 = QuickGroups.planForTags(
            listOf("A목록", "C목록"),
            listOf(TagGroup("g-x", "A목록 · C목록", listOf("A목록", "C목록"))),
            "g-y"
        )!!
        assertEquals("A목록 · C목록 (2)", g2.name)
    }

    // ---------- v1.4.1: '+ 그룹' · '+ 새 그룹' 진입 시 빠른 선택 모드 ----------

    @Test
    fun defaultPickMode_prefersTagsWhenTwoOrMoreVisible() {
        assertEquals(QuickPickMode.TAGS, QuickGroups.defaultPickMode(2, 0))
        assertEquals(QuickPickMode.TAGS, QuickGroups.defaultPickMode(5, 12))
    }

    @Test
    fun defaultPickMode_fallsBackToMemosWhenFewerThanTwoTags() {
        assertEquals(QuickPickMode.MEMOS, QuickGroups.defaultPickMode(0, 2))
        assertEquals(QuickPickMode.MEMOS, QuickGroups.defaultPickMode(1, 3))
    }

    @Test
    fun defaultPickMode_singleItemStillOpensItsMode() {
        assertEquals(QuickPickMode.TAGS, QuickGroups.defaultPickMode(1, 0))
        assertEquals(QuickPickMode.MEMOS, QuickGroups.defaultPickMode(0, 1))
    }

    @Test
    fun defaultPickMode_nothingToPick() {
        assertEquals(QuickPickMode.NONE, QuickGroups.defaultPickMode(0, 0))
    }

    // ---------- v1.4.2: 묶은 뒤 결과가 바로 보이게 하는 수정 ----------

    @Test
    fun shouldActivateGroupFilter_normalMemosShowInNewGroup() {
        val m1 = memo("n-1")
        val m2 = memo("n-2")
        val other = memo("n-3")
        assertTrue(QuickGroups.shouldActivateGroupFilter(listOf(m1, m2), quickUnlocked = false))
        // 실제로 새 그룹 필터를 켰을 때 두 메모가 모두 보인다
        val plan = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2, other), emptyList(), false, fmtKo, "g-n")!!
        val all = plan.updatedMemos + other
        val shown = TagGroups.filter(all, null, plan.group, "", false, listOf(plan.group))
        assertEquals(listOf("n-1", "n-2"), shown.map { it.id })
        // 폴더 동작(v1.4.3): 묶은 두 메모는 '전체'에서 빠지고, 묶지 않은 n-3 만 '전체'에 남는다
        val root = TagGroups.filter(all, null, null, "", false, listOf(plan.group))
        assertEquals(listOf("n-3"), root.map { it.id })
    }

    @Test
    fun shouldActivateGroupFilter_lockedMemosAlsoActivateAndShowInNewGroup() {
        // v1.4.3: 그룹 필터가 잠긴 메모도 제목·🔒로 보여 주므로 잠긴 메모만 묶어도 새 그룹 필터를 켠다
        val secret = memo("s-1", isSecret = true)
        val locked = memo("l-1", lockHash = "aGFzaA")
        assertTrue(QuickGroups.shouldActivateGroupFilter(listOf(secret, locked), quickUnlocked = false))
        val plan = QuickGroups.planForMemos(listOf(secret, locked), listOf(secret, locked), emptyList(), false, fmtKo, "g-l")!!
        assertEquals("묶음 1", plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("묶음 1"), plan.group.tags)
        assertEquals(2, plan.updatedMemos.size)
        assertTrue(plan.updatedMemos.all { it.isLocked })
        assertTrue(plan.updatedMemos.all { it.tags.contains("묶음 1") })
        // 빠른 확인 전에도 새 그룹 필터에 두 메모가 보인다 (카드에는 제목·🔒·날짜만)
        assertEquals(
            listOf("s-1", "l-1"),
            TagGroups.filter(plan.updatedMemos, null, plan.group, "", false).map { it.id }
        )
        // 폴더 동작: 그룹에 든 두 메모는 '전체' 목록에서 빠진다
        assertTrue(TagGroups.filter(plan.updatedMemos, null, null, "", false, listOf(plan.group)).isEmpty())
        // 빠른 확인(10분) 중에도 그룹 필터에 보인다
        assertEquals(2, TagGroups.filter(plan.updatedMemos, null, plan.group, "", true).size)
    }

    @Test
    fun shouldActivateGroupFilter_needsTwoDistinctMemos() {
        val m = memo("n-1")
        assertFalse(QuickGroups.shouldActivateGroupFilter(emptyList(), quickUnlocked = false))
        assertFalse(QuickGroups.shouldActivateGroupFilter(listOf(m), quickUnlocked = false))
        // 같은 메모를 두 번 넣어도 1개로 센다
        assertFalse(QuickGroups.shouldActivateGroupFilter(listOf(m, m), quickUnlocked = false))
        assertTrue(QuickGroups.shouldActivateGroupFilter(listOf(m, memo("n-2")), quickUnlocked = false))
    }

    @Test
    fun shouldActivateGroupFilter_mixedSelectionActivates() {
        val normal = memo("n-1")
        val locked = memo("l-1", isSecret = true)
        assertTrue(QuickGroups.shouldActivateGroupFilter(listOf(normal, locked), quickUnlocked = false))
    }

    @Test
    fun prependGroup_newGroupComesFirstAndKeepsOtherOrder() {
        val g1 = TagGroup("g-1", "기존 1", listOf("A"))
        val g2 = TagGroup("g-2", "기존 2", listOf("B"))
        val newGroup = TagGroup("g-new", "새 그룹", listOf("C"))
        val out = QuickGroups.prependGroup(listOf(g1, g2), newGroup)
        assertEquals(listOf("g-new", "g-1", "g-2"), out.map { it.id })
        // 같은 ID 가 이미 있으면 중복되지 않고 맨 앞으로 온다
        val replaced = TagGroup("g-2", "바뀐 이름", listOf("B", "C"))
        val out2 = QuickGroups.prependGroup(listOf(g1, g2), replaced)
        assertEquals(listOf("g-2", "g-1"), out2.map { it.id })
        assertEquals("바뀐 이름", out2[0].name)
    }

    // ---------- v1.4.4: 기존 그룹에 추가 ----------

    @Test
    fun canAddToExistingGroup_needsOneSelectedAndOneGroup() {
        assertFalse(QuickGroups.canAddToExistingGroup(0, 1))
        assertFalse(QuickGroups.canAddToExistingGroup(1, 0))
        assertFalse(QuickGroups.canAddToExistingGroup(0, 0))
        // 기존 그룹에 추가는 1개부터 된다 (새 그룹 묶기 canBundle 은 계속 2개부터)
        assertTrue(QuickGroups.canAddToExistingGroup(1, 1))
        assertTrue(QuickGroups.canAddToExistingGroup(3, 2))
        assertFalse(QuickGroups.canBundle(1))
    }

    @Test
    fun candidatesForGroup_excludesMemosAlreadyInGroupAndSortsUngroupedFirst() {
        val target = TagGroup("g-target", "대상", listOf("A목록"))
        val other = TagGroup("g-other", "다른", listOf("B목록"))
        val inTarget = memo("m-target", listOf("A목록"))
        val inTargetCase = memo("m-target-case", listOf(" a목록 ")) // 대소문자·공백 무시하고 이미 이 그룹
        val otherGroupMemo = memo("m-other", listOf("B목록"), updatedAt = 5_000L)
        val ungroupedRecent = memo("m-u1", emptyList(), updatedAt = 4_000L)
        val ungroupedOld = memo("m-u2", emptyList(), updatedAt = 1_000L)
        val ungroupedPinned = memo("m-up", emptyList(), pinned = true, updatedAt = 10L)
        val all = listOf(inTarget, inTargetCase, otherGroupMemo, ungroupedOld, ungroupedRecent, ungroupedPinned)

        val out = QuickGroups.candidatesForGroup(all, target, listOf(target, other))
        // 이미 그룹에 있는 메모는 빠지고, 그룹 없는 메모(고정 → 최근순)가 먼저, 다른 그룹 메모가 뒤에
        assertEquals(listOf("m-up", "m-u1", "m-u2", "m-other"), out.map { it.id })
    }

    @Test
    fun candidatesForGroup_includesLockedAndSecretMemos() {
        val target = TagGroup("g-target", "대상", listOf("A목록"))
        val secret = memo("s-1", listOf("숨은태그"), isSecret = true)
        val locked = memo("l-1", listOf("숨은태그2"), lockHash = "aGFzaA")
        val out = QuickGroups.candidatesForGroup(listOf(secret, locked), target, listOf(target))
        assertEquals(listOf("s-1", "l-1"), out.map { it.id })
    }

    @Test
    fun addMemosToGroup_attachesPrimaryTagWithoutRemovingExistingTags() {
        val group = TagGroup("g-1", "업무", listOf("A목록", "B목록"))
        val m1 = memo("m-1", listOf("C목록"))
        val m2 = memo("m-2", emptyList())
        val plan = QuickGroups.addMemosToGroup(listOf(m1, m2), group)
        assertEquals("A목록", plan.tag)
        assertEquals(listOf("C목록", "A목록"), plan.updatedMemos[0].tags)
        assertEquals(listOf("A목록"), plan.updatedMemos[1].tags)
        // 태그 외의 모든 필드는 그대로
        assertEquals(m1.copy(tags = listOf("C목록", "A목록")), plan.updatedMemos[0])
        assertEquals(m2.copy(tags = listOf("A목록")), plan.updatedMemos[1])
    }

    @Test
    fun addMemosToGroup_dedupesSelectionAndExistingTagCaseInsensitively() {
        val group = TagGroup("g-1", "업무", listOf("A목록"))
        val already = memo("m-1", listOf("a목록"))
        val m2 = memo("m-2", emptyList())
        val plan = QuickGroups.addMemosToGroup(listOf(already, already, m2), group)
        assertEquals(2, plan.updatedMemos.size)
        // 이미 같은 태그(대소문자 무시)가 있으면 그대로
        assertEquals(already, plan.updatedMemos[0])
        assertEquals(listOf("A목록"), plan.updatedMemos[1].tags)
    }

    @Test
    fun addMemosToGroup_preservesLockStateAndIsSecretForLockedMemos() {
        val group = TagGroup("g-1", "업무", listOf("A목록", "B목록"))
        val secret = memo("m-s", listOf("비밀태그"), isSecret = true, lockHash = "c2VjcmV0")
        val locked = memo("m-l", listOf("기존"), lockHash = "aGFzaA")
        val plain = memo("m-p", emptyList(), pinned = true, photos = listOf(PhotoRef("p1", "a.jpg", "설명")))
        val plan = QuickGroups.addMemosToGroup(listOf(secret, locked, plain), group)
        val uSecret = plan.updatedMemos[0]
        val uLocked = plan.updatedMemos[1]
        val uPlain = plan.updatedMemos[2]
        assertEquals(listOf("비밀태그", "A목록"), uSecret.tags)
        assertTrue(uSecret.isSecret)
        assertTrue(uSecret.hasIndividualLock)
        assertEquals("c2VjcmV0", uSecret.lockHash)
        assertEquals(secret.lockSalt, uSecret.lockSalt)
        assertEquals(secret.lockIterations, uSecret.lockIterations)
        assertEquals(secret.lockHint, uSecret.lockHint)
        assertEquals(secret.lockDigits, uSecret.lockDigits)
        assertEquals(listOf("기존", "A목록"), uLocked.tags)
        assertTrue(uLocked.hasIndividualLock)
        assertTrue(uLocked.isLocked)
        assertFalse(uLocked.isSecret)
        assertEquals("aGFzaA", uLocked.lockHash)
        assertTrue(uPlain.pinned)
        assertEquals(listOf(PhotoRef("p1", "a.jpg", "설명")), uPlain.photos)
        // 잠금 필드를 뺀 나머지는 원본과 같다
        assertEquals(secret.copy(tags = listOf("비밀태그", "A목록")), uSecret)
        assertEquals(locked.copy(tags = listOf("기존", "A목록")), uLocked)
    }

    @Test
    fun addMemosToGroup_fallsBackToNormalizedGroupNameWhenGroupHasNoTags() {
        val emptyTags = TagGroup("g-e", "  #임시 폴더 ", emptyList())
        assertEquals("임시 폴더", TagGroups.primaryTag(emptyTags))
        val plan = QuickGroups.addMemosToGroup(listOf(memo("m-1", emptyList())), emptyTags)
        assertEquals("임시 폴더", plan.tag)
        assertEquals(listOf("임시 폴더"), plan.updatedMemos[0].tags)
        // 태그가 없던 그룹은 ensurePrimaryTag 로 대표 태그를 그룹 자신에도 넣어 준다
        val fixed = TagGroups.ensurePrimaryTag(emptyTags)
        assertEquals(listOf("임시 폴더"), fixed.tags)
        assertEquals(listOf("m-1"), TagGroups.filter(plan.updatedMemos, null, fixed, "", false, listOf(fixed)).map { it.id })
    }

    @Test
    fun addMemosToGroup_addedMemosLeaveRootAndAppearInsideTargetGroupImmediately() {
        val target = TagGroup("g-target", "대상", listOf("A목록"))
        val other = TagGroup("g-other", "다른", listOf("B목록"))
        val stayRoot = memo("m-root", emptyList(), updatedAt = 1_000L)
        val plain = memo("m-1", emptyList(), updatedAt = 2_000L)
        val secret = memo("m-s", listOf("비밀태그"), isSecret = true)
        val inOther = memo("m-o", listOf("B목록"))
        val all = listOf(stayRoot, plain, secret, inOther)
        val groups = listOf(target, other)

        // 넣기 전 '전체': 그룹에 없는 세 메모만 보인다 (inOther 는 이미 다른 그룹에 들어 있어 '전체'에서 빠져 있다)
        assertEquals(listOf("m-root", "m-1", "m-s"), TagGroups.filter(all, null, null, "", false, groups).map { it.id })

        val plan = QuickGroups.addMemosToGroup(listOf(plain, secret, inOther), target)
        val after = all.map { m -> plan.updatedMemos.firstOrNull { it.id == m.id } ?: m }

        // 넣은 뒤 '전체': 넣은 메모는 사라지고(남은 건 m-root 뿐), 대상 그룹 안에 바로 보인다 (잠긴 메모도 포함)
        assertEquals(listOf("m-root"), TagGroups.filter(after, null, null, "", false, groups).map { it.id })
        assertEquals(
            listOf("m-1", "m-s", "m-o"),
            TagGroups.filter(after, null, target, "", false, groups).map { it.id }
        )
        // 다른 그룹에 있던 메모는 기존 태그를 지우지 않아 두 그룹에 동시에 들어 있다
        assertEquals(listOf("m-o"), TagGroups.filter(after, null, other, "", false, groups).map { it.id })
        assertEquals(listOf("B목록", "A목록"), after.first { it.id == "m-o" }.tags)
        // 잠긴 메모는 잠금 상태 그대로, 검색으로는 제목으로만 찾힌다
        assertTrue(after.first { it.id == "m-s" }.isSecret)
        assertEquals(listOf("m-s"), TagGroups.filter(after, null, null, "m-s", false, groups).map { it.id })
    }

    @Test
    fun addTagsToGroup_mergesIntoChosenGroupOnlyAndKeepsMultiGroupMembership() {
        val g1 = TagGroup("g-1", "중요", listOf("A목록", "C목록"))
        val g2 = TagGroup("g-2", "업무", listOf("A목록"))
        val next = QuickGroups.addTagsToGroup(listOf(g1, g2), "g-1", listOf("B목록", " b목록 ", "#C목록", ""))
        assertEquals(listOf("A목록", "C목록", "B목록"), next[0].tags)
        // 다른 그룹은 그대로 (한 카테고리가 여러 그룹에 동시에 들어갈 수 있다)
        assertEquals(g2, next[1])
        // g-1 에 새로 들어간 B목록으로 다른 그룹(g-2)의 메모도 g-1 안에 보이게 된다
        val memoB = memo("m-b", listOf("B목록"))
        assertEquals(1, QuickGroups.countMemosInGroup(listOf(memoB), next[0]))
        assertEquals(0, QuickGroups.countMemosInGroup(listOf(memoB), next[1]))
        // 없는 그룹 ID 를 주면 아무것도 바뀌지 않는다
        assertEquals(listOf(g1, g2), QuickGroups.addTagsToGroup(listOf(g1, g2), "g-none", listOf("X")))
    }

    @Test
    fun countMemosInGroup_countsLockedAndSecretToo() {
        val g = TagGroup("g-1", "업무", listOf("A목록"))
        val a = memo("m-1", listOf("A목록"))
        val secret = memo("m-s", listOf("A목록", "숨은"), isSecret = true)
        val other = memo("m-2", listOf("B목록"))
        assertEquals(2, QuickGroups.countMemosInGroup(listOf(a, secret, other), g))
    }
}
