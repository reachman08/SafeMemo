package com.jihoon.safememo.core

/**
 * v1.4.3 목록 카드 표시 규칙 (순수 Kotlin — JVM 단위 테스트 가능).
 *
 * v1.4.3부터 그룹(📁) 필터는 잠긴 메모(비밀 메모·개별 비밀번호)도 목록에 포함한다.
 * 그때도 잠긴 메모 카드는 **제목 + 🔒/🔑 아이콘 + 저장 날짜만** 보여 주고,
 * 본문 미리보기·사진 썸네일·사진 개수/설명·태그 칩은 빠른 확인(10분) 여부와 상관없이 절대 목록 카드에 드러내지 않는다.
 * (내용은 카드를 눌러 PIN 키패드·생체 인증으로 연 뒤에만 보인다.)
 */
data class MemoCardVisibility(
    /** 본문 미리보기를 목록 카드에 보여 줄 수 있는가 */
    val showBody: Boolean,
    /** 사진 썸네일을 목록 카드에 보여 줄 수 있는가 */
    val showPhotos: Boolean,
    /** 태그 칩을 목록 카드에 보여 줄 수 있는가 */
    val showTags: Boolean,
    /** 제목 옆에 자물쇠/열쇠 아이콘을 보여 주는 잠긴 메모인가 */
    val showLockIcon: Boolean,
    /** 잠긴 메모에 보여 줄 아이콘 — 개별 비밀번호면 🔑, 비밀 메모만이면 🔒. 잠기지 않았으면 null */
    val lockIcon: String?
)

object MemoCardPrivacy {
    const val ICON_INDIVIDUAL_LOCK = "🔑"
    const val ICON_SECRET = "🔒"

    fun visibilityFor(memo: MemoRecord): MemoCardVisibility {
        if (memo.isLocked) {
            return MemoCardVisibility(
                showBody = false,
                showPhotos = false,
                showTags = false,
                showLockIcon = true,
                lockIcon = if (memo.hasIndividualLock) ICON_INDIVIDUAL_LOCK else ICON_SECRET
            )
        }
        return MemoCardVisibility(
            showBody = true,
            showPhotos = memo.photos.isNotEmpty(),
            showTags = memo.tags.isNotEmpty(),
            showLockIcon = false,
            lockIcon = null
        )
    }
}
