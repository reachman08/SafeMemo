package com.jihoon.safememo.core

/**
 * v1.5.4: 백업 내보내기 규칙 (순수 Kotlin / JVM 단위 테스트 가능).
 *
 * v1.5.3 이전에는 파일 선택 창(Google 드라이브·BeeFiles 등)을 고르는 사이 앱이 잠겨
 * 메모리 목록(`memos`·`tagGroups`)이 비어 있으면 **메모 0개 · 사진 0장 · 그룹 0개**인
 * 빈 `.safememo` 파일을 조용히 저장하고 "백업 파일을 저장했습니다 (메모 0개, 사진 0장)"이라고
 * 알렸다. 나중에 그 파일을 불러오면 "백업 파일에 메모가 없습니다"가 떴다.
 *
 * 이제 [shouldWrite] 가 false 인 스냅샷(메모·사진·그룹이 모두 0개)은 파일로 쓰지 않고
 * 호출한 쪽이 안내 창을 띄운다. 내보낼 내용이 하나라도 있으면 true.
 */
object BackupExportPolicy {

    /** 아카이브에 담기는 내용이 하나도 없는가 (메모 0 · 사진 0 · 그룹 0) */
    fun isEmpty(memos: Int, photos: Int, groups: Int): Boolean =
        memos <= 0 && photos <= 0 && groups <= 0

    /** 이 개수의 스냅샷을 .safememo 파일로 저장해도 되는가 */
    fun shouldWrite(memos: Int, photos: Int, groups: Int): Boolean =
        !isEmpty(memos, photos, groups)

    /** [ArchiveData] 기준 — 메모·사진·카테고리 그룹이 모두 비어 있으면 false */
    fun shouldWrite(archive: ArchiveData): Boolean =
        shouldWrite(archive.memos.size, archive.photos.size, archive.tagGroups.size)

    /** [ArchiveData] 가 빈 아카이브인가 */
    fun isEmpty(archive: ArchiveData): Boolean = !shouldWrite(archive)
}
