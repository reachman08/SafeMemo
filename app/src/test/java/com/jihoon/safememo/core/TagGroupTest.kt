package com.jihoon.safememo.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * v1.3.0 카테고리 그룹 단위 테스트
 * - 이름·태그 정규화(앞뒤 공백, '#' 제거, 대소문자 무시 중복 제거, 30자 제한, 빈 이름 거부)
 * - 한 카테고리가 여러 그룹에 들어갈 수 있음
 * - 그룹 필터 = 그룹의 어떤 태그든 하나라도 있는 메모 (OR)
 * - 잠긴 메모(비밀 메모·개별 비밀번호)의 태그는 빠른 확인(10분) 중이 아니면 필터로 드러나지 않음
 * - 그룹 삭제는 그룹만 지우고 메모·태그는 그대로
 * - 백업/복원(ArchiveCodec v1.3.0 + BackupCrypto) 왕복 및 옛 백업(v1.0~v1.2) 하위 호환
 */
class TagGroupTest {

    private fun memo(
        id: String,
        tags: List<String>,
        title: String = "메모 $id",
        body: String = "본문 $id",
        isSecret: Boolean = false,
        lockHash: String? = null
    ) = MemoRecord(
        id = id, title = title, body = body, tags = tags, pinned = false, isSecret = isSecret,
        createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_000_000L, photos = emptyList(),
        lockSalt = if (lockHash != null) "c2FsdA" else null,
        lockHash = lockHash,
        lockIterations = if (lockHash != null) 1_000 else 0
    )

    private val memoA = memo("m-a", listOf("A목록", "공통"))
    private val memoB = memo("m-b", listOf("B목록"))
    private val memoC = memo("m-c", listOf("C목록", "공통"))
    private val memoD = memo("m-d", listOf("D목록"))
    private val secretAC = memo("m-s", listOf("A목록", "C목록", "비밀태그"), title = "비밀 제목", isSecret = true)
    private val lockedAC = memo("m-l", listOf("A목록", "C목록"), title = "잠긴 제목", lockHash = "aGFzaA")

    private val groupAC = TagGroup("group-ac", "중요", listOf("A목록", "C목록"))

    // ---------- 정규화 ----------

    @Test
    fun normalizeTag_trimsStripsHashAndLimitsTo30Chars() {
        assertEquals("A목록", TagGroups.normalizeTag("  #A목록  "))
        assertEquals("A목록", TagGroups.normalizeTag("## A목록 "))
        assertEquals("", TagGroups.normalizeTag("   "))
        assertEquals("", TagGroups.normalizeTag("#"))
        assertEquals("가".repeat(30), TagGroups.normalizeTag("  " + "가".repeat(40)))
    }

    @Test
    fun normalizeTags_dedupesCaseInsensitivelyKeepingFirstSpellingAndOrder() {
        val out = TagGroups.normalizeTags(listOf(" A목록 ", "a목록", "#C목록", "", "c목록 ", "B목록"))
        assertEquals(listOf("A목록", "C목록", "B목록"), out)
    }

    @Test
    fun normalizeTags_capsAtMaxTags() {
        val many = (1..(TagGroups.MAX_TAGS + 15)).map { "tag$it" }
        assertEquals(TagGroups.MAX_TAGS, TagGroups.normalizeTags(many).size)
    }

    @Test
    fun create_rejectsEmptyOrBlankName() {
        assertThrows(IllegalArgumentException::class.java) { TagGroups.create("", listOf("A목록"), "g1") }
        assertThrows(IllegalArgumentException::class.java) { TagGroups.create("   ", listOf("A목록"), "g1") }
    }

    @Test
    fun create_normalizesNameAndTags() {
        val g = TagGroups.create("  업무·가정  ", listOf(" #A목록", "a목록", "C목록 ", ""), "g-1")
        assertEquals("g-1", g.id)
        assertEquals("업무·가정", g.name)
        assertEquals(listOf("A목록", "C목록"), g.tags)
    }

    @Test
    fun withChanges_editsNameAndTagsAndRejectsBlankName() {
        val edited = TagGroups.withChanges(groupAC, " 새 이름 ", listOf("B목록", "#b목록", "D목록"))
        assertEquals(groupAC.id, edited.id)
        assertEquals("새 이름", edited.name)
        assertEquals(listOf("B목록", "D목록"), edited.tags)
        assertThrows(IllegalArgumentException::class.java) { TagGroups.withChanges(groupAC, "  ", listOf("A목록")) }
    }

