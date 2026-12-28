package com.jihoon.safememo.core

/**
 * v1.4.7: 목록에서 길게 눌러 고른 메모를 한 번에 삭제하는 계획 — 순수 Kotlin (JVM 단위 테스트 가능).
 *
 * 사용자 요청: "그리고 전체 목록에서도 삭제 할 수 있게 만들어 항상 편의성을  생각해"
 *
 * - 지우는 대상은 **지금 메모 목록에 실제로 있는 선택 ID** 뿐이다. 이미 지워졌거나 모르는(오래된) ID 는 무시한다.
 * - 잠긴 메모(비밀 메모·개별 비밀번호, [MemoRecord.isLocked])는 개수([lockedCount])만 센다.
 *   제목·본문·사진·설명·숨은 태그는 절대 읽지도, 돌려주지도 않는다.
 * - 삭제와 함께 지울 암호화 사진 ID([photoIds]) 를 모으고, 남는 메모([remaining])는 원래 순서 그대로 돌려준다.
 * - 태그 그룹(폴더)은 건드리지 않는다 — 남는 메모와 그룹은 그대로 유지된다.
 */
data class MemoDeletePlan(
    /** 실제로 지울 메모 ID (메모 목록 순서, 중복 없음) */
    val targetIds: List<String>,
    /** 지울 메모 수 */
    val deleteCount: Int,
    /** 그중 잠긴 메모 수 (내용 없이 개수만) */
    val lockedCount: Int,
    /** 함께 지울 암호화 사진 ID (중복 없음) */
    val photoIds: List<String>,
    /** 지우지 않고 남는 메모 (원래 순서 그대로) */
    val remaining: List<MemoRecord>
) {
    val hasLocked: Boolean get() = lockedCount > 0
    val isEmpty: Boolean get() = deleteCount == 0
}

object MemoDelete {
    fun plan(memos: List<MemoRecord>, selectedIds: Collection<String>): MemoDeletePlan {
        if (selectedIds.isEmpty()) {
            return MemoDeletePlan(emptyList(), 0, 0, emptyList(), memos.toList())
        }
        val wanted = selectedIds.toHashSet()
        val targets = memos.distinctBy { it.id }.filter { it.id in wanted }
        val targetIdSet = targets.map { it.id }.toHashSet()
        return MemoDeletePlan(
            targetIds = targets.map { it.id },
            deleteCount = targets.size,
            lockedCount = targets.count { it.isLocked },
            photoIds = targets.flatMap { it.photoIds }.distinct(),
            remaining = memos.filter { it.id !in targetIdSet }
        )
    }
}
