package com.jihoon.safememo.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.5.4 빈 백업 버그 수정 — [BackupExportPolicy] 단위 테스트.
 *
 * 메모 0 · 사진 0 · 그룹 0 인 스냅샷은 .safememo 로 저장하지 않고(false),
 * 셋 중 하나라도 내용이 있으면 저장한다(true).
 */
class BackupExportPolicyTest {

    private fun memo(id: String = "m-1") = MemoRecord(
        id = id,
        title = "제목",
        body = "본문",
        tags = emptyList(),
        pinned = false,
        isSecret = false,
        createdAt = 1L,
        updatedAt = 2L,
        photos = emptyList()
    )

    private fun photo(id: String = "p-1") = ArchivePhoto(id, "a.jpg", "", byteArrayOf(1, 2, 3))

    private fun group(id: String = "group-1") = TagGroup(id, "중요", listOf("가족"))

    // ---------- 개수 기준 ----------

    @Test
    fun allZero_isEmptyAndNotWritten() {
        assertTrue(BackupExportPolicy.isEmpty(0, 0, 0))
        assertFalse(BackupExportPolicy.shouldWrite(0, 0, 0))
    }

    @Test
    fun memosOnly_isWritten() {
        assertTrue(BackupExportPolicy.shouldWrite(1, 0, 0))
        assertFalse(BackupExportPolicy.isEmpty(1, 0, 0))
    }

    @Test
    fun photosOnly_isWritten() {
        assertTrue(BackupExportPolicy.shouldWrite(0, 1, 0))
    }

    @Test
    fun groupsOnly_isWritten() {
        assertTrue(BackupExportPolicy.shouldWrite(0, 0, 1))
    }

    @Test
    fun manyItems_isWritten() {
        assertTrue(BackupExportPolicy.shouldWrite(98, 12, 5))
    }

    @Test
    fun negativeCounts_areTreatedAsEmpty() {
        assertTrue(BackupExportPolicy.isEmpty(-1, 0, -3))
        assertFalse(BackupExportPolicy.shouldWrite(-1, 0, -3))
    }

    // ---------- ArchiveData 기준 ----------

    @Test
    fun emptyArchive_isNotWritten() {
        val archive = ArchiveData(emptyList(), emptyList(), emptyList())
        assertTrue(BackupExportPolicy.isEmpty(archive))
        assertFalse(BackupExportPolicy.shouldWrite(archive))
    }

    @Test
    fun archiveWithOneMemo_isWritten() {
        val archive = ArchiveData(listOf(memo()), emptyList(), emptyList())
        assertTrue(BackupExportPolicy.shouldWrite(archive))
        assertFalse(BackupExportPolicy.isEmpty(archive))
    }

    @Test
    fun archiveWithOnlyPhotos_isWritten() {
        val archive = ArchiveData(emptyList(), listOf(photo()), emptyList())
        assertTrue(BackupExportPolicy.shouldWrite(archive))
    }

    @Test
    fun archiveWithOnlyTagGroups_isWritten() {
        val archive = ArchiveData(emptyList(), emptyList(), listOf(group()))
        assertTrue(BackupExportPolicy.shouldWrite(archive))
    }

    @Test
    fun archiveWithAllKinds_isWritten() {
        val archive = ArchiveData(listOf(memo()), listOf(photo()), listOf(group()))
        assertTrue(BackupExportPolicy.shouldWrite(archive))
        assertFalse(BackupExportPolicy.isEmpty(archive))
    }
}
