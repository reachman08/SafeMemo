package com.jihoon.safememo.core

/**
 * v1.5.6 순서 잠금(드래그 이동 잠금) 정책 — 순수 Kotlin (Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * 사용자 요청: "이동 수단인 점6닷에 잠금 장치가 있으면 좋겠다 가끔 스크롤 할 때 멋대로 이동이 된다"
 *
 * - 기본값은 잠금([DEFAULT_LOCKED] = true) — 업데이트 직후 저장해 둔 메모 순서를 스크롤 중 실수로 바꾸지 않게 보호한다.
 * - 잠금 중: `⠿` 손잡이는 흐리게([LOCKED_HANDLE_ALPHA]) 보이고 드래그 터치를 무시하며, 카드를 길게 눌러 위/아래로
 *   끄는 순서 이동도 시작하지 않는다. **길게 눌러 여러 개 선택하는 기능은 그대로 동작한다.**
 * - 잠금 해제 중: `⠿` 손잡이와 길게 눌러 끌기(v1.5.2 `translationY` 드래그 엔진)로 순서를 옮길 수 있다.
 * - 이 정책은 순서 데이터(vault/memo_order.enc)를 전혀 바꾸지 않는다 — 잠금을 켜고 꺼도 저장된 순서는 그대로다.
 */
object DragLockPolicy {
    /** 업데이트 직후 기본값: 잠금(true) — 실수로 순서가 바뀌지 않게 보호 */
    const val DEFAULT_LOCKED = true
    /** 잠금 중 ⠿ 손잡이 불투명도 (흐리게) */
    const val LOCKED_HANDLE_ALPHA = 0.28f
    /** 잠금 해제 중 ⠿ 손잡이 불투명도 */
    const val UNLOCKED_HANDLE_ALPHA = 1f

    /** ⠿ 손잡이 터치로 드래그를 시작할 수 있는가 (잠금 중이면 false) */
    fun canStartDrag(locked: Boolean): Boolean = !locked

    /** 카드를 길게 누른 뒤 위/아래로 끌어 순서 이동을 시작할 수 있는가 (잠금 중이면 false — 길게 눌러 선택은 따로 계속 동작) */
    fun canDragFromLongPress(locked: Boolean): Boolean = !locked

    /** ⠿ 손잡이가 터치를 받아 드래그할 수 있는가 */
    fun handleEnabled(locked: Boolean): Boolean = !locked

    /** ⠿ 손잡이 불투명도 — 잠금 중에는 흐리게 */
    fun handleAlpha(locked: Boolean): Float = if (locked) LOCKED_HANDLE_ALPHA else UNLOCKED_HANDLE_ALPHA

    /** 길게 누르기 동작 자체(멀티 선택)는 잠금과 상관없이 항상 허용 */
    fun longPressSelectAllowed(@Suppress("UNUSED_PARAMETER") locked: Boolean): Boolean = true
}
