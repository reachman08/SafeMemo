package com.jihoon.safememo.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class AesGcmTest {

    private fun key(seed: Int = 1): SecretKey =
        SecretKeySpec(ByteArray(32) { ((it * 7 + seed) and 0xFF).toByte() }, "AES")

    private val plain = "금고메모 비밀 내용 🔒 Hello 123".toByteArray(Charsets.UTF_8)

    @Test
    fun roundTrip_withoutAad() {
        val k = key()
        val blob = AesGcm.encrypt(k, plain)
        assertArrayEquals(plain, AesGcm.decrypt(k, blob))
    }

    @Test
    fun roundTrip_withAad() {
        val k = key()
        val aad = "memo:abc-123".toByteArray(Charsets.UTF_8)
        val blob = AesGcm.encrypt(k, plain, aad)
        assertArrayEquals(plain, AesGcm.decrypt(k, blob, aad))
    }

    @Test
    fun roundTrip_emptyPlaintext() {
        val k = key()
        val blob = AesGcm.encrypt(k, ByteArray(0))
        assertArrayEquals(ByteArray(0), AesGcm.decrypt(k, blob))
    }

    @Test
    fun roundTrip_largePlaintext() {
        val k = key()
        val big = ByteArray(1_000_000) { (it * 13).toByte() }
        val blob = AesGcm.encrypt(k, big)
        assertArrayEquals(big, AesGcm.decrypt(k, blob))
    }

    @Test
    fun blobFormat_headerAndSize() {
        val blob = AesGcm.encrypt(key(), plain)
        assertEquals(1.toByte(), blob[0])
        assertEquals(12.toByte(), blob[1])
        // 2 + 12(IV) + plaintext + 16(tag)
        assertEquals(2 + 12 + plain.size + 16, blob.size)
    }

    @Test
    fun samePlaintextGetsUniqueIvAndCiphertext() {
        val k = key()
        val a = AesGcm.encrypt(k, plain)
        val b = AesGcm.encrypt(k, plain)
        assertFalse(a.contentEquals(b))
        val ivA = a.copyOfRange(2, 14)
        val ivB = b.copyOfRange(2, 14)
        assertFalse(ivA.contentEquals(ivB))
    }

    @Test
    fun wrongKey_isRejected() {
        val blob = AesGcm.encrypt(key(1), plain)
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(key(2), blob)
        }
    }

    @Test
    fun tamperedCiphertext_isRejected() {
        val k = key()
        val blob = AesGcm.encrypt(k, plain)
        val tampered = blob.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(k, tampered)
        }
    }

    @Test
    fun tamperedIv_isRejected() {
        val k = key()
        val blob = AesGcm.encrypt(k, plain)
        val tampered = blob.copyOf()
        tampered[5] = (tampered[5].toInt() xor 0x80).toByte()
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(k, tampered)
        }
    }

    @Test
    fun tamperedTag_isRejected() {
        val k = key()
        val blob = AesGcm.encrypt(k, plain)
        val tampered = blob.copyOf()
        tampered[tampered.size - 16] = (tampered[tampered.size - 16].toInt() xor 0x01).toByte()
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(k, tampered)
        }
    }

    @Test
    fun aadMismatch_isRejected() {
        val k = key()
        val blob = AesGcm.encrypt(k, plain, "photo:1".toByteArray())
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(k, blob, "photo:2".toByteArray())
        }
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(k, blob)
        }
    }

    @Test
    fun missingAad_whenEncryptedWithAad_isRejected() {
        val k = key()
        val blob = AesGcm.encrypt(k, plain, "memo:x".toByteArray())
        assertThrows(AEADBadTagException::class.java) {
            AesGcm.decrypt(k, blob, null)
        }
    }

    @Test
    fun shortBlob_throwsFormatException() {
        assertThrows(CryptoFormatException::class.java) {
            AesGcm.decrypt(key(), byteArrayOf(1, 12, 0, 0))
        }
    }

    @Test
    fun badVersion_throwsFormatException() {
        val blob = AesGcm.encrypt(key(), plain)
        blob[0] = 9
        assertThrows(CryptoFormatException::class.java) {
            AesGcm.decrypt(key(), blob)
        }
    }

    @Test
    fun badIvLength_throwsFormatException() {
        val blob = AesGcm.encrypt(key(), plain)
        blob[1] = 16
        assertThrows(CryptoFormatException::class.java) {
            AesGcm.decrypt(key(), blob)
        }
    }

    @Test
    fun ciphertextDoesNotContainPlaintext() {
        val blob = AesGcm.encrypt(key(), plain)
        val asText = String(blob, Charsets.ISO_8859_1)
        assertFalse(asText.contains("금고메모"))
        assertTrue(blob.size > plain.size)
    }
}
