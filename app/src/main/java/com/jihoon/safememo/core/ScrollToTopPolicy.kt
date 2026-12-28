package com.jihoon.safememo.core

/**
 * v1.4.5: 메모 편집 화면 스크롤 정책 — 내용을 넣거나 붙여넣은 뒤에는 언제나 제목(맨 위, y = 0)으로.
 *
 * 순수 Kotlin 으로 두어 JUnit 단위 테스트로 고정한다.
 * - 편집기를 열 때 / 저장할 때 / 붙여넣기 메뉴를 눌렀을 때 → 맨 위로
 * - TextWatcher 로 본 큰 입력(줄바꿈 섞인 여러 글자, 또는 [LARGE_INSERT_THRESHOLD]자 이상) → 맨 위로
 * - 손으로 한 글자씩 치는 입력(길이 1)은 절대 건드리지 않는다 (타이핑 중 화면이 튀지 않게)
 */
object ScrollToTopPolicy {

    /** 한 번에 이만큼 이상 들어오면 '붙여넣기/내용 넣기'로 본다 */
    const val LARGE_INSERT_THRESHOLD = 20

    /** 이만큼(dp) 아래로 내려갔을 때만 '↑ 맨 위' 알약 버튼을 보여 준다 */
    const val QUICK_BUTTON_THRESHOLD_DP = 240

    /** 삽입 직후 안드로이드가 글자 배치를 끝내기를 기다리는 시간(ms) */
    const val SETTLE_DELAY_MS = 120L

    /** 편집기를 열 때(새 메모·기존 메모)는 항상 제목 맨 위에서 시작한다 */
    fun shouldScrollOnOpen(): Boolean = true

    /** 저장을 눌렀을 때 */
    fun shouldScrollOnSave(): Boolean = true

    /** 글자 입력 메뉴의 붙여넣기(android.R.id.paste / pasteAsPlainText)를 눌렀을 때 */
    fun shouldScrollOnPasteAction(): Boolean = true

    /**
     * 글자 입력창이 바뀐 내용(TextWatcher 의 onTextChanged 로 얻은 삽입 글자)이
     * '내용 넣기/붙여넣기'로 볼 만큼 큰지 판단한다.
     *
     * - 길이 0~1: 손 타이핑·Enter 한 번 → false
     * - 두 글자 이상에 줄바꿈(\n 또는 \r)이 섞여 있으면 → true
     * - [threshold]자 이상이면 → true (삼성/지보드 클립보드에서 여러 글자를 한 번에 넣은 경우)
     */
    fun shouldScrollOnInsert(inserted: CharSequence?, threshold: Int = LARGE_INSERT_THRESHOLD): Boolean {
        if (inserted == null) return false
        val len = inserted.length
        if (len <= 1) return false
        if (inserted.any { it == '\n' || it == '\r' }) return true
        return len >= threshold
    }

    /** 키보드를 닫았을 때 — 그 사이에 내용을 넣은 적이 있으면 맨 위로 */
    fun shouldScrollOnKeyboardClose(hadInsert: Boolean): Boolean = hadInsert

    /** 스크롤이 기준(px)보다 아래에 있을 때만 '맨 위' 버튼을 보여 준다 */
    fun shouldShowQuickButton(scrollY: Int, thresholdPx: Int): Boolean = scrollY > thresholdPx

    /** 이미 맨 위인지 */
    fun isAtTop(scrollY: Int): Boolean = scrollY <= 0
}
