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
    fun merger_overwritesSameIdAndKeepsOthers() {
        val newer = memo1.copy(title = "새 제목", updatedAt = 999L)
        val merged = ArchiveMerger.merge(listOf(memo1, memo2), listOf(newer))
        assertEquals(2, merged.size)
        assertEquals("새 제목", merged.first { it.id == memo1.id }.title)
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
}
