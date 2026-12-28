package com.jihoon.safememo.core

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Cipher

/** 백업 파일 형식이 아니거나 손상된 경우 */
class BackupFormatException(message: String) : Exception(message)

/** 비밀번호가 틀렸거나 변조된 경우 */
class WrongBackupPasswordException : Exception("비밀번호가 틀렸거나 백업 파일이 손상되었습니다")

/**
 * 암호화 백업(.safememo) 파일 형식 (순수 JVM / Android 공용).
 *
 * 파일 헤더(36바이트) + 암호문:
 *   [0..5]   매직 "SFMBK1" (6바이트)
 *   [6..9]   버전 int = 1
 *   [10..13] PBKDF2 반복 횟수 int
 *   [14..29] 무작위 salt 16바이트
 *   [30..41] 무작위 nonce 12바이트
 *   [42..]   AES-256-GCM 암호문 + 16바이트 태그
 *
 * 키 = PBKDF2WithHmacSHA256(백업 비밀번호, salt, iterations, 256비트)
 * AAD  = 헤더 전체(매직~salt+nonce? nonce 제외, 매직~salt) → 헤더 변조도 인증으로 탐지.
 * Android Keystore 키는 휴대폰을 떠날 수 없으므로, 새 휴대폰 복원용 백업은
 * 사용자가 정한 비밀번호로 이 형식으로 암호화한다.
 */
object BackupCrypto {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'F'.code.toByte(), 'M'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 210_000
    const val SALT_BYTES = 16
    const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val HEADER_PREFIX = 6 + 4 + 4 + SALT_BYTES      // 30
    private const val HEADER_TOTAL = HEADER_PREFIX + NONCE_BYTES  // 42
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 5_000_000

    fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(plaintext: ByteArray, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        if (password.isEmpty()) throw BackupFormatException("백업 비밀번호가 비어 있습니다")
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) throw BackupFormatException("반복 횟수가 올바르지 않습니다")
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val header = ByteBuffer.allocate(HEADER_TOTAL)
            .put(MAGIC)
            .putInt(VERSION)
            .putInt(iterations)
            .put(salt)
            .put(nonce)
            .array()
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(header.copyOfRange(0, HEADER_PREFIX))
        val ct = cipher.doFinal(plaintext)
        val out = ByteArray(HEADER_TOTAL + ct.size)
        System.arraycopy(header, 0, out, 0, HEADER_TOTAL)
        System.arraycopy(ct, 0, out, HEADER_TOTAL, ct.size)
        return out
    }

    fun isBackupHeader(data: ByteArray): Boolean {
        if (data.size < HEADER_TOTAL) return false
        for (i in MAGIC.indices) if (data[i] != MAGIC[i]) return false
        return true
    }

    fun decrypt(backup: ByteArray, password: CharArray): ByteArray {
        if (password.isEmpty()) throw WrongBackupPasswordException()
        if (backup.size < HEADER_TOTAL + 16) throw BackupFormatException("백업 파일이 너무 짧습니다")
        for (i in MAGIC.indices) {
            if (backup[i] != MAGIC[i]) throw BackupFormatException("금고메모 백업 파일이 아닙니다")
        }
        val buf = ByteBuffer.wrap(backup, 6, HEADER_TOTAL - 6)
        val version = buf.int
        if (version != VERSION) throw BackupFormatException("지원하지 않는 백업 버전입니다")
        val iterations = buf.int
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) throw BackupFormatException("반복 횟수가 올바르지 않습니다")
        val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
        val nonce = ByteArray(NONCE_BYTES).also { buf.get(it) }
        val ct = backup.copyOfRange(HEADER_TOTAL, backup.size)
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(backup.copyOfRange(0, HEADER_PREFIX))
        return try {
            cipher.doFinal(ct)
        } catch (_: AEADBadTagException) {
            throw WrongBackupPasswordException()
        }
    }
}
