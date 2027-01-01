package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v1.5.7: 다른 앱에 다녀온 뒤 돌아왔을 때의 잠금 정책 테스트.
 * - 10분 해제 세션이 살아 있으면 보던 메모를 그대로 둔다 (다른 앱에 다녀와도 닫히지 않는다)
 * - 세션이 백그라운드에 있는 동안 끝났으면: 앱 전체 잠금 → LOCK_APP, 잠긴 메모만 → CLOSE_LOCKED_MEMO
 * - 일반 메모는 앱 전체 잠금이 꺼져 있으면 그대로
 * - 10분간 해제 유지를 끄고 연 잠긴 메모(세션 없음)는 예전처럼 닫는다
 */
class BackgroundResumePolicyTest {

    private val now = 1_000_000_000L

    private fun act(
        appLock: Boolean = false,
        unlocked: Boolean = true,
        until: Long = 0L,
        lockedMemo: Boolean = false
    ) = BackgroundResumePolicy.onReturnFromBackground(
        appLockEnabled = appLock,
        unlocked = unlocked,
        sessionUntilMs = until,
        nowMs = now,
        lockedMemoOpen = lockedMemo
    )

    @Test
    fun quickUnlockSessionStillActive_keepsOpenMemoAsIs() {
        // 10분 해제 유지가 살아 있으면 잠긴 메모도, 앱 전체 잠금도 건드리지 않는다
        val until = now + 60_000L
        assertEquals(BackgroundResumePolicy.Action.NONE, act(appLock = false, until = until, lockedMemo = true))
        assertEquals(BackgroundResumePolicy.Action.NONE, act(appLock = true, until = until, lockedMemo = true))
        assertEquals(BackgroundResumePolicy.Action.NONE, act(appLock = true, until = until, lockedMemo = false))
    }

    @Test
    fun sessionJustInsideWindow_staysOpen() {
        val until = now + MemoLock.SESSION_WINDOW_MS
        assertEquals(BackgroundResumePolicy.Action.NONE, act(until = until, lockedMemo = true))
    }

    @Test
    fun sessionExpiredInBackground_appLockOff_closesLockedMemoOnly() {
        val until = now - 1_000L
        assertEquals(
            BackgroundResumePolicy.Action.CLOSE_LOCKED_MEMO,
            act(appLock = false, until = until, lockedMemo = true)
        )
    }

    @Test
    fun sessionExpiredInBackground_appLockOff_leavesNormalMemoOpen() {
        val until = now - 1_000L
        assertEquals(
            BackgroundResumePolicy.Action.NONE,
            act(appLock = false, until = until, lockedMemo = false)
        )
    }

    @Test
    fun sessionExpiredInBackground_appLockOn_locksApp() {
        val until = now - 1_000L
        assertEquals(BackgroundResumePolicy.Action.LOCK_APP, act(appLock = true, until = until, lockedMemo = false))
        // 잠긴 메모를 보고 있었어도 앱 전체 잠금이 먼저다
        assertEquals(BackgroundResumePolicy.Action.LOCK_APP, act(appLock = true, until = until, lockedMemo = true))
    }

    @Test
    fun keep10Off_noSession_closesLockedMemoAndLocksApp() {
        // '10분간 해제 유지'를 끄고 연 잠긴 메모는 세션이 없으므로 예전처럼 닫힌다
        assertEquals(
            BackgroundResumePolicy.Action.CLOSE_LOCKED_MEMO,
            act(appLock = false, until = 0L, lockedMemo = true)
        )
        assertEquals(BackgroundResumePolicy.Action.LOCK_APP, act(appLock = true, until = 0L, lockedMemo = true))
    }

    @Test
    fun alreadyLocked_doesNothing() {
        assertEquals(
            BackgroundResumePolicy.Action.NONE,
            act(unlocked = false, appLock = true, until = 0L, lockedMemo = true)
        )
    }

    @Test
    fun sessionWayBeyondWindow_isNotActive() {
        // 시계가 뒤로 가거나 값이 이상해도 10분 밖이면 세션으로 보지 않는다
        val until = now + MemoLock.SESSION_WINDOW_MS + 1L
        assertEquals(
            BackgroundResumePolicy.Action.CLOSE_LOCKED_MEMO,
            act(until = until, lockedMemo = true)
        )
    }
}
