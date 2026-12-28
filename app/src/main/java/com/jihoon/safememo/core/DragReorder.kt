package com.jihoon.safememo.core

import kotlin.math.abs

/**
 * v1.5.2: 메모 카드 드래그 순서 이동 계산 — 순수 Kotlin (Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * 왜 v1.5.1 이 죽었나:
 * v1.5.1 은 드래그 도중 슬롯이 바뀔 때마다 `host.removeView(card)` / `host.addView(card, ...)` 로
 * 실제 자식 순서를 바꿨다. 그런데 그 카드는 바로 `cardsHost`(LinearLayout) 의 현재 터치 타깃이라서,
 * Android `ViewGroup.removeViewInternal()` 안의 `cancelTouchTarget(card)` 가 **ACTION_CANCEL 을
 * 동기적으로** 카드(⠿ 손잡이)에 전달한다. 리스너의 ACTION_CANCEL 분기가 `dragActive == true` 를 보고
 * `finishCardDrag(cancelled = true)` 를 재귀 호출 → `dragViews` 를 빈 목록으로 비우고 `refreshList()` 로
 * 목록을 다시 그린다. 그런데 제어가 `removeView` 다음 줄로 돌아와 `dragViews[i] = ...` 를 실행 →
 * `IndexOutOfBoundsException` 으로 앱이 홈 화면으로 튕겨 나갔다.
 * 덤으로 `cancelTouchTarget` 이 터치 타깃을 재활용해 다음 MOVE/UP 이 리스너로 오지 않는 문제도 있었다.
 *
 * v1.5.2 해법:
 * 드래그 중에는 자식 뷰를 **전혀 떼었다 붙이지 않는다**(터치 타깃 유지).
 * - [targetIndex]: 끌고 있는 카드 중심 Y 에서 목표 슬롯 인덱스만 계산
 * - [shiftSlots]: 끼어든 형제 카드들이 시각적으로 비켜줄 슬롯 수(translationY)만 계산
 * - [moveIds]: 손을 뗄 때의 최종 ID 순서만 계산
 * - [cardIndexOf] · [cardIndexOfChild]: host 자식 중 카드가 아닌 자식(헤더·추가 알약·빈 안내 등)을
 *   세지 않고 카드 인덱스만 뽑는 안전한 매핑
 * 화면 갱신은 드래그가 끝난 뒤 `refreshList()` 로 한 번만 한다.
 */
object DragReorder {
    /** 카드가 아닌 자식(헤더·추가 알약·빈 안내 등)은 tag 가 null 이거나 빈 문자열이다 */
    fun isCardTag(tag: String?): Boolean = !tag.isNullOrEmpty()

    /**
     * host 의 실제 자식 목록(tag; 카드가 아닌 자식은 null/빈 문자열)에서 [memoId] 카드의 "카드 인덱스".
     * 카드가 아닌 자식은 세지 않으므로 `headerViews + memoCards` 처럼 앞에 헤더가 있어도 안전하다.
     * 잘못된 입력이거나 없는 메모면 -1.
     */
    fun cardIndexOf(tags: List<String?>, memoId: String?): Int {
        if (tags.isEmpty() || memoId.isNullOrEmpty()) return -1
        var cardIndex = -1
        for (t in tags) {
            if (!isCardTag(t)) continue
            cardIndex++
            if (t == memoId) return cardIndex
        }
        return -1
    }

    /**
     * host 자식 위치([hostChildIndex]) → 카드 인덱스. 카드가 아닌 자식이면 -1.
     * 예: tags = [null, "a", "b"] → hostChildIndex 1 → 카드 0, 2 → 카드 1, 0 → -1.
     */
    fun cardIndexOfChild(tags: List<String?>, hostChildIndex: Int): Int {
        if (hostChildIndex !in tags.indices) return -1
        if (!isCardTag(tags[hostChildIndex])) return -1
        var cardIndex = 0
        for (i in 0 until hostChildIndex) {
            if (isCardTag(tags[i])) cardIndex++
        }
        return cardIndex
    }

