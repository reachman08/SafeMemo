package com.jihoon.safememo.core

/**
 * 비밀메모의 순수 데이터 모델 (Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * - PhotoRef: 메모에 첨부된 사진 1장의 메타데이터 { id, fileName, caption(설명) }.
 *   이 정보는 메모 본문과 함께 AES-256-GCM 암호문 안에 저장된다.
 * - MemoRecord: 메모 1개(제목·본문·태그·고정 여부·비밀 메모 여부·만든 시각·저장 시각·첨부 사진 목록
 *   + v1.1.0 개별 메모 잠금: lockSalt·lockHash·lockIterations·lockHint)
 * - ArchivePhoto: 백업/복원용 사진 1장(설명·파일 이름 + 원본 바이트)
 * - ArchiveData: 백업 아카이브 하나에 담기는 메모 + 사진 묶음 (+ v1.3.0 카테고리 그룹 TagGroup)
 */
data class PhotoRef(
    val id: String,
    val fileName: String = "",
    val caption: String = ""
)

data class MemoRecord(
    val id: String,
    val title: String,
    val body: String,
    val tags: List<String>,
    val pinned: Boolean,
    /** true 면 목록에서 본문·사진·사진 설명을 모두 숨기고 제목만 표시한다 (암호화는 모든 메모 동일) */
    val isSecret: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val photos: List<PhotoRef>,
    /** v1.1.0+: 개별 메모 비밀번호의 무작위 salt (Base64, no padding). v1.0.0 메모는 null */
    val lockSalt: String? = null,
    /** v1.1.0+: 개별 메모 비밀번호의 PBKDF2-HMAC-SHA256 해시 (Base64, no padding). 원문은 저장하지 않는다 */
    val lockHash: String? = null,
    /** v1.1.0+: 개별 메모 비밀번호 해시 반복 횟수. 0 이면 개별 잠금 없음 */
    val lockIterations: Int = 0,
    /** v1.1.0+: 잊었을 때 도움말 (선택). 비어 있으면 null */
    val lockHint: String? = null,
    /**
     * v1.2.0+: 개별 비밀번호의 형식 — PinKeypad.FORMAT_FOUR_DIGITS(4자리 숫자) /
     * PinKeypad.FORMAT_LONG(긴 암호·문자) / PinKeypad.FORMAT_UNKNOWN(v1.1.0 에서 만든 비밀번호, 모름).
     * 원문이 아니라 형식만 기록해 열 때 숫자 키패드와 문자 입력 중 알맞은 화면을 먼저 보여 준다.
     */
    val lockDigits: Int = PinKeypad.FORMAT_UNKNOWN,
    /**
     * v1.4.7: 제목 옆에 보여 주는 작은 아이콘(이모지 한 글자, 예: `📧`). 없으면 "".
     * [MemoIcons.sanitize] 로 정리된 값만 저장한다(줄바꿈·제어문자·과도한 길이 거부).
     */
    val icon: String = ""
) {
    val photoIds: List<String> get() = photos.map { it.id }

    /** 이 메모에만 따로 정한 비밀번호가 있는가 */
    val hasIndividualLock: Boolean get() = !lockHash.isNullOrBlank()

    /** 목록에서 내용을 숨기고, 열 때 잠금 해제가 필요한 메모인가 (비밀 메모 또는 개별 비밀번호) */
    val isLocked: Boolean get() = isSecret || hasIndividualLock
}

data class ArchivePhoto(
    val id: String,
    val fileName: String,
    val caption: String,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArchivePhoto) return false
        return id == other.id && fileName == other.fileName && caption == other.caption && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var r = id.hashCode()
        r = 31 * r + fileName.hashCode()
        r = 31 * r + caption.hashCode()
        r = 31 * r + bytes.contentHashCode()
        return r
    }
}

data class ArchiveData(
    val memos: List<MemoRecord>,
    val photos: List<ArchivePhoto>,
    /** v1.3.0+: 카테고리 그룹. v1.0.0~v1.2.0 백업에는 없으므로 기본값은 빈 목록 */
    val tagGroups: List<TagGroup> = emptyList(),
    /**
     * v1.5.5: 사용자가 끌어서 정한 메모 순서(vault/memo_order.enc). SMEMOAR6 백업에만 들어간다.
     * v1.0.0~v1.5.4 백업(SMEMOAR1~5)에는 없으므로 기본값은 빈 목록(기본 정렬).
     */
    val memoOrder: List<String> = emptyList()
)
