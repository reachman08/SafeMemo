package com.jihoon.safememo.core

/**
 * v1.5.7: 다른 앱에 다녀온 뒤(onStop → onResume) 잠금 상태를 어떻게 할지 정하는 순수 로직.
 *
 * 사용자 요청: "내가 보던 메모장은 다른 앱을 보고 와도 그대로 열여있기"
 *
 * - 다른 앱으로 잠깐 전환했다고 onStop 에서 무조건 잠그거나 잠긴 메모를 닫지 않는다.
 * - 10분 해제 세션(MemoLock.SESSION_WINDOW_MS, 절대 시각 quickUnlockedUntilMs)이 아직 살아 있으면
 *   보던 목록·편집 화면을 그대로 둔다. 세션은 절대 시각이라 백그라운드에 있는 동안에도 그대로 흐른다.
 * - 백그라운드에 있는 동안 10분이 지났으면 돌아왔을 때:
 *     - 앱 시작 시 전체 잠금(appLockEnabled)이 켜져 있으면 → 앱 잠금(LOCK_APP)
 *     - 아니고 잠긴/비밀 메모를 보고 있었으면 → 그 메모 편집만 닫고 목록으로(CLOSE_LOCKED_MEMO)
 *     - 일반 메모를 보고 있었으면 → 그대로 둔다(NONE)
 * - 수동 '🔒 지금 잠그기' 나 앱을 처음 열 때의 잠금은 이 정책과 별개로 그대로 동작한다.
 */
object BackgroundResumePolicy {
    enum class Action { NONE, LOCK_APP, CLOSE_LOCKED_MEMO }

    fun onReturnFromBackground(
        appLockEnabled: Boolean,
        unlocked: Boolean,
        sessionUntilMs: Long,
        nowMs: Long,
        lockedMemoOpen: Boolean
    ): Action {
        if (!unlocked) return Action.NONE
        if (MemoLock.isSessionActive(sessionUntilMs, nowMs)) return Action.NONE
        if (appLockEnabled) return Action.LOCK_APP
        if (lockedMemoOpen) return Action.CLOSE_LOCKED_MEMO
        return Action.NONE
    }
}
