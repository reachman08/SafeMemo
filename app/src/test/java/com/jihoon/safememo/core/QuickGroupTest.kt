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
        // v1.5.6: 태그를 복사하지 않고 고른 메모 ID 만으로 그룹을 만든다
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-a", "m-c"), plan.group.memoIds)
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
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-a", "m-c"), plan.group.memoIds)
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
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-1", "m-2"), plan.group.memoIds)
        assertNull(plan.appliedTag)
        assertEquals(2, plan.updatedMemos.size)
        // v1.5.6: 메모에 새 태그를 붙이지 않는다 — 모든 필드가 원본 그대로다
        assertEquals(m1, plan.updatedMemos[0])
        assertEquals(m2, plan.updatedMemos[1])
        assertEquals(emptyList<String>(), plan.updatedMemos[0].tags)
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
        assertNull(plan.appliedTag)
        assertEquals("묶음 3", plan.group.name)
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-1", "m-2"), plan.group.memoIds)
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
        assertNull(second.appliedTag)
        assertEquals(listOf("m-3", "m-4"), second.group.memoIds)
    }

    @Test
    fun planForMemos_englishAndJapaneseDefaultNames() {
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val en = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtEn, "g-en")!!
        assertEquals("Group 1", en.group.name)
        assertNull(en.appliedTag)
        assertEquals(listOf("m-1", "m-2"), en.group.memoIds)
        val ja = QuickGroups.planForMemos(listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtJa, "g-ja")!!
        assertEquals("グループ1", ja.group.name)
        assertNull(ja.appliedTag)
        assertEquals(listOf("m-1", "m-2"), ja.group.memoIds)
    }

    @Test
    fun planForMemos_mixedTaggedAndUntagged_fallsBackToGenericTagForAll() {
        val tagged = memo("m-a", listOf("A목록"))
        val untagged = memo("m-u", emptyList())
        val plan = QuickGroups.planForMemos(
            listOf(tagged, untagged), listOf(tagged, untagged), emptyList(), false, fmtKo, "g-x"
        )!!
        // 일부에 태그가 없어도 이름만 기본 이름을 쓰고, 메모는 그대로 둔 채 ID 목록으로 그룹을 만든다
        assertNull(plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-a", "m-u"), plan.group.memoIds)
        assertEquals(listOf("A목록"), plan.updatedMemos[0].tags)
        assertEquals(emptyList<String>(), plan.updatedMemos[1].tags)
    }

    @Test
    fun planForMemos_singleSharedTag_fallsBackToGenericTagWithoutDuplicatingTag() {
        val m1 = memo("m-1", listOf("공통"))
        val m2 = memo("m-2", listOf("공통"))
        val plan = QuickGroups.planForMemos(
            listOf(m1, m2), listOf(m1, m2), emptyList(), false, fmtKo, "g-1"
        )!!
        assertNull(plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-1", "m-2"), plan.group.memoIds)
        assertEquals(listOf("공통"), plan.updatedMemos[0].tags)
        assertEquals(listOf("공통"), plan.updatedMemos[1].tags)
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
        assertEquals(emptyList<String>(), plan.group.tags)
        assertNull(plan.appliedTag)
        for (leak in listOf("비밀태그", "숨은태그", "A목록", "C목록")) {
            assertFalse(plan.group.name.contains(leak))
            assertFalse(plan.group.tags.any { it.contains(leak) })
        }
        // v1.5.6: 메모는 바꾸지 않고 ID 로만 그룹에 넣는다 — 잠금 필드·기존 태그 그대로
        assertEquals(listOf("m-s1", "m-s2", "m-l1", "m-l2"), plan.group.memoIds)
        assertEquals(all, plan.updatedMemos)
        assertEquals(listOf("비밀태그", "A목록"), plan.updatedMemos[0].tags)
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
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-s1", "m-l1"), plan.group.memoIds)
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
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("m-a", "m-l"), plan.group.memoIds)
        assertEquals(listOf("A목록", "C목록"), plan.updatedMemos[0].tags)
        assertEquals(listOf("비밀태그", "D목록"), plan.updatedMemos[1].tags)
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
        assertNull(plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(listOf("m-1", "m-2"), plan.group.memoIds)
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
        assertNull(plan.appliedTag)
        assertEquals("묶음 1", plan.group.name)
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(listOf("s-1", "l-1"), plan.group.memoIds)
        assertEquals(2, plan.updatedMemos.size)
        assertTrue(plan.updatedMemos.all { it.isLocked })
        assertEquals(listOf(secret, locked), plan.updatedMemos)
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
    fun addMemosToGroup_addsMemoIdsWithoutChangingMemoTags() {
        // v1.5.6: 기존 그룹에 넣을 때도 메모 태그를 붙이지 않고 그룹의 memoIds 만 늘린다
        val group = TagGroup("g-1", "업무", listOf("A목록", "B목록"), memoIds = listOf("m-0"))
        val m1 = memo("m-1", listOf("A목록"))
        val m2 = memo("m-2", emptyList())
        val plan = QuickGroups.addMemosToGroup(listOf(m1, m2), group, listOf(m1, m2))
        assertEquals(listOf("m-0", "m-1", "m-2"), plan.group.memoIds)
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(2, plan.addedCount)
        assertEquals(listOf(m1, m2), plan.updatedMemos)
        assertEquals(listOf("A목록"), plan.updatedMemos[0].tags)
        assertEquals(emptyList<String>(), plan.updatedMemos[1].tags)
    }

    @Test
    fun addMemosToGroup_dedupesSelectionAndCountsOnlyNewlyAdded() {
        val group = TagGroup("g-1", "업무", emptyList(), memoIds = listOf("m-1"))
        val already = memo("m-1", listOf("a목록"))
        val m2 = memo("m-2", emptyList())
        val plan = QuickGroups.addMemosToGroup(listOf(already, already, m2), group, listOf(already, m2))
        assertEquals(2, plan.updatedMemos.size)
        assertEquals(listOf("m-1", "m-2"), plan.group.memoIds)
        assertEquals(1, plan.addedCount)
        assertEquals(already, plan.updatedMemos[0])
        assertEquals(m2, plan.updatedMemos[1])
    }

    @Test
    fun addMemosToGroup_preservesLockStateAndIsSecretForLockedMemos() {
        val group = TagGroup("g-1", "업무", emptyList(), memoIds = listOf("m-0"))
        val secret = memo("m-s", listOf("비밀태그"), isSecret = true, lockHash = "c2VjcmV0")
        val locked = memo("m-l", listOf("기존"), lockHash = "aGFzaA")
        val plain = memo("m-p", emptyList(), pinned = true, photos = listOf(PhotoRef("p1", "a.jpg", "설명")))
        val all = listOf(secret, locked, plain)
        val plan = QuickGroups.addMemosToGroup(all, group, all)
        // v1.5.6: 메모 레코드는 하나도 바뀌지 않는다 (태그·잠금 필드 그대로)
        assertEquals(all, plan.updatedMemos)
        assertEquals(listOf("m-0", "m-s", "m-l", "m-p"), plan.group.memoIds)
        assertEquals(3, plan.addedCount)
        val included = TagGroups.filter(all, null, plan.group, "", false, listOf(plan.group)).map { it.id }
        assertEquals(listOf("m-s", "m-l", "m-p"), included)
        val uSecret = plan.updatedMemos[0]
        assertTrue(uSecret.isSecret)
        assertTrue(uSecret.hasIndividualLock)
        assertEquals("c2VjcmV0", uSecret.lockHash)
        assertEquals(secret.lockSalt, uSecret.lockSalt)
        assertEquals(secret.lockIterations, uSecret.lockIterations)
        assertEquals(secret.lockHint, uSecret.lockHint)
        assertEquals(secret.lockDigits, uSecret.lockDigits)
        assertTrue(plan.updatedMemos[1].hasIndividualLock)
        assertTrue(plan.updatedMemos[1].isLocked)
        assertFalse(plan.updatedMemos[1].isSecret)
        assertTrue(plan.updatedMemos[2].pinned)
        assertEquals(listOf(PhotoRef("p1", "a.jpg", "설명")), plan.updatedMemos[2].photos)
    }

    @Test
    fun addMemosToGroup_legacyTagGroup_materializesCurrentMemosFirstAndNeverLeaksBySharedTag() {
        // v1.5.6 이전 태그 기반 그룹: 지금 태그가 맞는 메모는 그대로 남고, 새로 넣은 메모만 더해진다
        val legacy = TagGroup("g-legacy", "임시 폴더", listOf("A목록"))
        val a1 = memo("a-1", listOf("A목록"))
        val a2 = memo("a-2", listOf("A목록", "C목록"))
        val b = memo("b-1", listOf("B목록"))
        val newMemo = memo("m-new", emptyList())
        val all = listOf(a1, a2, b, newMemo)
        val plan = QuickGroups.addMemosToGroup(listOf(newMemo), legacy, all)
        assertEquals(listOf("a-1", "a-2", "m-new"), plan.group.memoIds)
        assertEquals(emptyList<String>(), plan.group.tags)
        assertEquals(1, plan.addedCount)
        assertEquals(listOf(a1, a2), plan.group.memoIds.filter { it != "m-new" }.map { it -> all.first { m -> m.id == it } })
        assertFalse(TagGroups.matches(b, plan.group))
        // 새로 넣은 메모가 아니라 b 와 같은 태그(A목록)를 가진 메모가 나중에 생겨도 이 그룹으로 끌려오지 않는다
        assertFalse(TagGroups.matches(memo("late", listOf("A목록")), plan.group))
    }

    @Test
    fun addMemosToGroup_neverPullsUnrelatedMemosSharingATag() {
        // v1.5.6: 태그가 같은 무관한 메모가 다른 그룹에 있어도 add 후 새 그룹에 끌려오지 않는다
        val father = QuickGroups.planForMemos(
            listOf(memo("f-1", listOf("가족")), memo("f-2", listOf("가족"))),
            listOf(memo("f-1", listOf("가족")), memo("f-2", listOf("가족"))),
            emptyList(), false, fmtKo, "g-father"
        )!!.group
        val idpw = memo("idpw-1", listOf("가족")) // 같은 '가족' 태그를 쓰는 다른 메모
        val unrelated = memo("u-1", listOf("기타"))
        val all = listOf(
            memo("f-1", listOf("가족")), memo("f-2", listOf("가족")), idpw, unrelated
        )
        val plan = QuickGroups.addMemosToGroup(listOf(unrelated), father, all)
        val included = TagGroups.filter(all, null, plan.group, "", false, listOf(plan.group)).map { it.id }
        assertEquals(listOf("f-1", "f-2", "u-1"), included)
        assertFalse(included.contains("idpw-1"))
    }

    @Test
    fun addMemosToGroup_addedMemosLeaveRootAndAppearInsideTargetGroupImmediately() {
        // v1.5.6: 대상 그룹은 memoIds 기반, 다른 그룹(other)은 옛 태그 기반 — 넣기만 한 메모들로 격리된다
        val target = TagGroup("g-target", "대상", emptyList(), memoIds = listOf("m-target"))
        val other = TagGroup("g-other", "다른", listOf("B목록"))
        val stayRoot = memo("m-root", emptyList(), updatedAt = 1_000L)
        val targetMemo = memo("m-target", emptyList())
        val plain = memo("m-1", emptyList(), updatedAt = 2_000L)
        val secret = memo("m-s", listOf("비밀태그"), isSecret = true)
        val inOther = memo("m-o", listOf("B목록"))
        val shared = memo("m-shared", listOf("B목록")) // other 에만 있고 target 에는 안 넣은 메모
        val all = listOf(stayRoot, targetMemo, plain, secret, inOther, shared)
        val groups0 = listOf(target, other)

        // 넣기 전 '전체': 그룹에 없는 세 메모만 보인다 (inOther·shared 는 other 에, m-target 은 target 에 들어 있다)
        assertEquals(listOf("m-root", "m-1", "m-s"), TagGroups.filter(all, null, null, "", false, groups0).map { it.id })

        val plan = QuickGroups.addMemosToGroup(listOf(plain, secret, inOther), target, all)
        val groups = listOf(plan.group, other)
        val after = all.map { m -> plan.updatedMemos.firstOrNull { it.id == m.id } ?: m }

        // 넣은 뒤 '전체': 넣은 메모는 사라지고(남은 건 m-root 뿐 — m-shared 는 other 그룹에 들어 있다), target 안에 바로 보인다 (잠긴 메모도 포함)
        assertEquals(listOf("m-root"), TagGroups.filter(after, null, null, "", false, groups).map { it.id })
        assertEquals(
            listOf("m-target", "m-1", "m-s", "m-o"),
            TagGroups.filter(after, null, plan.group, "", false, groups).map { it.id }
        )
        // target 에 넣지 않은 shared 는 태그가 겹쳐도 target 에 섞이지 않고, 다른 그룹(other)은 그대로다
        assertFalse(TagGroups.matches(memo("m-shared", listOf("B목록")), plan.group))
        assertEquals(listOf("m-o", "m-shared"), TagGroups.filter(after, null, other, "", false, groups).map { it.id })
        // 다른 그룹에 있던 메모를 target 에 넣어도 두 그룹에 함께 들어 있고 메모 태그는 바뀌지 않는다
        assertEquals(listOf("B목록"), after.first { it.id == "m-o" }.tags)
        // 잠긴 메모는 잠금 상태 그대로, 검색으로는 제목으로만 찾힌다
        assertTrue(after.first { it.id == "m-s" }.isSecret)
        // (검색은 'm-s' 가 들어간 'm-shared' 제목에도 걸리지만, 잠긴 m-s 는 제목으로만 찾힌다)
        assertEquals(
            listOf("m-s", "m-shared"),
            TagGroups.filter(after, null, null, "m-s", false, groups).map { it.id }
        )
        assertTrue(TagGroups.filter(after, null, null, "비밀태그", false, groups).isEmpty())
    }

    // ---------- v1.5.6: 태그가 겹쳐도 메모 묶음 그룹끼리 섞이지 않는다 (사용자 신고 버그) ----------

    @Test
    fun memoBundledGroups_sharingIdenticalTags_stayStrictlyIsolated() {
        // 사용자 상황: '아버지' 그룹과 'ID & PW' 그룹의 메모들이 같은 태그를 가지고 있던 경우
        val sharedTags = listOf("ID & PW", "계정")
        val father1 = memo("father-1", sharedTags)
        val father2 = memo("father-2", sharedTags)
        val idpw1 = memo("idpw-1", sharedTags)
        val idpw2 = memo("idpw-2", sharedTags)
        val all = listOf(father1, father2, idpw1, idpw2)

        val father = QuickGroups.planForMemos(listOf(father1, father2), all, emptyList(), false, fmtKo, "g-father")!!
        val idpw = QuickGroups.planForMemos(listOf(idpw1, idpw2), all, listOf(father.group), false, fmtKo, "g-idpw")!!
        val groups = listOf(father.group, idpw.group)

        // 각 그룹은 자기 memoIds 의 메모만 보여 준다 — 태그가 완전히 같아도 섞이지 않는다
        assertEquals(
            listOf("father-1", "father-2"),
            TagGroups.filter(all, null, father.group, "", false, groups).map { it.id }
        )
        assertEquals(
            listOf("idpw-1", "idpw-2"),
            TagGroups.filter(all, null, idpw.group, "", false, groups).map { it.id }
        )
        // 두 그룹 모두 태그를 복사하지 않았고, 메모의 태그도 바뀌지 않았다
        assertEquals(emptyList<String>(), father.group.tags)
        assertEquals(emptyList<String>(), idpw.group.tags)
        assertEquals(all, father.updatedMemos + idpw.updatedMemos)
        // '전체'에는 아무것도 새지 않는다 (모두 두 그룹 중 하나에 들어 있음)
        assertTrue(TagGroups.filter(all, null, null, "", false, groups).isEmpty())
        // 그룹에 들어가지 않은 같은 태그의 새 메모도 어느 그룹에도 끌려오지 않는다
        val late = memo("late", sharedTags)
        assertFalse(TagGroups.matches(late, father.group))
        assertFalse(TagGroups.matches(late, idpw.group))
        assertEquals(listOf("late"), TagGroups.filter(all + late, null, null, "", false, groups).map { it.id })
    }

    @Test
    fun groupRemoveAndRename_doNotChangeSavedMemoOrder() {
        // v1.5.6: 그룹에서 빼기·그룹 이름 변경은 메모 순서(MemoOrder)를 건드리지 않는다
        val m1 = memo("m-1", emptyList())
        val m2 = memo("m-2", emptyList())
        val m3 = memo("m-3", emptyList())
        val all = listOf(m1, m2, m3)
        val savedOrder = listOf("m-3", "m-1", "m-2")
        val g = TagGroup("g-1", "아버지", emptyList(), listOf("m-1", "m-2"))
        val afterRemove = QuickGroups.removeMemosFromGroup(g, all, listOf("m-2"))
        val afterRename = TagGroups.withChanges(afterRemove, "새 이름", afterRemove.tags)
        assertEquals(listOf("m-3", "m-1", "m-2"), MemoOrder.applyOrder(all, savedOrder).map { it.id })
        assertEquals(savedOrder, MemoOrder.normalize(savedOrder))
        assertEquals("새 이름", afterRename.name)
        assertEquals(listOf("m-1"), afterRename.memoIds)
        // 그룹이 바뀌어도 저장해 둔 순서 그대로 다시 적용된다
        assertEquals(listOf("m-3", "m-1", "m-2"), MemoOrder.applyOrder(all, savedOrder).map { it.id })
    }

    @Test
    fun memoBundledGroup_secondGroupCreatedLater_doesNotStealFirstGroupMemos() {
        // 나중에 만든 두 번째 그룹이 이전 그룹의 메모를 빼앗아 가지 않는다
        val m1 = memo("m-1", listOf("공통"))
        val m2 = memo("m-2", listOf("공통"))
        val m3 = memo("m-3", listOf("공통"))
        val m4 = memo("m-4", listOf("공통"))
        val all = listOf(m1, m2, m3, m4)
        val g1 = QuickGroups.planForMemos(listOf(m1, m2), all, emptyList(), false, fmtKo, "g-1")!!.group
        val g2 = QuickGroups.planForMemos(listOf(m3, m4), all, listOf(g1), false, fmtKo, "g-2")!!.group
        val groups = listOf(g1, g2)
        assertEquals(listOf("m-1", "m-2"), TagGroups.filter(all, null, g1, "", false, groups).map { it.id })
        assertEquals(listOf("m-3", "m-4"), TagGroups.filter(all, null, g2, "", false, groups).map { it.id })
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
