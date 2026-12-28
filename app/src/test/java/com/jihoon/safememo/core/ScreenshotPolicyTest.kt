package com.jihoon.safememo.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.4.2: 스크린샷(FLAG_SECURE) 정책 단위 테스트.
 * - allowScreenshots=true(기본): 일반 목록·설정·그룹 관리·잠기지 않은 메모 편집/사진 → 허용
 * - allowScreenshots=true(기본): PIN 키패드 화면·잠긴/비밀 메모 편집/사진 → 계속 차단
 * - allowScreenshots=false: 모든 화면 차단 (예전 동작 그대로)
 */
class ScreenshotPolicyTest {

    private val allScreens = listOf(
        ScreenshotPolicy.SCREEN_LOCK,
        ScreenshotPolicy.SCREEN_SETUP,
        ScreenshotPolicy.SCREEN_LIST,
        ScreenshotPolicy.SCREEN_EDITOR,
        ScreenshotPolicy.SCREEN_VIEWER,
        ScreenshotPolicy.SCREEN_SETTINGS,
        ScreenshotPolicy.SCREEN_CHANGE_PIN,
        ScreenshotPolicy.SCREEN_TAG_GROUPS
    )

    @Test
    fun allowScreenshotsEnabled_normalScreensAreNotBlocked() {
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_LIST, false, false))
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_SETTINGS, false, false))
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_TAG_GROUPS, false, false))
        // 잠기지 않은 일반 메모의 편집·사진 보기는 스크린샷 허용
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_EDITOR, false, false))
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_VIEWER, false, false))
    }

    @Test
    fun allowScreenshotsEnabled_pinKeypadScreensStayProtected() {
        // 앱 잠금 · PIN 만들기 · PIN 변경 화면 (전체 화면 키패드)
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_LOCK, false, false))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_SETUP, false, false))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_CHANGE_PIN, false, false))
        // 모달 PIN 키패드(빠른 확인 · 잠긴 메모 열기 · 개별 비밀번호 설정)가 어느 화면 위에 떠 있어도 보호
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_LIST, false, true))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_EDITOR, false, true))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_SETTINGS, false, true))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_TAG_GROUPS, false, true))
    }

    @Test
    fun allowScreenshotsEnabled_lockedOrSecretMemoScreensStayProtected() {
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_EDITOR, true, false))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_VIEWER, true, false))
        // 목록 화면은 잠긴 메모가 섞여 있어도 허용 (목록에는 제목만 보인다)
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_LIST, true, false))
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, ScreenshotPolicy.SCREEN_SETTINGS, true, false))
    }

    @Test
    fun allowScreenshotsDisabled_blocksEveryScreen() {
        for (s in allScreens + "unknown") {
            assertTrue("screen=$s", ScreenshotPolicy.shouldBlockCapture(false, s, false, false))
            assertTrue("screen=$s locked", ScreenshotPolicy.shouldBlockCapture(false, s, true, false))
            assertTrue("screen=$s pin", ScreenshotPolicy.shouldBlockCapture(false, s, false, true))
        }
    }

    @Test
    fun isProtectedScreen_matchesShouldBlockCaptureWhenScreenshotsAllowed() {
        for (s in allScreens) {
            for (locked in listOf(false, true)) {
                for (pin in listOf(false, true)) {
                    val blocked = ScreenshotPolicy.shouldBlockCapture(true, s, locked, pin)
                    assertTrue(blocked == ScreenshotPolicy.isProtectedScreen(s, locked, pin))
                }
            }
        }
    }

    @Test
    fun unknownScreen_isOnlyBlockedWhenScreenshotsDisabled() {
        assertFalse(ScreenshotPolicy.shouldBlockCapture(true, "some-new-screen", false, false))
        assertTrue(ScreenshotPolicy.shouldBlockCapture(false, "some-new-screen", false, false))
    }

    @Test
    fun passwordDialogs_areAlwaysProtected() {
        assertTrue(ScreenshotPolicy.isAlwaysProtectedDialog())
    }

    @Test
    fun screenConstantsMatchMainActivityStrings() {
        // MainActivity 의 SCREEN_* 상수가 이 상수들을 그대로 쓴다 (값 자체를 고정해 둔다)
        org.junit.Assert.assertEquals("lock", ScreenshotPolicy.SCREEN_LOCK)
        org.junit.Assert.assertEquals("setup", ScreenshotPolicy.SCREEN_SETUP)
        org.junit.Assert.assertEquals("list", ScreenshotPolicy.SCREEN_LIST)
        org.junit.Assert.assertEquals("editor", ScreenshotPolicy.SCREEN_EDITOR)
        org.junit.Assert.assertEquals("viewer", ScreenshotPolicy.SCREEN_VIEWER)
        org.junit.Assert.assertEquals("settings", ScreenshotPolicy.SCREEN_SETTINGS)
        org.junit.Assert.assertEquals("changepin", ScreenshotPolicy.SCREEN_CHANGE_PIN)
        org.junit.Assert.assertEquals("taggroups", ScreenshotPolicy.SCREEN_TAG_GROUPS)
    }
}
