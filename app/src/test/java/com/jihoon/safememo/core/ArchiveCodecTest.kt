package com.jihoon.safememo.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

class ArchiveCodecTest {

    private val memo1 = MemoRecord(
        id = "11111111-1111-1111-1111-111111111111",
        title = "제목 \uD83D\uDD12",
        body = "본문 line1\nline2 — 日本語 테스트",
        tags = listOf("가족", "카드", "travel"),
        pinned = true,
        isSecret = false,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_100_000L,
        photos = listOf(
            PhotoRef("p1", "passport-front.jpg", "여권 앞면 — 日本語 キャプション \uD83D\uDD12"),
            PhotoRef("p2", "card.png", "")
        )
    )

    private val memo2 = MemoRecord(
        id = "22222222-2222-2222-2222-222222222222",
        title = "",
        body = "",
        tags = emptyList(),
        pinned = false,
        isSecret = false,
        createdAt = 5L,
        updatedAt = 6L,
        photos = emptyList()
    )

    @Test
    fun memoCodec_roundTrip() {
        val bytes = ArchiveCodec.encodeMemo(memo1)
        val decoded = ArchiveCodec.decodeMemo(bytes)
        assertEquals(memo1, decoded)
        assertEquals(listOf("p1", "p2"), decoded.photoIds)
    }

