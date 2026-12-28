package com.jihoon.safememo.core

/**
 * v1.4.2 화면 캡처(FLAG_SECURE) 정책 — 순수 Kotlin, JVM 단위 테스트 가능.
 *
 * 사용자 요청: "스크린 샷이 되게 해주고" (버그 화면을 스크린샷으로 보여 줄 수 있도록)
 *
 * - allowScreenshots = true (기본값):
 *   - 일반 목록 · 잠기지 않은 메모 편집/사진 보기 · 설정 · 카테고리 그룹 관리 화면 → FLAG_SECURE 를 풀어
 *     스크린샷을 바로 찍을 수 있다.
 *   - PIN 키패드 화면(앱 잠금 · PIN 만들기/변경 · 빠른 확인 · 잠긴 메모 열기 · 개별 비밀번호 설정)과
 *     잠긴/비밀 메모의 편집 · 사진 보기 화면 → 계속 FLAG_SECURE 로 보호한다 (비밀번호·비밀 내용 보호).
 * - allowScreenshots = false:
 *   - 예전처럼 모든 화면에서 FLAG_SECURE 로 차단한다.
 *
 * 화면 이름은 MainActivity 의 SCREEN_* 상수와 같은 문자열을 쓴다.
 */
object ScreenshotPolicy {
    const val SCREEN_LOCK = "lock"
    const val SCREEN_SETUP = "setup"
    const val SCREEN_LIST = "list"
    const val SCREEN_EDITOR = "editor"
    const val SCREEN_VIEWER = "viewer"
    const val SCREEN_SETTINGS = "settings"
    const val SCREEN_CHANGE_PIN = "changepin"
    const val SCREEN_TAG_GROUPS = "taggroups"

    /** 화면 자체가 PIN/암호를 다루는 보호 화면인가 */
    private val PIN_SCREENS = setOf(SCREEN_LOCK, SCREEN_SETUP, SCREEN_CHANGE_PIN)

    /** 내용 자체가 비밀(잠긴 메모)일 수 있는 화면 */
    private val MEMO_SCREENS = setOf(SCREEN_EDITOR, SCREEN_VIEWER)

    /**
     * 지금 화면이 보호 대상인가.
     * @param screen 현재 화면 이름 (SCREEN_*)
     * @param lockedMemoOpen 잠긴/비밀 메모(비밀 메모 또는 개별 비밀번호)의 편집·사진 화면이 열려 있는가
     * @param pinKeypadActive 전체 화면 PIN 키패드(모달 포함)가 떠 있는가
     */
    fun isProtectedScreen(screen: String, lockedMemoOpen: Boolean, pinKeypadActive: Boolean): Boolean {
        if (pinKeypadActive) return true
        if (screen in PIN_SCREENS) return true
        if (screen in MEMO_SCREENS && lockedMemoOpen) return true
        return false
    }

    /**
     * 지금 창(window)에 FLAG_SECURE 를 걸어야 하는가.
     * - allowScreenshots=false → 항상 차단 (예전 동작 그대로)
     * - allowScreenshots=true → 보호 화면(PIN 키패드·잠긴 메모 편집/보기)만 차단, 일반 화면은 허용
     */
    fun shouldBlockCapture(
        allowScreenshots: Boolean,
        screen: String,
        lockedMemoOpen: Boolean,
        pinKeypadActive: Boolean
    ): Boolean = !allowScreenshots || isProtectedScreen(screen, lockedMemoOpen, pinKeypadActive)

    /** 비밀번호 입력 대화상자(긴 암호 입력 등)는 설정과 관계없이 항상 보호한다 */
    fun isAlwaysProtectedDialog(): Boolean = true
}