    /** 슬롯(원래 레이아웃) 중심 Y 목록. tops 와 heights 중 짧은 쪽 길이만큼 계산, 잘못된 입력이면 빈 목록. */
    fun slotCenters(tops: List<Int>, heights: List<Int>): List<Float> {
        val n = minOf(tops.size, heights.size)
        if (n <= 0) return emptyList()
        val out = ArrayList<Float>(n)
        for (i in 0 until n) out.add(tops[i].toFloat() + heights[i] / 2f)
        return out
    }

    /**
     * 끌고 있는 카드의 중심 Y([centerY])와 고정된 슬롯 중심 목록([slotCenters])에서 가장 가까운 슬롯 인덱스.
     * - 카드 중심이 두 슬롯의 한가운데를 넘어가면 다음/이전 슬롯으로 바뀐다.
     * - 카드 0을 위로 끌면 0에서 멈추고, 마지막 카드를 아래로 끌면 마지막에서 멈춘다(가장 가까운 슬롯이므로 자연히 범위 안).
     * - 빈 목록이면 -1, centerY 가 NaN 이면 [current] 를 안전 범위로 보정.
     */
    fun targetIndex(centerY: Float, slotCenters: List<Float>, current: Int): Int {
        if (slotCenters.isEmpty()) return -1
        if (centerY.isNaN()) return current.coerceIn(0, slotCenters.lastIndex)
        var best = current.coerceIn(0, slotCenters.lastIndex)
        var bestDist = Float.MAX_VALUE
        for (i in slotCenters.indices) {
            val c = slotCenters[i]
            if (c.isNaN()) continue
            val d = abs(centerY - c)
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    /**
     * [from] 에 있던 카드를 [to] 슬롯으로 끌고 갈 때, [index] 번째 카드가 시각적으로 비켜줄 슬롯 수.
     * 양수 = 아래로, 음수 = 위로, 0 = 그대로.
     * 예: [A,B,C,D] 에서 from=0 → to=2: B(-1), C(-1), D(0) / from=3 → to=1: A(0), B(+1), C(+1), D 는 제외.
     */
    fun shiftSlots(index: Int, from: Int, to: Int): Int {
        if (index < 0 || from < 0 || to < 0) return 0
        if (index == from || from == to) return 0
        return when {
            from < to && index in (from + 1)..to -> -1
            from > to && index in to until from -> 1
            else -> 0
        }
    }

    /** [ids] 에서 [from] 위치의 ID 를 [to] 위치로 옮긴 새 목록. 범위 밖·빈 목록·같은 자리면 원본 복사본. */
    fun moveIds(ids: List<String>, from: Int, to: Int): List<String> {
        if (ids.isEmpty()) return ids.toList()
        if (from !in ids.indices || to !in ids.indices || from == to) return ids.toList()
        val out = ids.toMutableList()
        val id = out.removeAt(from)
        out.add(to, id)
        return out
    }

    /**
     * 화면에 보이는 카드들의 새 순서(보이는 슬롯만 교환) → 전체 순서 목록에 반영.
     * v1.5.1 의 `MemoOrder.reorderVisible` 을 감싸 잘못된 입력에서도 예외 없이 원본을 돌려준다.
     */
    fun applyVisibleMove(
        fullOrder: List<String>,
        startVisibleIds: List<String>,
        from: Int,
        to: Int
    ): List<String> {
        if (fullOrder.isEmpty() || startVisibleIds.isEmpty()) return fullOrder.toList()
        if (from !in startVisibleIds.indices || to !in startVisibleIds.indices || from == to) {
            return fullOrder.toList()
        }
        val newVisible = moveIds(startVisibleIds, from, to)
        return MemoOrder.reorderVisible(fullOrder, startVisibleIds, newVisible)
    }
}