    @Test
    fun memoCodec_roundTrip_photoFileNameAndCaption() {
        val decoded = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo1))
        assertEquals("passport-front.jpg", decoded.photos[0].fileName)
        assertEquals("여권 앞면 — 日本語 キャプション \uD83D\uDD12", decoded.photos[0].caption)
        assertEquals("card.png", decoded.photos[1].fileName)
        assertEquals("", decoded.photos[1].caption)
    }

    @Test
    fun memoCodec_roundTrip_emptyFields() {
        assertEquals(memo2, ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo2)))
    }

    @Test
    fun memoCodec_longBodyAndLongCaptionBeyondWriteUtfLimit() {
        // DataOutputStream.writeUTF 의 65535바이트 제한을 넘는 긴 본문/설명 (한글 3바이트 × 40,000자 = 120KB)
        val longBody = "가".repeat(40_000)
        val longCaption = "설명".repeat(20_000)
        val memo = memo1.copy(
            body = longBody,
            title = "긴 메모",
            photos = listOf(PhotoRef("p9", "long.jpg", longCaption))
        )
        val decoded = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo))
        assertEquals(longBody, decoded.body)
        assertEquals("긴 메모", decoded.title)
        assertEquals(longCaption, decoded.photos[0].caption)
    }

    @Test
    fun memoCodec_wrongMagicOrTruncated_throws() {
        val bytes = ArchiveCodec.encodeMemo(memo1)
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeMemo(ByteArray(0)) }
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeMemo(bytes.copyOfRange(0, 5)) }
        assertThrows(ArchiveFormatException::class.java) {
            val bad = bytes.copyOf(); bad[0] = 'X'.code.toByte(); ArchiveCodec.decodeMemo(bad)
        }
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeMemo(bytes.copyOfRange(0, bytes.size - 3)) }
    }

    @Test
    fun archiveCodec_roundTrip_withPhotosAndCaptions() {
        val photoA = ByteArray(1024) { (it % 251).toByte() }
        val photoB = byteArrayOf(0, 1, 2, 3)
        val archive = ArchiveData(
            listOf(memo1, memo2),
            listOf(
                ArchivePhoto("p1", "passport-front.jpg", "여권 앞면", photoA),
                ArchivePhoto("p2", "card.png", "", photoB)
            )
        )
        val bytes = ArchiveCodec.encodeArchive(archive)
        val decoded = ArchiveCodec.decodeArchive(bytes)
        assertEquals(archive.memos, decoded.memos)
        assertEquals(2, decoded.photos.size)
        assertEquals("p1", decoded.photos[0].id)
        assertEquals("passport-front.jpg", decoded.photos[0].fileName)
        assertEquals("여권 앞면", decoded.photos[0].caption)
        assertArrayEquals(photoA, decoded.photos[0].bytes)
        assertEquals("p2", decoded.photos[1].id)
        assertEquals("", decoded.photos[1].caption)
        assertArrayEquals(photoB, decoded.photos[1].bytes)
    }

    @Test
    fun archiveCodec_preservesTimestampsCaptionsAndSecretFlagAfterMerge() {
        val secret = memo1.copy(isSecret = true, title = "비밀 제목만 보이는 메모")
        val merged = ArchiveMerger.merge(listOf(memo2), listOf(secret))
        val restored = merged.first { it.id == memo1.id }
        assertEquals(1_700_000_000_000L, restored.createdAt)
        assertEquals(1_700_000_100_000L, restored.updatedAt)
        assertEquals("여권 앞면 — 日本語 キャプション \uD83D\uDD12", restored.photos[0].caption)
        assertTrue(restored.isSecret)
    }

    @Test
    fun isSecretFlag_roundTripsThroughMemoFileAndArchive() {
        val secretMemo = memo1.copy(isSecret = true)
        assertTrue(ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(secretMemo)).isSecret)
        assertEquals(secretMemo, ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(secretMemo)))

        val archive = ArchiveData(
            listOf(secretMemo, memo2),
            listOf(ArchivePhoto("p1", "passport-front.jpg", "여권 앞면", byteArrayOf(1, 2, 3)))
        )
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(archive))
        assertTrue(decoded.memos[0].isSecret)
        assertEquals(false, decoded.memos[1].isSecret)
        assertEquals("여권 앞면 — 日本語 キャプション \uD83D\uDD12", decoded.memos[0].photos[0].caption)
    }

    @Test
    fun archiveCodec_roundTrip_empty() {
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(ArchiveData(emptyList(), emptyList())))
        assertTrue(decoded.memos.isEmpty())
        assertTrue(decoded.photos.isEmpty())
    }

    @Test
    fun archiveCodec_corruptedOrTruncated_throws() {
        val bytes = ArchiveCodec.encodeArchive(
            ArchiveData(listOf(memo1), listOf(ArchivePhoto("p1", "a.jpg", "설명", ByteArray(64) { 7 })))
        )
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeArchive(ByteArray(3)) }
        assertThrows(ArchiveFormatException::class.java) {
            val bad = bytes.copyOf(); bad[0] = 'Z'.code.toByte(); ArchiveCodec.decodeArchive(bad)
        }
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeArchive(bytes.copyOfRange(0, bytes.size - 10)) }
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeArchive(bytes.copyOfRange(0, 20)) }
    }

    @Test
    fun archiveCodec_negativeCountsAreRejected() {
        val bytes = ArchiveCodec.encodeArchive(ArchiveData(emptyList(), emptyList()))
        // 매직(8) 뒤 memoCount 를 -1 로 바꿔치기
        val bad = bytes.copyOf()
        bad[8] = 0xFF.toByte(); bad[9] = 0xFF.toByte(); bad[10] = 0xFF.toByte(); bad[11] = 0xFF.toByte()
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeArchive(bad) }
    }

    @Test
    fun merger_sameIdWithNewerUpdate_replacesExisting() {
        // v1.5.5: 같은 ID 는 백업 쪽 updatedAt 이 더 클 때만(더 최근에 수정된 내용일 때만) 바꾼다
        val newer = memo1.copy(title = "새 제목", updatedAt = memo1.updatedAt + 1)
        val merged = ArchiveMerger.merge(listOf(memo1, memo2), listOf(newer))
        assertEquals(2, merged.size)
        assertEquals("새 제목", merged.first { it.id == memo1.id }.title)
        assertEquals(memo2, merged.first { it.id == memo2.id })
    }

    @Test
    fun merger_sameIdWithoutNewerUpdate_isSkippedAndKeepsExisting() {
        // 같은 시각이거나 더 오래된 내용의 같은 ID 는 기존 메모를 덮어쓰지 않고 건너뛴다
        val sameTime = memo1.copy(title = "같은 시각 제목")
        val older = memo1.copy(title = "오래된 제목", updatedAt = memo1.updatedAt - 1)
        val merged = ArchiveMerger.merge(listOf(memo1, memo2), listOf(sameTime, older))
        assertEquals(2, merged.size)
        assertEquals(memo1.title, merged.first { it.id == memo1.id }.title)
        assertEquals(memo2, merged.first { it.id == memo2.id })
    }

    @Test
    fun merger_addsNewAndPreservesOrder() {
        val extra = memo2.copy(id = "33333333-3333-3333-3333-333333333333")
        val merged = ArchiveMerger.merge(listOf(memo1), listOf(extra, memo2))
        assertEquals(listOf(memo1.id, extra.id, memo2.id), merged.map { it.id })
    }

    // ---------- v1.1.0: 개별 메모 잠금 필드 ----------

    private fun legacyWriteString(out: DataOutputStream, s: String) {
        val b = s.toByteArray(StandardCharsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
    }

    /** v1.0.0 의 옛 직렬화 형식(잠금 필드 없음)을 테스트에서 직접 만들어 하위 호환을 증명한다 */
    private fun legacyWriteMemo(out: DataOutputStream, m: MemoRecord) {
        legacyWriteString(out, m.id)
        legacyWriteString(out, m.title)
        legacyWriteString(out, m.body)
        out.writeInt(m.tags.size)
        for (t in m.tags) legacyWriteString(out, t)
        out.writeBoolean(m.pinned)
        out.writeBoolean(m.isSecret)
        out.writeLong(m.createdAt)
        out.writeLong(m.updatedAt)
        out.writeInt(m.photos.size)
        for (p in m.photos) {
            legacyWriteString(out, p.id)
            legacyWriteString(out, p.fileName)
            legacyWriteString(out, p.caption)
        }
    }

    private fun legacyEncodeMemo(m: MemoRecord): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMO1".toByteArray(StandardCharsets.US_ASCII))
            legacyWriteMemo(out, m)
        }
        return baos.toByteArray()
    }

    private fun legacyEncodeArchive(memos: List<MemoRecord>, photos: List<ArchivePhoto>): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMOAR1".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(memos.size)
            for (m in memos) legacyWriteMemo(out, m)
            out.writeInt(photos.size)
            for (p in photos) {
                legacyWriteString(out, p.id)
                legacyWriteString(out, p.fileName)
                legacyWriteString(out, p.caption)
                out.writeInt(p.bytes.size)
                out.write(p.bytes)
            }
        }
        return baos.toByteArray()
    }

    private fun lockedMemo() = memo1.copy(
        isSecret = true,
        lockSalt = "c2FsdDE2Ynl0ZXNzYWx0",
        lockHash = "aGFzaDMyYnl0ZXNoYXNoMzJieXRlc2hhc2gzMg",
        lockIterations = 120_000,
        lockHint = "우리 집 강아지 이름"
    )

    @Test
    fun memoCodec_roundTrip_lockFields() {
        val memo = lockedMemo()
        val decoded = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo))
        assertEquals(memo, decoded)
        assertEquals(memo.lockSalt, decoded.lockSalt)
        assertEquals(memo.lockHash, decoded.lockHash)
        assertEquals(120_000, decoded.lockIterations)
        assertEquals("우리 집 강아지 이름", decoded.lockHint)
        assertTrue(decoded.hasIndividualLock)
    }

    @Test
    fun memoCodec_roundTrip_lockWithoutHint() {
        val memo = lockedMemo().copy(lockHint = null)
        val decoded = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo))
        assertEquals(memo, decoded)
        assertNull(decoded.lockHint)
    }

    @Test
    fun memoCodec_legacyV1Bytes_stillDecodeWithNullLockFields() {
        val decoded = ArchiveCodec.decodeMemo(legacyEncodeMemo(memo1))
        assertEquals(memo1, decoded)
        assertNull(decoded.lockSalt)
        assertNull(decoded.lockHash)
        assertEquals(0, decoded.lockIterations)
        assertNull(decoded.lockHint)
        assertFalse(decoded.hasIndividualLock)
    }

    @Test
    fun archiveCodec_roundTrip_lockFieldsWithPhotos() {
        val locked = lockedMemo()
        val archive = ArchiveData(
            listOf(locked, memo2),
            listOf(ArchivePhoto("p1", "passport-front.jpg", "여권 앞면", byteArrayOf(9, 8, 7)))
        )
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(archive))
        assertEquals(archive.memos, decoded.memos)
        assertTrue(decoded.memos[0].hasIndividualLock)
        assertEquals(120_000, decoded.memos[0].lockIterations)
        assertEquals("우리 집 강아지 이름", decoded.memos[0].lockHint)
        assertNull(decoded.memos[1].lockHash)
        assertArrayEquals(byteArrayOf(9, 8, 7), decoded.photos[0].bytes)
    }

    @Test
    fun archiveCodec_legacyV1Bytes_stillDecode() {
        val photos = listOf(ArchivePhoto("p1", "a.jpg", "설명", byteArrayOf(1, 2, 3, 4)))
        val legacy = legacyEncodeArchive(listOf(memo1, memo2), photos)
        val decoded = ArchiveCodec.decodeArchive(legacy)
        assertEquals(listOf(memo1, memo2), decoded.memos)
        assertEquals(1, decoded.photos.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decoded.photos[0].bytes)
        assertTrue(decoded.memos.all { it.lockHash == null && it.lockIterations == 0 })
    }

    @Test
    fun memoCodec_invalidLockIterations_rejected() {
        val bad = memo1.copy(lockSalt = "s", lockHash = "h", lockIterations = -5)
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(bad)) }
    }

    // ---------- v1.2.0: 비밀번호 형식(lockDigits) + v1.1.0(v2) 하위 호환 ----------

    /** v1.1.0 의 옛 직렬화 형식(SMEMO2, lockDigits 없음)을 테스트에서 직접 만든다 */
    private fun legacyWriteMemoV2Body(out: DataOutputStream, m: MemoRecord) {
        legacyWriteString(out, m.id)
        legacyWriteString(out, m.title)
        legacyWriteString(out, m.body)
        out.writeInt(m.tags.size)
        for (t in m.tags) legacyWriteString(out, t)
        out.writeBoolean(m.pinned)
        out.writeBoolean(m.isSecret)
        out.writeLong(m.createdAt)
        out.writeLong(m.updatedAt)
        out.writeInt(m.photos.size)
        for (p in m.photos) {
            legacyWriteString(out, p.id)
            legacyWriteString(out, p.fileName)
            legacyWriteString(out, p.caption)
        }
        var flags = 0
        if (m.lockSalt != null) flags = flags or 1
        if (m.lockHash != null) flags = flags or 2
        if (m.lockHint != null) flags = flags or 4
        out.writeInt(flags)
        if (m.lockSalt != null) legacyWriteString(out, m.lockSalt)
        if (m.lockHash != null) legacyWriteString(out, m.lockHash)
        out.writeInt(m.lockIterations)
        if (m.lockHint != null) legacyWriteString(out, m.lockHint)
    }

    private fun legacyEncodeMemoV2(m: MemoRecord): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMO2".toByteArray(StandardCharsets.US_ASCII))
            legacyWriteMemoV2Body(out, m)
        }
        return baos.toByteArray()
    }

    private fun legacyEncodeArchiveV2(memos: List<MemoRecord>, photos: List<ArchivePhoto>): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMOAR2".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(memos.size)
            for (m in memos) legacyWriteMemoV2Body(out, m)
            out.writeInt(photos.size)
            for (p in photos) {
                legacyWriteString(out, p.id)
                legacyWriteString(out, p.fileName)
                legacyWriteString(out, p.caption)
                out.writeInt(p.bytes.size)
                out.write(p.bytes)
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun memoCodec_roundTrip_lockDigitsFourAndLong() {
        val four = lockedMemo().copy(lockDigits = PinKeypad.FORMAT_FOUR_DIGITS)
        val decodedFour = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(four))
        assertEquals(four, decodedFour)
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, decodedFour.lockDigits)

        val long = lockedMemo().copy(lockDigits = PinKeypad.FORMAT_LONG)
        val decodedLong = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(long))
        assertEquals(long, decodedLong)
        assertEquals(PinKeypad.FORMAT_LONG, decodedLong.lockDigits)

        val unknown = memo1.copy(lockDigits = PinKeypad.FORMAT_UNKNOWN)
        assertEquals(PinKeypad.FORMAT_UNKNOWN, ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(unknown)).lockDigits)
    }

    @Test
    fun memoCodec_legacyV2Bytes_stillDecodeWithUnknownLockDigits() {
        val locked = lockedMemo().copy(lockDigits = PinKeypad.FORMAT_FOUR_DIGITS)
        val decoded = ArchiveCodec.decodeMemo(legacyEncodeMemoV2(locked))
        assertEquals(locked.lockSalt, decoded.lockSalt)
        assertEquals(locked.lockHash, decoded.lockHash)
        assertEquals(120_000, decoded.lockIterations)
        assertEquals("우리 집 강아지 이름", decoded.lockHint)
        // v1.1.0 파일에는 형식 정보가 없으므로 '모름'
        assertEquals(PinKeypad.FORMAT_UNKNOWN, decoded.lockDigits)
        assertEquals(locked.copy(lockDigits = PinKeypad.FORMAT_UNKNOWN), decoded)
    }

    @Test
    fun archiveCodec_legacyV2Bytes_stillDecode() {
        val locked = lockedMemo()
        val photos = listOf(ArchivePhoto("p1", "a.jpg", "설명", byteArrayOf(4, 5, 6)))
        val decoded = ArchiveCodec.decodeArchive(legacyEncodeArchiveV2(listOf(locked, memo2), photos))
        assertEquals(listOf(locked, memo2), decoded.memos)
        assertTrue(decoded.memos[0].hasIndividualLock)
        assertEquals(PinKeypad.FORMAT_UNKNOWN, decoded.memos[0].lockDigits)
        assertArrayEquals(byteArrayOf(4, 5, 6), decoded.photos[0].bytes)
    }

    @Test
    fun archiveCodec_roundTrip_lockDigitsWithPhotos() {
        val four = lockedMemo().copy(lockDigits = PinKeypad.FORMAT_FOUR_DIGITS)
        val long = lockedMemo().copy(id = "44444444-4444-4444-4444-444444444444", lockDigits = PinKeypad.FORMAT_LONG)
        val archive = ArchiveData(
            listOf(four, long, memo2),
            listOf(ArchivePhoto("p1", "a.jpg", "설명", byteArrayOf(1, 2)))
        )
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(archive))
        assertEquals(archive.memos, decoded.memos)
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, decoded.memos[0].lockDigits)
        assertEquals(PinKeypad.FORMAT_LONG, decoded.memos[1].lockDigits)
        assertEquals(PinKeypad.FORMAT_UNKNOWN, decoded.memos[2].lockDigits)
    }

    @Test
    fun memoCodec_outOfRangeLockDigits_rejected() {
        assertThrows(ArchiveFormatException::class.java) {
            ArchiveCodec.encodeMemo(memo1.copy(lockDigits = 99))
        }
        assertThrows(ArchiveFormatException::class.java) {
            ArchiveCodec.encodeMemo(memo1.copy(lockDigits = -2))
        }
        // 마지막 4바이트(lockDigits)를 범위 밖 값으로 바꿔치기하면 디코딩을 거부한다
        val bytes = ArchiveCodec.encodeMemo(lockedMemo().copy(lockDigits = PinKeypad.FORMAT_FOUR_DIGITS))
        bytes[bytes.size - 1] = 99
        assertThrows(ArchiveFormatException::class.java) { ArchiveCodec.decodeMemo(bytes) }
    }

    // ---------- v1.3.0: 카테고리 그룹(백업 아카이브 SMEMOAR4) ----------

    @Test
    fun archiveCodec_roundTrip_tagGroupsThroughBackupCrypto() {
        val groups = listOf(
            TagGroup("group-ac", "중요", listOf("가족", "카드")),
            TagGroup("group-all", "전체업무", listOf("가족", "travel"))
        )
        val archive = ArchiveData(
            listOf(lockedMemo(), memo2),
            listOf(ArchivePhoto("p1", "passport-front.jpg", "여권 앞면", byteArrayOf(1, 2, 3))),
            groups
        )
        val bytes = ArchiveCodec.encodeArchive(archive)
        // v1.5.5 아카이브 매직은 SMEMOAR6 (v1.4.7~v1.5.4 는 SMEMOAR5)
        assertEquals("SMEMOAR6", String(bytes, 0, 8, StandardCharsets.US_ASCII))
        val blob = BackupCrypto.encrypt(bytes, "backup-pw-v130".toCharArray(), 12_000)
        val decoded = ArchiveCodec.decodeArchive(BackupCrypto.decrypt(blob, "backup-pw-v130".toCharArray()))
        assertEquals(archive.memos, decoded.memos)
        assertEquals(groups, decoded.tagGroups)
    }

    @Test
    fun archiveCodec_legacyV1AndV2Backups_stillDecodeWithEmptyTagGroups() {
        val photos = listOf(ArchivePhoto("p1", "a.jpg", "설명", byteArrayOf(1, 2)))
        val v1 = ArchiveCodec.decodeArchive(legacyEncodeArchive(listOf(memo1, memo2), photos))
        assertEquals(listOf(memo1, memo2), v1.memos)
        assertTrue(v1.tagGroups.isEmpty())
        val v2 = ArchiveCodec.decodeArchive(legacyEncodeArchiveV2(listOf(lockedMemo(), memo2), photos))
        assertEquals(listOf(lockedMemo(), memo2), v2.memos)
        assertTrue(v2.tagGroups.isEmpty())
    }

    @Test
    fun archiveCodec_backupWithoutTagGroupsInNewFormat_decodesToEmptyGroups() {
        val archive = ArchiveData(listOf(memo1), emptyList())
        val decoded = ArchiveCodec.decodeArchive(ArchiveCodec.encodeArchive(archive))
        assertEquals(listOf(memo1), decoded.memos)
        assertTrue(decoded.tagGroups.isEmpty())
    }
}