    @Test
    fun normalizeAll_dropsBlankNamesBadIdsAndDuplicateIds() {
        val groups = listOf(
            TagGroup("g1", "  첫 그룹 ", listOf(" #A목록 ", "a목록")),
            TagGroup("g2", "   ", listOf("A목록")),
            TagGroup("bad/id", "나쁜 ID", listOf("A목록")),
            TagGroup("g1", "중복 ID", listOf("C목록")),
            TagGroup("g3", "둘째", listOf("C목록"))
        )
        val out = TagGroups.normalizeAll(groups)
        assertEquals(listOf("g1", "g3"), out.map { it.id })
        assertEquals("첫 그룹", out[0].name)
        assertEquals(listOf("A목록"), out[0].tags)
    }

    @Test
    fun isValidId_rules() {
        assertTrue(TagGroups.isValidId("550e8400-e29b-41d4-a716-446655440000"))
        assertTrue(TagGroups.isValidId("group_1"))
        assertFalse(TagGroups.isValidId(""))
        assertFalse(TagGroups.isValidId("a/b"))
        assertFalse(TagGroups.isValidId(".."))
        assertFalse(TagGroups.isValidId("a b"))
        assertFalse(TagGroups.isValidId("가나다"))
        assertFalse(TagGroups.isValidId("a".repeat(65)))
    }

    // ---------- OR 일치 / 여러 그룹 ----------

    @Test
    fun matches_anyTagInGroupIgnoringCaseAndHash() {
        assertTrue(TagGroups.matches(memoA, groupAC))
        assertTrue(TagGroups.matches(memoC, groupAC))
        assertFalse(TagGroups.matches(memoB, groupAC))
        val lowerGroup = TagGroup("g", "소문자", listOf(" a목록 ", "#c목록"))
        assertTrue(TagGroups.matches(memoA, lowerGroup))
        assertTrue(TagGroups.matches(memoC, lowerGroup))
    }

    @Test
    fun containsTag_handlesWhitespaceAndHashAndCase() {
        val g = TagGroup("g", "그룹", listOf("A목록"))
        assertTrue(TagGroups.containsTag(g, " a목록 "))
        assertTrue(TagGroups.containsTag(g, "#A목록"))
        assertFalse(TagGroups.containsTag(g, "A"))
        assertFalse(TagGroups.containsTag(g, ""))
    }

    @Test
    fun aSingleCategoryCanBelongToMultipleGroups() {
        val important = TagGroups.create("중요", listOf("A목록", "C목록"), "g-important")
        val allWork = TagGroups.create("전체업무", listOf("A목록", "B목록", "C목록"), "g-all")
        val groups = listOf(important, allWork)
        assertEquals(2, groups.count { TagGroups.containsTag(it, "A목록") })
        assertEquals(1, groups.count { TagGroups.containsTag(it, "B목록") })
        assertEquals(2, groups.count { TagGroups.containsTag(it, "C목록") })
    }

    // ---------- 필터 ----------

    @Test
    fun filter_groupMatchesAnyTagOr() {
        val memos = listOf(memoA, memoB, memoC, memoD)
        val out = TagGroups.filter(memos, activeTag = null, activeGroup = groupAC, query = "", quickUnlocked = false)
        assertEquals(listOf("m-a", "m-c"), out.map { it.id })
    }

    @Test
    fun filter_singleTagFilterMatchesOnlyThatCategory() {
        val memos = listOf(memoA, memoB, memoC, memoD)
        val out = TagGroups.filter(memos, activeTag = "C목록", activeGroup = null, query = "", quickUnlocked = false)
        assertEquals(listOf("m-c"), out.map { it.id })
    }

    @Test
    fun filter_noFilterReturnsAllVisibleMemos() {
        val memos = listOf(memoA, memoB, memoC, memoD)
        val out = TagGroups.filter(memos, activeTag = null, activeGroup = null, query = "", quickUnlocked = false)
        assertEquals(listOf("m-a", "m-b", "m-c", "m-d"), out.map { it.id })
    }

    @Test
    fun filter_groupIncludesLockedMemosEvenWhenNotQuickUnlocked() {
        // v1.4.3: 그룹(📁) 필터는 잠긴 메모(비밀 메모·개별 비밀번호)도 포함한다 — 카드에는 제목·🔒/🔑·날짜만 보여 준다
        val memos = listOf(memoA, memoB, secretAC, lockedAC)
        val byGroup = TagGroups.filter(memos, null, groupAC, "", quickUnlocked = false)
        assertEquals(listOf("m-a", "m-s", "m-l"), byGroup.map { it.id })
        // 그룹에 포함돼도 잠긴 메모의 잠금 상태는 그대로다 (카드가 본문·사진·태그를 숨기는 근거)
        assertTrue(byGroup.first { it.id == "m-s" }.isLocked)
        assertTrue(byGroup.first { it.id == "m-l" }.isLocked)
        assertFalse(byGroup.first { it.id == "m-a" }.isLocked)
    }

