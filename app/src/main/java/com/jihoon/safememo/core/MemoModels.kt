package com.jihoon.safememo.core

/**
 * 비밀메모의 순수 데이터 모델 (Android 의존성 없음 → JVM 단위 테스트 가능).
 *
 * - PhotoRef: 메모에 첨부된 사진 1장의 메타데이터 { id, fileName, caption(설명) }.
 *   이 정보는 메모 본문과 함께 AES-256-GCM 암호문 안에 저장된다.
 * - MemoRecord: 메모 1개(제목·본문·태그·고정 여부·만든 시각·저장 시각·첨부 사진 목록)
 * - ArchivePhoto: 백업/복원용 사진 1장(설명·파일 이름 + 원본 바이트)
 * - ArchiveData: 백업 아카이브 하나에 담기는 메모 + 사진 묶음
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
    val photos: List<PhotoRef>
) {
    val photoIds: List<String> get() = photos.map { it.id }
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
    val photos: List<ArchivePhoto>
)
