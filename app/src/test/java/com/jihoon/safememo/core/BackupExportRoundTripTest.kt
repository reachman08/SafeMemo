package com.jihoon.safememo.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

/**
 * v1.5.4 빈 백업 버그 수정 — `BackupCrypto` + `ArchiveCodec`(`SMEMOAR6`) 왕복 테스트.
 *
 * - 실제 백업 파일 내용(메모·사진·그룹)이 비밀 메모(`isSecret`), 개별 잠금 필드, 아이콘, 사진 바이트까지 그대로 돌아온다
 * - **빈 아카이브**(메모 0 · 사진 0 · 그룹 0)는 형식상 왕복되지만 [BackupExportPolicy.shouldWrite] 가 저장을 막는다
 * - 메모·사진·그룹 중 하나라도 있으면 저장을 허용한다
 */
class BackupExportRoundTripTest {

    private val iterations = 12_000 // 테스트 속도를 위해 최소 허용치(10,000) 이상의 작은 값 사용
    private val password = "backup-pw-v154".toCharArray()

    private val lockedSecretMemo = MemoRecord(
        id = "m-locked",
        title = "여권",
        body = "비밀 본문 \uD83D\uDD12",
        tags = listOf("가족", "여행"),
        pinned = true,
        isSecret = true,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_900_000L,
        photos = listOf(PhotoRef("p-1", "passport.jpg", "여권 앞면")),
        lockSalt = "c2FsdDE2Ynl0ZXNzYWx0",
        lockHash = "aGFzaDMyYnl0ZXNoYXNoMzJieXRlc2hhc2gzMg",
        lockIterations = 120_000,
        lockHint = "우리 집 강아지 이름",
        lockDigits = PinKeypad.FORMAT_FOUR_DIGITS,
        icon = "🔐"
    )

    private val normalMemo = MemoRecord(
        id = "m-normal",
        title = "쇼핑 목록",
        body = "우유, 빵",
        tags = emptyList(),
        pinned = false,
        isSecret = false,
        createdAt = 10L,
        updatedAt = 20L,
        photos = emptyList(),
        icon = "🛒"
    )

    private val longLockMemo = MemoRecord(
        id = "m-long-lock",
        title = "개별 비밀번호 메모",
        body = "본문",
        tags = emptyList(),
        pinned = false,
        isSecret = false,
        createdAt = 30L,
        updatedAt = 40L,
        photos = emptyList(),
        lockSalt = "bG9uZ3NhbHRsb25nc2FsdA",
        lockHash = "bG9uZ2hhc2hsb25naGFzaGxvbmdhc2g",
        lockIterations = 120_000,
        lockHint = null,
        lockDigits = PinKeypad.FORMAT_LONG,
        icon = ""
    )

    private val groups = listOf(
        TagGroup("group-trip", "여행", listOf("여행")),
        TagGroup("group-family", "가족", listOf("가족"))
    )

    private val photoBytes = ByteArray(2048) { (it % 251).toByte() }

    /** `SMEMOAR6` 로 인코딩 → BackupCrypto 암호화 → 복호화 → 디코딩 */
    private fun encryptRoundTrip(archive: ArchiveData): ArchiveData {
        val archiveBytes = ArchiveCodec.encodeArchive(archive)
        assertEquals("SMEMOAR6", String(archiveBytes, 0, 8, StandardCharsets.US_ASCII))
        val blob = BackupCrypto.encrypt(archiveBytes, password, iterations)
        assertTrue(BackupCrypto.isBackupHeader(blob))
        val plain = BackupCrypto.decrypt(blob, password)
        assertArrayEquals(archiveBytes, plain)
        return ArchiveCodec.decodeArchive(plain)
    }