    @Test
    fun filter_tagFilterIncludesLockedMemoOnlyWhenTagIsAlreadyVisible() {
        val memos = listOf(memoA, memoB, secretAC, lockedAC)
        // 'A목록'은 잠기지 않은 memoA 에도 있으므로 이미 보이는 태그 → 같은 태그를 가진 잠긴 메모도 함께 걸린다
        val byTag = TagGroups.filter(memos, "A목록", null, "", quickUnlocked = false)
        assertEquals(listOf("m-a", "m-s", "m-l"), byTag.map { it.id })
        // '비밀태그'는 잠긴 메모에만 있다 → 빠른 확인 전에는 숨은 태그이므로 잠긴 메모가 걸리지 않는다
        val bySecretTag = TagGroups.filter(memos, "비밀태그", null, "", quickUnlocked = false)
        assertTrue(bySecretTag.isEmpty())
    }

    @Test
    fun filter_groupWithSearchQuery_lockedMemoMatchesTitleOnly() {
        val memos = listOf(memoA, secretAC, lockedAC)
        val byTitle = TagGroups.filter(memos, null, groupAC, "잠긴 제목", quickUnlocked = false)
        assertEquals(listOf("m-l"), byTitle.map { it.id })
        // 잠긴 메모는 그룹 안에서도 본문·숨은 태그로 검색되지 않는다
        assertTrue(TagGroups.filter(memos, null, groupAC, "본문 m-s", quickUnlocked = false).isEmpty())
        assertTrue(TagGroups.filter(memos, null, groupAC, "비밀태그", quickUnlocked = false).isEmpty())
    }

    // ---------- v1.4.3: 폴더 동작 — 그룹에 넣은 메모는 '전체' 목록에서 숨김 (사용자 #15219) ----------

    @Test
    fun rootList_hidesMemosInAnyGroup_andShowsOnlyUngroupedMemos() {
        val memos = listOf(memoA, memoB, memoC, memoD)
        val groups = listOf(groupAC) // A목록·C목록
        val root = TagGroups.filter(memos, null, null, "", quickUnlocked = false, allGroups = groups)
        // 그룹에 든 memoA(A목록)·memoC(C목록)는 '전체'에 안 보이고, 안 든 memoB·memoD만 보인다
        assertEquals(listOf("m-b", "m-d"), root.map { it.id })
    }

    @Test
    fun rootList_hidesLockedGroupedMemoToo_andGroupChipShowsAllLockedAndUnlocked() {
        val memos = listOf(memoA, memoB, secretAC, lockedAC)
        val groups = listOf(groupAC)
        val root = TagGroups.filter(memos, null, null, "", quickUnlocked = false, allGroups = groups)
        assertEquals(listOf("m-b"), root.map { it.id })
        // 📁 그룹 칩을 누르면 잠긴 메모까지 모두 보인다 (잠금 상태는 그대로)
        val inGroup = TagGroups.filter(memos, null, groupAC, "", quickUnlocked = false, allGroups = groups)
        assertEquals(listOf("m-a", "m-s", "m-l"), inGroup.map { it.id })
        assertEquals(2, inGroup.count { it.isLocked })
    }

    @Test
    fun rootList_showsGroupedMemosAgainAfterTheirGroupIsDeleted() {
        val memos = listOf(memoA, memoB, memoC, memoD)
        val groups = listOf(groupAC, TagGroup("group-bd", "미팅", listOf("B목록", "D목록")))
        // 모든 메모가 두 그룹 중 하나에 들어가 있으면 '전체'는 비어 있다
        assertTrue(TagGroups.filter(memos, null, null, "", false, groups).isEmpty())
        // '미팅'(B목록·D목록) 그룹을 지워도 메모·태그는 그대로 → 이제 그 그룹에만 있던 memoB·memoD 가 '전체'에 돌아온다
        // (아직 '중요'(A목록·C목록) 그룹에 든 memoA·memoC 는 계속 숨는다)
        val afterDeleteBd = TagGroups.without(groups, "group-bd")
        assertEquals(listOf("m-b", "m-d"), TagGroups.filter(memos, null, null, "", false, afterDeleteBd).map { it.id })
        // '중요' 그룹만 지우면 그 그룹에만 있던 memoA·memoC 가 '전체'로 돌아오고, 아직 '미팅'에 든 memoB·memoD 는 숨는다
        val afterDeleteAc = TagGroups.without(groups, groupAC.id)
        assertEquals(listOf("m-a", "m-c"), TagGroups.filter(memos, null, null, "", false, afterDeleteAc).map { it.id })
        // 그룹을 모두 지우면 모든 메모가 '전체'에 보인다
        assertEquals(listOf("m-a", "m-b", "m-c", "m-d"), TagGroups.filter(memos, null, null, "", false, emptyList()).map { it.id })
    }

