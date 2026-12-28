package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.3 목록 카드 개인정보 보호 규칙 단위 테스트.
 * - 그룹(📁) 필터가 잠긴 메모를 목록에 포함해도, 카드는 제목 + 🔒/🔑 + 저장 날짜만 보여 준다
 * - 본문 미리보기·사진 썸네일·사진 개수·캡션·태그 칩은 잠긴 메모 카드에서 완전히 숨는다
 * - 잠기지 않은 메모는 본문·태그·사진(있을 때)을 그대로 보여 준다
 */
class MemoCardPrivacyTest {

    private fun memo(
        id: String,
        tags: List<String> = emptyList(),
        photos: List<PhotoRef> = emptyList(),
        isSecret: Boolean = false,
        lockHash: String? = null
    ) = MemoRecord(
        id = id, title = "제목 $id", body = "본문 $id", tags = tags, pinned = false, isSecret = isSecret,
        createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_000_000L, photos = photos,
        lockSalt = if (lockHash != null) "c2FsdA" else null,
        lockHash = lockHash,
        lockIterations = if (lockHash != null) 120_000 else 0
    )

    private val photos = listOf(PhotoRef("p1", "a.jpg", "비밀 캡션"))

    @Test
    fun secretMemo_hidesBodyPhotosAndTags() {
        val m = memo("s", tags = listOf("ID & PW"), photos = photos, isSecret = true)
        val v = MemoCardPrivacy.visibilityFor(m)
        assertFalse(v.showBody)
        assertFalse(v.showPhotos)
        assertFalse(v.showTags)
        assertTrue(v.showLockIcon)
        assertEquals(MemoCardPrivacy.ICON_SECRET, v.lockIcon)
    }

    @Test
    fun individuallyLockedMemo_showsKeyIconAndHidesEverythingElse() {
        val m = memo("l", tags = listOf("ID & PW"), photos = photos, lockHash = "aGFzaA")
        val v = MemoCardPrivacy.visibilityFor(m)
        assertFalse(v.showBody)
        assertFalse(v.showPhotos)
        assertFalse(v.showTags)
        assertTrue(v.showLockIcon)
        assertEquals(MemoCardPrivacy.ICON_INDIVIDUAL_LOCK, v.lockIcon)
    }

    @Test
    fun secretMemoWithIndividualLock_prefersKeyIcon() {
        val m = memo("sl", photos = photos, isSecret = true, lockHash = "aGFzaA")
        val v = MemoCardPrivacy.visibilityFor(m)
        assertFalse(v.showBody)
        assertFalse(v.showPhotos)
        assertFalse(v.showTags)
        assertEquals(MemoCardPrivacy.ICON_INDIVIDUAL_LOCK, v.lockIcon)
    }

    @Test
    fun unlockedMemo_showsBodyTagsAndPhotosOnlyWhenPresent() {
        val plain = memo("u1")
        val v1 = MemoCardPrivacy.visibilityFor(plain)
        assertTrue(v1.showBody)
        assertFalse(v1.showPhotos)
        assertFalse(v1.showTags)
        assertFalse(v1.showLockIcon)
        assertNull(v1.lockIcon)

        val full = memo("u2", tags = listOf("A목록"), photos = photos)
        val v2 = MemoCardPrivacy.visibilityFor(full)
        assertTrue(v2.showBody)
        assertTrue(v2.showPhotos)
        assertTrue(v2.showTags)
        assertFalse(v2.showLockIcon)
    }

    @Test
    fun lockedMemosShownInsideGroupFilter_stillMaskedOnTheirCards() {
        // v1.4.3: 📁 그룹 필터가 잠긴 메모를 목록에 포함해도 카드 규칙은 그대로 마스킹이다
        val group = TagGroup("g-idpw", "ID & PW", listOf("ID & PW"))
        val visible = memo("v", tags = listOf("ID & PW"))
        val secret = memo("s", tags = listOf("ID & PW"), photos = photos, isSecret = true)
        val locked = memo("l", tags = listOf("ID & PW"), photos = photos, lockHash = "aGFzaA")
        val memos = listOf(visible, secret, locked)

        val shown = TagGroups.filter(memos, null, group, "", quickUnlocked = false, allGroups = listOf(group))
        assertEquals(listOf("v", "s", "l"), shown.map { it.id })
        for (m in shown.filter { it.isLocked }) {
            val v = MemoCardPrivacy.visibilityFor(m)
            assertTrue(v.showLockIcon)
            assertFalse(v.showBody)
            assertFalse(v.showPhotos)
            assertFalse(v.showTags)
        }
        // 잠기지 않은 메모는 그대로 보인다
        assertTrue(MemoCardPrivacy.visibilityFor(shown.first { it.id == "v" }).showBody)
    }
}