    @Test
    fun smemoar5_backupCryptoRoundTrip_preservesSecretLockedIconsGroupsAndPhotos() {
        val archive = ArchiveData(
            memos = listOf(lockedSecretMemo, normalMemo, longLockMemo),
            photos = listOf(ArchivePhoto("p-1", "passport.jpg", "여권 앞면", photoBytes)),
            tagGroups = groups
        )
        assertTrue(BackupExportPolicy.shouldWrite(archive))

        val decoded = encryptRoundTrip(archive)

        // 메모·사진 메타·그룹 전체가 그대로 돌아온다
        assertEquals(archive.memos, decoded.memos)
        assertEquals(groups, decoded.tagGroups)
        assertEquals(1, decoded.photos.size)
        assertEquals("p-1", decoded.photos[0].id)
        assertEquals("passport.jpg", decoded.photos[0].fileName)
        assertEquals("여권 앞면", decoded.photos[0].caption)
        assertArrayEquals(photoBytes, decoded.photos[0].bytes)

        // 비밀 메모(isSecret) · 개별 잠금(4자리·긴 비밀번호) · 힌트 · 아이콘
        assertTrue(decoded.memos[0].isSecret)
        assertTrue(decoded.memos[0].isLocked)
        assertEquals(120_000, decoded.memos[0].lockIterations)
        assertEquals("우리 집 강아지 이름", decoded.memos[0].lockHint)
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, decoded.memos[0].lockDigits)
        assertFalse(decoded.memos[1].isSecret)
        assertFalse(decoded.memos[1].isLocked)
        assertFalse(decoded.memos[2].isSecret)
        assertTrue(decoded.memos[2].hasIndividualLock)
        assertEquals(PinKeypad.FORMAT_LONG, decoded.memos[2].lockDigits)
        assertEquals(null, decoded.memos[2].lockHint)
        assertEquals(listOf("🔐", "🛒", ""), decoded.memos.map { it.icon })
    }

    @Test
    fun smemoar5_emptyArchive_roundTripsButExportPolicyRejectsWrite() {
        // v1.5.3 버그가 만들던 "메모 0개 · 사진 0장 · 그룹 0개" 백업
        val emptyArchive = ArchiveData(emptyList(), emptyList(), emptyList())
        assertTrue(BackupExportPolicy.isEmpty(emptyArchive))
        assertFalse(BackupExportPolicy.shouldWrite(emptyArchive))

        val decoded = encryptRoundTrip(emptyArchive)
        assertTrue(decoded.memos.isEmpty())
        assertTrue(decoded.photos.isEmpty())
        assertTrue(decoded.tagGroups.isEmpty())
        // 빈 백업을 불러오면 가져오기 화면에서 "백업 파일에 메모가 없습니다"로 걸러진다
        assertFalse(BackupExportPolicy.shouldWrite(decoded))
    }

    @Test
    fun smemoar5_memoOnlyArchive_isWritten_andRoundTrips() {
        val archive = ArchiveData(listOf(normalMemo), emptyList(), emptyList())
        assertTrue(BackupExportPolicy.shouldWrite(archive))
        val decoded = encryptRoundTrip(archive)
        assertEquals(listOf(normalMemo), decoded.memos)
        assertTrue(decoded.photos.isEmpty())
        assertTrue(decoded.tagGroups.isEmpty())
    }

    @Test
    fun smemoar5_photoOnlyArchive_isWritten_andRoundTrips() {
        val archive = ArchiveData(emptyList(), listOf(ArchivePhoto("p-only", "only.jpg", "설명", photoBytes)), emptyList())
        assertTrue(BackupExportPolicy.shouldWrite(archive))
        val decoded = encryptRoundTrip(archive)
        assertTrue(decoded.memos.isEmpty())
        assertEquals(1, decoded.photos.size)
        assertArrayEquals(photoBytes, decoded.photos[0].bytes)
    }

    @Test
    fun smemoar5_groupOnlyArchive_isWritten_andRoundTrips() {
        val archive = ArchiveData(emptyList(), emptyList(), groups)
        assertTrue(BackupExportPolicy.shouldWrite(archive))
        val decoded = encryptRoundTrip(archive)
        assertTrue(decoded.memos.isEmpty())
        assertTrue(decoded.photos.isEmpty())
        assertEquals(groups, decoded.tagGroups)
    }

    @Test
    fun smemoar5_wrongPassword_isStillRejected() {
        val archiveBytes = ArchiveCodec.encodeArchive(ArchiveData(listOf(normalMemo), emptyList(), emptyList()))
        val blob = BackupCrypto.encrypt(archiveBytes, password, iterations)
        var rejected = false
        try {
            BackupCrypto.decrypt(blob, "wrong-pw-v154".toCharArray())
        } catch (_: WrongBackupPasswordException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}