    @Test
    fun search_findsGroupedMemosAcrossAllWithLockedPrivacyKept() {
        val memos = listOf(memoA, memoB, memoC, secretAC, lockedAC)
        val groups = listOf(groupAC)
        // 검색어가 있으면 그룹에 든 메모까지 전체에서 찾는다 (제목·본문)
        assertEquals(listOf("m-a"), TagGroups.filter(memos, null, null, "메모 m-a", false, groups).map { it.id })
        assertEquals(listOf("m-c"), TagGroups.filter(memos, null, null, "본문 m-c", false, groups).map { it.id })
        // 잠긴 메모는 검색해도 제목으로만 걸린다 — 본문·숨은 태그는 검색으로 드러나지 않는다
        assertEquals(listOf("m-s"), TagGroups.filter(memos, null, null, "비밀 제목", false, groups).map { it.id })
        assertEquals(listOf("m-l"), TagGroups.filter(memos, null, null, "잠긴 제목", false, groups).map { it.id })
        assertTrue(TagGroups.filter(memos, null, null, "본문 m-s", false, groups).isEmpty())
        assertTrue(TagGroups.filter(memos, null, null, "비밀태그", false, groups).isEmpty())
    }

    @Test
    fun tagFilter_showsGroupedMemosMatchingTheTag() {
        // '전체'에서만 숨길 뿐, 특정 #태그 칩으로 찾으면 그룹에 든 메모도 해당 태그면 보인다
        val memos = listOf(memoA, memoB, memoC, memoD)
        val groups = listOf(groupAC)
        assertEquals(listOf("m-a"), TagGroups.filter(memos, "A목록", null, "", false, groups).map { it.id })
        assertEquals(listOf("m-d"), TagGroups.filter(memos, "D목록", null, "", false, groups).map { it.id })
    }

    @Test
    fun belongsToAnyGroup_isTrueWhenAnyGroupTagMatches() {
        val groups = listOf(groupAC, TagGroup("group-bd", "미팅", listOf("B목록", "D목록")))
        assertTrue(TagGroups.belongsToAnyGroup(memoA, groups))
        assertTrue(TagGroups.belongsToAnyGroup(memoB, groups))
        assertTrue(TagGroups.belongsToAnyGroup(secretAC, groups))
        assertFalse(TagGroups.belongsToAnyGroup(memo("m-x", listOf("기타")), groups))
        assertFalse(TagGroups.belongsToAnyGroup(memo("m-y", emptyList()), groups))
        assertFalse(TagGroups.belongsToAnyGroup(memoA, emptyList()))
    }

    @Test
    fun filter_lockedMemosAreIncludedWhenQuickUnlocked() {
        val memos = listOf(memoA, memoB, secretAC, lockedAC)
        val byGroup = TagGroups.filter(memos, null, groupAC, "", quickUnlocked = true)
        assertEquals(listOf("m-a", "m-s", "m-l"), byGroup.map { it.id })
        val byTag = TagGroups.filter(memos, "A목록", null, "", quickUnlocked = true)
        assertEquals(listOf("m-a", "m-s", "m-l"), byTag.map { it.id })
        val bySecretTag = TagGroups.filter(memos, "비밀태그", null, "", quickUnlocked = true)
        assertEquals(listOf("m-s"), bySecretTag.map { it.id })
    }

    @Test
    fun filter_withoutAnyFilterLockedMemosOnlyMatchByTitle() {
        val memos = listOf(memoA, secretAC, lockedAC)
        val all = TagGroups.filter(memos, null, null, "", quickUnlocked = false)
        assertEquals(listOf("m-a", "m-s", "m-l"), all.map { it.id })

        // 잠긴 메모는 제목으로만 검색된다 (본문·태그로는 걸리지 않음)
        val byTitle = TagGroups.filter(memos, null, null, "비밀 제목", quickUnlocked = false)
        assertEquals(listOf("m-s"), byTitle.map { it.id })
        val byBody = TagGroups.filter(memos, null, null, "본문 m-s", quickUnlocked = false)
        assertTrue(byBody.isEmpty())
        val bySecretTag = TagGroups.filter(memos, null, null, "비밀태그", quickUnlocked = false)
        assertTrue(bySecretTag.isEmpty())
    }

