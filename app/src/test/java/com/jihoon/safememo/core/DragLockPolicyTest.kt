package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.5.6 순서 잠금(드래그 이동 잠금) 정책 단위 테스트.
 * - 기본값은 잠금(true)
 * - 잠금 중: ⠿ 손잡이 드래그 & 길게 눌러 끌기 불가, 손잡이는 흐리게(0.28f)
 * - 잠금 해제: 드래그 가능, 손잡이 진하게(1f)
 * - 길게 눌러 멀티 선택은 잠금 중에도 항상 허용
 */
class DragLockPolicyTest {

    @Test
    fun defaultIsLocked_soSavedOrderIsProtectedRightAfterUpdate() {
        assertTrue(DragLockPolicy.DEFAULT_LOCKED)
        assertFalse(DragLockPolicy.canStartDrag(DragLockPolicy.DEFAULT_LOCKED))
        assertFalse(DragLockPolicy.canDragFromLongPress(DragLockPolicy.DEFAULT_LOCKED))
        assertFalse(DragLockPolicy.handleEnabled(DragLockPolicy.DEFAULT_LOCKED))
    }

    @Test
    fun locked_disablesHandleDragAndLongPressDrag() {
        assertFalse(DragLockPolicy.canStartDrag(locked = true))
        assertFalse(DragLockPolicy.canDragFromLongPress(locked = true))
        assertFalse(DragLockPolicy.handleEnabled(locked = true))
    }

    @Test
    fun unlocked_allowsHandleDragAndLongPressDrag() {
        assertTrue(DragLockPolicy.canStartDrag(locked = false))
        assertTrue(DragLockPolicy.canDragFromLongPress(locked = false))
        assertTrue(DragLockPolicy.handleEnabled(locked = false))
    }

    @Test
    fun handleAlpha_isDimmedWhenLockedAndFullWhenUnlocked() {
        assertEquals(0.28f, DragLockPolicy.handleAlpha(locked = true), 0.0001f)
        assertEquals(1f, DragLockPolicy.handleAlpha(locked = false), 0.0001f)
        assertTrue(DragLockPolicy.LOCKED_HANDLE_ALPHA < DragLockPolicy.UNLOCKED_HANDLE_ALPHA)
    }

    @Test
    fun longPressMultiSelect_stillAllowedWhetherLockedOrNot() {
        assertTrue(DragLockPolicy.longPressSelectAllowed(locked = true))
        assertTrue(DragLockPolicy.longPressSelectAllowed(locked = false))
    }
}
