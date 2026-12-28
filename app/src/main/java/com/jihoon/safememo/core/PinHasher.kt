package com.jihoon.safememo.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PIN 해시/검증 (순수 JVM / Android 공용).
 *
 * - PIN 원문은 절대 저장하지 않는다.
 * - 무작위 16바이트 salt + PBKDF2WithHmacSHA256(기본 120,000회) → 32바이트 해시.
 * - 저장 문자열 형식: v1:<iterations>:<base64 salt>:<base64 hash>
 */
object PinHasher {
    const val DEFAULT_ITERATIONS = 120_000
    const val SALT_BYTES = 16
    const val HASH_BITS = 256
    private const val PREFIX = "v1"

    data class StoredPin(val salt: ByteArray, val hash: ByteArray, val iterations: Int) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is StoredPin) return false
            return salt.contentEquals(other.salt) && hash.contentEquals(other.hash) && iterations == other.iterations
        }

        override fun hashCode(): Int {
            var r = salt.contentHashCode()
            r = 31 * r + hash.contentHashCode()
            r = 31 * r + iterations
            return r
        }
    }

    fun isValidPin(pin: String): Boolean =
        pin.length in 4..6 && pin.all { it in '0'..'9' }

    fun newSalt(): ByteArray {
        val salt = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(salt)
        return salt
    }

    fun hash(pin: String, salt: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, HASH_BITS)
        try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            return factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun create(pin: String, iterations: Int = DEFAULT_ITERATIONS): StoredPin {
        val salt = newSalt()
        return StoredPin(salt, hash(pin, salt, iterations), iterations)
    }

    /** 상수 시간 비교 */
    fun verify(pin: String, stored: StoredPin): Boolean {
        if (!isValidPin(pin)) return false
        val candidate = hash(pin, stored.salt, stored.iterations)
        return MessageDigest.isEqual(candidate, stored.hash)
    }

    fun encode(stored: StoredPin): String {
        val enc = Base64.getEncoder().withoutPadding()
        return "$PREFIX:${stored.iterations}:${enc.encodeToString(stored.salt)}:${enc.encodeToString(stored.hash)}"
    }

    fun decode(value: String?): StoredPin? {
        if (value.isNullOrBlank()) return null
        val parts = value.split(":")
        if (parts.size != 4 || parts[0] != PREFIX) return null
        return try {
            val iterations = parts[1].toInt()
            if (iterations < 1_000 || iterations > 5_000_000) return null
            val dec = Base64.getDecoder()
            val salt = dec.decode(parts[2])
            val hash = dec.decode(parts[3])
            if (salt.size != SALT_BYTES || hash.size != HASH_BITS / 8) return null
            StoredPin(salt, hash, iterations)
        } catch (_: Throwable) {
            null
        }
    }
}