    @Test
    fun filter_groupCombinesWithSearchQuery() {
        val memoC2 = memo("m-c2", listOf("C목록"), title = "회의 메모", body = "할 일 정리")
        val memos = listOf(memoA, memoC, memoC2, memoB)
        val out = TagGroups.filter(memos, null, groupAC, "회의", quickUnlocked = false)
        assertEquals(listOf("m-c2"), out.map { it.id })
        val none = TagGroups.filter(memos, null, groupAC, "없는단어", quickUnlocked = false)
        assertTrue(none.isEmpty())
    }

    @Test
    fun filter_queryMatchesTagTextForVisibleMemos() {
        val memos = listOf(memoA, memoB)
        val out = TagGroups.filter(memos, null, null, "B목록", quickUnlocked = false)
        assertEquals(listOf("m-b"), out.map { it.id })
    }

    @Test
    fun visibleTags_hidesLockedMemoTagsUnlessQuickUnlocked() {
        val memos = listOf(memoA, memoB, memoC, secretAC, lockedAC)
        assertEquals(listOf("A목록", "B목록", "C목록", "공통"), TagGroups.visibleTags(memos, quickUnlocked = false))
        assertEquals(
            listOf("A목록", "B목록", "C목록", "공통", "비밀태그"),
            TagGroups.visibleTags(memos, quickUnlocked = true)
        )
    }

    // ---------- 그룹 삭제 안전성 ----------

    @Test
    fun without_removesOnlyTheGroupAndLeavesMemosAndTagsIntact() {
        val g2 = TagGroup("group-bd", "미팅", listOf("B목록", "D목록"))
        val groups = listOf(groupAC, g2)
        val memos = listOf(memoA, memoB, memoC, memoD)
        val remaining = TagGroups.without(groups, groupAC.id)
        assertEquals(listOf("group-bd"), remaining.map { it.id })
        // 그룹을 지워도 메모의 태그는 하나도 바뀌지 않는다
        assertEquals(listOf("A목록", "공통"), memos[0].tags)
        assertEquals(listOf("C목록", "공통"), memos[2].tags)
        // 남은 그룹으로 필터하면 이전과 똑같이 동작한다
        val out = TagGroups.filter(memos, null, remaining.first(), "", quickUnlocked = false)
        assertEquals(listOf("m-b", "m-d"), out.map { it.id })
    }

    @Test
    fun deletingGroup_doesNotChangeAnyMemoRecord() {
        val memos = listOf(memoA, memoB, memoC)
        val snapshot = memos.map { it.copy(tags = it.tags.toList(), photos = it.photos.toList()) }
        TagGroups.without(listOf(groupAC), groupAC.id)
        // 메모 목록을 건드리지 않으므로 필터 결과만 달라질 뿐 원본 태그는 그대로다
        assertEquals(snapshot, memos)
        val noFilter = TagGroups.filter(memos, null, null, "", quickUnlocked = false)
        assertEquals(listOf("m-a", "m-b", "m-c"), noFilter.map { it.id })
    }

    // ---------- 병합 ----------

    @Test
    fun merge_withEmptyIncomingKeepsExistingGroups() {
        val existing = listOf(groupAC)
        assertEquals(existing, TagGroups.merge(existing, emptyList()))
    }

    @Test
    fun merge_overwritesSameIdAddsNewAndKeepsOthers() {
        val existing = listOf(groupAC, TagGroup("g-keep", "남음", listOf("B목록")))
        val incoming = listOf(
            TagGroup("group-ac", "중요(수정)", listOf("A목록")),
            TagGroup("g-new", "새 그룹", listOf("D목록"))
        )
        val merged = TagGroups.merge(existing, incoming)
        assertEquals(listOf("group-ac", "g-keep", "g-new"), merged.map { it.id })
        assertEquals("중요(수정)", merged[0].name)
        assertEquals(listOf("A목록"), merged[0].tags)
        assertEquals("남음", merged[1].name)
        assertEquals(listOf("D목록"), merged[2].tags)
    }

    // ---------- 병합 (v1.5.5 중복 방지) ----------

    @Test
    fun merge_sameIdAndSameContent_isSkippedWithoutDuplicating() {
        val existing = listOf(groupAC)
        val sameAgain = TagGroup("group-ac", " 중요 ", listOf("A목록", "C목록"))
        val merged = TagGroups.merge(existing, listOf(sameAgain))
        assertEquals(existing, merged)
    }

