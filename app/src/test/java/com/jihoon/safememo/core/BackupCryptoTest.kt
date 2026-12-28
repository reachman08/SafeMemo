package com.jihoon.safememo.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {

    private val iterations = 12_000 // 테스트 속도를 위해 최소 허용치(10,000) 이상의 작은 값 사용

    private val originalArchive = ArchiveData(
        memos = listOf(
            MemoRecord(
                id = "m-1", title = "여권 사진", body = "내용 \uD83D\uDD12 unicode ✓",
                tags = listOf("가족", "travel"), pinned = true, isSecret = true,
                createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_500_000L,
                photos = listOf(PhotoRef("p-1", "passport.jpg", "여권 앞면 설명 \uD83D\uDCD8"))
            ),
            MemoRecord(
                id = "m-2", title = "사진 없는 메모", body = "본문만",
                tags = emptyList(), pinned = false, isSecret = false,
                createdAt = 10L, updatedAt = 20L,
                photos = emptyList()
            )
        ),
        photos = listOf(ArchivePhoto("p-1", "passport.jpg", "여권 앞면 설명 \uD83D\uDCD8", byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)))
    )

    private val payload = ArchiveCodec.encodeArchive(originalArchive)

    private fun enc(password: String = "my-secret-pw-2026") =
        BackupCrypto.encrypt(payload, password.toCharArray(), iterations)

    @Test
    fun encryptDecrypt_roundTrip() {
        val blob = enc()
        val out = BackupCrypto.decrypt(blob, "my-secret-pw-2026".toCharArray())
        assertArrayEquals(payload, out)
    }

    @Test
    fun backupRestoreRoundTrip_preservesPhotoCaptionsTimestampsAndBytes() {
        val blob = enc()
        val restored = ArchiveCodec.decodeArchive(BackupCrypto.decrypt(blob, "my-secret-pw-2026".toCharArray()))
        assertEquals(originalArchive.memos, restored.memos)
        // 비밀 메모 여부(isSecret) 보존
        assertTrue(restored.memos[0].isSecret)
        assertFalse(restored.memos[1].isSecret)
        // 사진 설명(캡션)이 메모와 사진 양쪽 모두에서 그대로 복원된다
        assertEquals("여권 앞면 설명 \uD83D\uDCD8", restored.memos[0].photos[0].caption)
        assertEquals("passport.jpg", restored.memos[0].photos[0].fileName)
        assertEquals("여권 앞면 설명 \uD83D\uDCD8", restored.photos[0].caption)
        // 만든 시각 / 저장 시각 보존
        assertEquals(1_700_000_000_000L, restored.memos[0].createdAt)
        assertEquals(1_700_000_500_000L, restored.memos[0].updatedAt)
        // 사진 바이트 보존
        assertArrayEquals(originalArchive.photos[0].bytes, restored.photos[0].bytes)
    }

    @Test
    fun roundTrip_unicodePasswordAndEmptyPayload() {
        val pwd = "한국어비밀번호🔒パスワード".toCharArray()
        val blob = BackupCrypto.encrypt(ByteArray(0), pwd, iterations)
        assertArrayEquals(ByteArray(0), BackupCrypto.decrypt(blob, pwd))
    }

    @Test
    fun header_layoutIsAsDocumented() {
        val blob = enc()
        assertTrue(BackupCrypto.isBackupHeader(blob))
        assertEquals("SFMBK1", String(blob.copyOfRange(0, 6), Charsets.US_ASCII))
        // 6(magic) + 4(ver) + 4(iter) + 16(salt) + 12(nonce) + payload + 16(tag)
        assertEquals(42 + payload.size + 16, blob.size)
    }

    @Test
    fun wrongPassword_isRejected() {
        val blob = enc()
        assertThrows(WrongBackupPasswordException::class.java) {
            BackupCrypto.decrypt(blob, "wrong-password-123".toCharArray())
        }
    }

    @Test
    fun emptyPassword_isRejected() {
        assertThrows(BackupFormatException::class.java) {
            BackupCrypto.encrypt(payload, "".toCharArray(), iterations)
        }
        val blob = enc()
        assertThrows(WrongBackupPasswordException::class.java) {
            BackupCrypto.decrypt(blob, "".toCharArray())
        }
    }

    @Test
    fun tamperedCiphertext_isRejected() {
        val blob = enc()
        val tampered = blob.copyOf()
        tampered[tampered.size - 5] = (tampered[tampered.size - 5].toInt() xor 0x01).toByte()
        assertThrows(WrongBackupPasswordException::class.java) {
            BackupCrypto.decrypt(tampered, "my-secret-pw-2026".toCharArray())
        }
    }

    @Test
    fun tamperedTag_isRejected() {
        val blob = enc()
        val tampered = blob.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()
        assertThrows(WrongBackupPasswordException::class.java) {
            BackupCrypto.decrypt(tampered, "my-secret-pw-2026".toCharArray())
        }
    }

    @Test
    fun tamperedSaltOrNonceOrIterations_isRejected() {
        val pwd = "my-secret-pw-2026".toCharArray()

        val saltTampered = enc().also { it[20] = (it[20].toInt() xor 0x01).toByte() }
        assertThrows(WrongBackupPasswordException::class.java) { BackupCrypto.decrypt(saltTampered, pwd) }

        val nonceTampered = enc().also { it[35] = (it[35].toInt() xor 0x01).toByte() }
        assertThrows(WrongBackupPasswordException::class.java) { BackupCrypto.decrypt(nonceTampered, pwd) }

        // 반복 횟수를 살짝 바꾸면(헤더 AAD + 키 유도 모두 달라짐) 거부되어야 한다
        val iterTampered = enc().also { it[13] = (it[13].toInt() + 1).toByte() }
        assertThrows(WrongBackupPasswordException::class.java) { BackupCrypto.decrypt(iterTampered, pwd) }
    }

    @Test
    fun corruptedMagic_throwsFormatException() {
        val blob = enc()
        blob[0] = 'X'.code.toByte()
        assertFalse(BackupCrypto.isBackupHeader(blob))
        assertThrows(BackupFormatException::class.java) {
            BackupCrypto.decrypt(blob, "my-secret-pw-2026".toCharArray())
        }
    }

    @Test
    fun unsupportedVersion_throwsFormatException() {
        val blob = enc()
        blob[9] = 2 // version = 2
        assertThrows(BackupFormatException::class.java) {
            BackupCrypto.decrypt(blob, "my-secret-pw-2026".toCharArray())
        }
    }

    @Test
    fun truncatedFile_throwsFormatException() {
        val blob = enc()
        assertThrows(BackupFormatException::class.java) {
            BackupCrypto.decrypt(blob.copyOfRange(0, 30), "my-secret-pw-2026".toCharArray())
        }
        // 본문(암호문)이 잘린 경우는 GCM 태그 불일치 → 비밀번호/손상 오류로 거부된다
        assertThrows(WrongBackupPasswordException::class.java) {
            BackupCrypto.decrypt(blob.copyOfRange(0, blob.size - 4), "my-secret-pw-2026".toCharArray())
        }
    }

    @Test
    fun randomSaltAndNonce_makeEachBackupUnique() {
        val a = enc()
        val b = enc()
        assertFalse(a.contentEquals(b))
        assertFalse(a.copyOfRange(14, 30).contentEquals(b.copyOfRange(14, 30))) // salt
        assertFalse(a.copyOfRange(30, 42).contentEquals(b.copyOfRange(30, 42))) // nonce
        assertArrayEquals(payload, BackupCrypto.decrypt(a, "my-secret-pw-2026".toCharArray()))
        assertArrayEquals(payload, BackupCrypto.decrypt(b, "my-secret-pw-2026".toCharArray()))
    }

    @Test
    fun iterationsBounds_areEnforced() {
        assertThrows(BackupFormatException::class.java) {
            BackupCrypto.encrypt(payload, "my-secret-pw-2026".toCharArray(), 9_999)
        }
        assertThrows(BackupFormatException::class.java) {
            BackupCrypto.encrypt(payload, "my-secret-pw-2026".toCharArray(), 5_000_001)
        }
    }

    @Test
    fun defaultIterations_is210k() {
        assertEquals(210_000, BackupCrypto.DEFAULT_ITERATIONS)
    }

    @Test
    fun ciphertextDoesNotLeakMemoTextOrCaption() {
        val blob = enc()
        val asText = String(blob, Charsets.ISO_8859_1)
        assertFalse(asText.contains("여권"))
        assertFalse(asText.contains("travel"))
        assertFalse(asText.contains("passport.jpg"))
        assertFalse(asText.contains("설명"))
    }
}