    @Test
    fun merge_differentIdSameNormalizedNameAndSortedTags_keepsExistingOnly() {
        val existing = listOf(groupAC, TagGroup("g-keep", "남음", listOf("B목록")))
        // 다른 ID 지만 이름·태그(순서·앞뒤 공백·'#'·대소문자 무시)가 같으면 중복으로 추가하지 않는다
        val incoming = listOf(
            TagGroup("g-copy", "  중요 ", listOf("c목록", "#A목록")),
            TagGroup("g-new", "새 그룹", listOf("D목록"))
        )
        val merged = TagGroups.merge(existing, incoming)
        assertEquals(listOf("group-ac", "g-keep", "g-new"), merged.map { it.id })
        assertEquals("중요", merged[0].name)
        assertEquals(listOf("A목록", "C목록"), merged[0].tags)
    }

    @Test
    fun merge_sameNameDifferentTags_isKeptAsNewGroup() {
        val existing = listOf(groupAC)
        val incoming = listOf(TagGroup("g-other", "중요", listOf("A목록")))
        val merged = TagGroups.merge(existing, incoming)
        assertEquals(listOf("group-ac", "g-other"), merged.map { it.id })
    }

    @Test
    fun merge_incomingDuplicateGroupsInsideBackup_addedOnce() {
        val incoming = listOf(
            TagGroup("g-1", "여행", listOf("B목록", "A목록")),
            TagGroup("g-2", "여행", listOf("A목록", "B목록")),
            GroupWithInvalidId
        )
        val merged = TagGroups.merge(emptyList(), incoming)
        assertEquals(listOf("g-1"), merged.map { it.id })
        assertEquals(listOf("B목록", "A목록"), merged[0].tags)
    }

    @Test
    fun merge_preservesExistingGroupOrderAndTagsExactly() {
        val existing = listOf(
            TagGroup("g-b", "두번째", listOf("B목록", "A목록")),
            TagGroup("g-a", "첫번째", listOf("C목록"))
        )
        val incoming = listOf(TagGroup("g-c", "세번째", listOf("D목록")))
        val merged = TagGroups.merge(existing, incoming)
        assertEquals(listOf("g-b", "g-a", "g-c"), merged.map { it.id })
        assertEquals(listOf("B목록", "A목록"), merged[0].tags)
    }

    private val GroupWithInvalidId = TagGroup("bad id!", "무시", listOf("A목록"))

    // ---------- 아카이브/백업 왕복 ----------

    private fun sampleMemos() = listOf(
        memoA.copy(pinned = true, photos = listOf(PhotoRef("p1", "a.jpg", "사진 설명"))),
        memoB.copy(isSecret = true),
        memoC.copy(lockSalt = "c2FsdA", lockHash = "aGFzaA", lockIterations = 120_000, lockHint = "힌트", lockDigits = PinKeypad.FORMAT_FOUR_DIGITS)
    )

    @Test
    fun archiveCodec_roundTrip_withTagGroups() {
        val groups = listOf(
            TagGroup("group-ac", "중요", listOf("A목록", "C목록")),
            TagGroup("group-all", "전체업무", listOf("A목록", "B목록", "C목록"))
        )
        val archive = ArchiveData(
            memos = sampleMemos(),
            photos = listOf(ArchivePhoto("p1", "a.jpg", "사진 설명", byteArrayOf(1, 2, 3, 4))),
            tagGroups = groups
        )
        val bytes = ArchiveCodec.encodeArchive(archive)
        // v1.5.5 아카이브 매직은 SMEMOAR6 (v1.4.7~v1.5.4 는 SMEMOAR5)
        assertEquals("SMEMOAR6", String(bytes, 0, 8, StandardCharsets.US_ASCII))
        val decoded = ArchiveCodec.decodeArchive(bytes)
        assertEquals(archive.memos, decoded.memos)
        assertEquals(groups, decoded.tagGroups)
        assertEquals(1, decoded.photos.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decoded.photos[0].bytes)
    }

    @Test
    fun archiveCodec_roundTrip_emptyTagGroups() {
        val archive = ArchiveData(listOf(memoA), emptyList(), emptyList())
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(archive))
        assertEquals(listOf(memoA), decoded.memos)
        assertTrue(decoded.tagGroups.isEmpty())
    }

    @Test
    fun backupCrypto_roundTrip_preservesTagGroups() {
        val groups = listOf(
            TagGroup("group-ac", "중요", listOf("A목록", "C목록")),
            TagGroup("group-bd", "家事·仕事", listOf("B목록", "D목록"))
        )
        val archive = ArchiveData(sampleMemos(), emptyList(), groups)
        val password = "backup-pw-2026".toCharArray()
        val blob = BackupCrypto.encrypt(ArchiveCodec.encodeArchive(archive), password, 12_000)
        val plain = BackupCrypto.decrypt(blob, "backup-pw-2026".toCharArray())
        val decoded = ArchiveCodec.decodeArchive(plain)
        assertEquals(archive.memos, decoded.memos)
        assertEquals(groups, decoded.tagGroups)
    }

    @Test
    fun archiveCodec_rejectsEmptyGroupNameAndBadIdOnEncode() {
        assertThrows(ArchiveFormatException::class.java) {
            ArchiveCodec.encodeArchive(ArchiveData(emptyList(), emptyList(), listOf(TagGroup("g1", "  ", listOf("A목록")))))
        }
        assertThrows(ArchiveFormatException::class.java) {
            ArchiveCodec.encodeArchive(ArchiveData(emptyList(), emptyList(), listOf(TagGroup("bad/id", "그룹", listOf("A목록")))))
        }
        assertThrows(ArchiveFormatException::class.java) {
            ArchiveCodec.encodeArchive(ArchiveData(emptyList(), emptyList(), listOf(TagGroup("g1", "그룹", listOf(" ")))))
        }
    }

    @Test
    fun archiveCodec_corruptedTagGroupSection_rejected() {
        val groups = listOf(TagGroup("group-ac", "중요", listOf("A목록", "C목록")))
        val bytes = ArchiveCodec.encodeArchive(ArchiveData(listOf(memoA), emptyList(), groups))
        // 잘린 그룹 영역
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeArchive(bytes.copyOfRange(0, bytes.size - 4)) }
        // 그룹 이름을 빈 문자열로 바꿔치기 (마지막 그룹의 name 문자열 길이를 0 으로)
        val hacked = bytes.copyOf()
        // 구조: magic(8) + memoCount(4) + memo + photoCount(4) + groupCount(4) + id + name(len 4 + bytes)
        // 간단히: name 길이 바이트를 찾기 위해 마지막 그룹의 이름 바이트 위치를 계산하기 어렵지 않다.
        val name = "중요".toByteArray(StandardCharsets.UTF_8)
        val namePos = indexOf(hacked, name)
        assertTrue(namePos >= 4)
        hacked[namePos - 4] = 0; hacked[namePos - 3] = 0; hacked[namePos - 2] = 0; hacked[namePos - 1] = 0
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeArchive(hacked) }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    @Test
    fun tagGroupCodec_roundTrip() {
        val groups = listOf(
            TagGroup("group-ac", "중요 · 日本語", listOf("A목록", "C목록", "travel")),
            TagGroup("group-empty", "빈 그룹", emptyList())
        )
        val bytes = ArchiveCodec.encodeTagGroups(groups)
        assertEquals("TAGGRP1", String(bytes, 0, 7, StandardCharsets.US_ASCII))
        assertEquals(groups, ArchiveCodec.decodeTagGroups(bytes))
    }

    @Test
    fun tagGroupCodec_rejectsBadMagicTruncatedAndEmptyName() {
        val bytes = ArchiveCodec.encodeTagGroups(listOf(TagGroup("group-ac", "중요", listOf("A목록"))))
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeTagGroups(ByteArray(0)) }
        assertThrows(ArchiveFormatException::class.java) {
            val bad = bytes.copyOf(); bad[0] = 'X'.code.toByte(); ArchiveCodec.decodeTagGroups(bad)
        }
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeTagGroups(bytes.copyOfRange(0, bytes.size - 2)) }
        assertThrows(ArchiveFormatException::class.java) {
            ArchiveCodec.encodeTagGroups(listOf(TagGroup("group-ac", "", listOf("A목록"))))
        }
    }

    // ---------- 옛 백업(v1.0~v1.2) 하위 호환 ----------

    private fun writeStr(out: DataOutputStream, s: String) {
        val b = s.toByteArray(StandardCharsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
    }

    /** v1.2.0(SMEMOAR3) 백업 형식: 메모마다 lockDigits 포함, 그룹 목록 없음 */
    private fun legacyWriteMemoV3(out: DataOutputStream, m: MemoRecord) {
        writeStr(out, m.id)
        writeStr(out, m.title)
        writeStr(out, m.body)
        out.writeInt(m.tags.size)
        for (t in m.tags) writeStr(out, t)
        out.writeBoolean(m.pinned)
        out.writeBoolean(m.isSecret)
        out.writeLong(m.createdAt)
        out.writeLong(m.updatedAt)
        out.writeInt(m.photos.size)
        for (p in m.photos) {
            writeStr(out, p.id)
            writeStr(out, p.fileName)
            writeStr(out, p.caption)
        }
        var flags = 0
        if (m.lockSalt != null) flags = flags or 1
        if (m.lockHash != null) flags = flags or 2
        if (m.lockHint != null) flags = flags or 4
        out.writeInt(flags)
        if (m.lockSalt != null) writeStr(out, m.lockSalt)
        if (m.lockHash != null) writeStr(out, m.lockHash)
        out.writeInt(m.lockIterations)
        if (m.lockHint != null) writeStr(out, m.lockHint)
        out.writeInt(m.lockDigits)
    }

    private fun legacyEncodeArchiveV3(memos: List<MemoRecord>, photos: List<ArchivePhoto>): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMOAR3".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(memos.size)
            for (m in memos) legacyWriteMemoV3(out, m)
            out.writeInt(photos.size)
            for (p in photos) {
                writeStr(out, p.id)
                writeStr(out, p.fileName)
                writeStr(out, p.caption)
                out.writeInt(p.bytes.size)
                out.write(p.bytes)
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun archiveCodec_v12BackupWithoutTagGroups_decodesWithEmptyGroups() {
        val memos = sampleMemos()
        val photos = listOf(ArchivePhoto("p1", "a.jpg", "사진 설명", byteArrayOf(9, 8, 7)))
        val legacy = legacyEncodeArchiveV3(memos, photos)
        val decoded = ArchiveCodec.decodeArchive(legacy)
        assertEquals(memos, decoded.memos)
        assertArrayEquals(byteArrayOf(9, 8, 7), decoded.photos[0].bytes)
        assertTrue(decoded.tagGroups.isEmpty())
    }

    @Test
    fun backupCrypto_v12BackupRestoresCleanlyAndLeavesExistingGroupsUntouched() {
        val legacy = legacyEncodeArchiveV3(listOf(memoA, memoB), emptyList())
        val blob = BackupCrypto.encrypt(legacy, "old-backup-pw".toCharArray(), 12_000)
        val decoded = ArchiveCodec.decodeArchive(BackupCrypto.decrypt(blob, "old-backup-pw".toCharArray()))
        assertEquals(listOf("m-a", "m-b"), decoded.memos.map { it.id })
        assertTrue(decoded.tagGroups.isEmpty())
        // 옛 백업(v1.0~v1.2)에는 그룹이 없으므로 기존 그룹은 그대로 남는다
        val existing = listOf(groupAC)
        val mergedGroups = TagGroups.merge(existing, decoded.tagGroups)
        assertEquals(existing, mergedGroups)
        // 메모 병합도 그대로 동작한다
        assertEquals(listOf("m-a", "m-b"), ArchiveMerger.merge(emptyList(), decoded.memos).map { it.id })
    }

    // ---------- v1.4.4: 기존 그룹에 태그 합치기 · 대표 태그 ----------

    @Test
    fun withAddedTags_keepsExistingOrderAndDedupesCaseInsensitively() {
        val g = TagGroup("g-1", "중요", listOf("A목록", "C목록"))
        val out = TagGroups.withAddedTags(g, listOf(" C목록 ", "#a목록", "B목록", "b목록", "", "  "))
        assertEquals(listOf("A목록", "C목록", "B목록"), out.tags)
        assertEquals("g-1", out.id)
        assertEquals("중요", out.name)
    }

    @Test
    fun withAddedTags_addsTagsAndRespectsMaxTags() {
        val g = TagGroup("g-1", "업무", listOf("A목록"))
        assertEquals(listOf("A목록", "B목록", "C목록"), TagGroups.withAddedTags(g, listOf("B목록", "C목록")).tags)
        val full = TagGroup("g-2", "가득", (1..TagGroups.MAX_TAGS).map { "태그$it" })
        val out = TagGroups.withAddedTags(full, listOf("새태그"))
        assertEquals(TagGroups.MAX_TAGS, out.tags.size)
        assertFalse(out.tags.contains("새태그"))
    }

    @Test
    fun primaryTag_usesFirstTagThenNormalizedGroupName() {
        assertEquals("A목록", TagGroups.primaryTag(TagGroup("g", "중요", listOf(" #A목록 ", "C목록"))))
        assertEquals("임시 폴더", TagGroups.primaryTag(TagGroup("g", "  #임시 폴더 ", emptyList())))
        assertEquals("빈태그", TagGroups.primaryTag(TagGroup("g", "빈태그", listOf("  ", "#"))))
    }

    @Test
    fun ensurePrimaryTag_onlyTouchesGroupsWithoutTags() {
        val empty = TagGroup("g-1", "임시", emptyList())
        assertEquals(listOf("임시"), TagGroups.ensurePrimaryTag(empty).tags)
        val normal = TagGroup("g-2", "중요", listOf("A목록"))
        assertEquals(normal, TagGroups.ensurePrimaryTag(normal))
    }
}
