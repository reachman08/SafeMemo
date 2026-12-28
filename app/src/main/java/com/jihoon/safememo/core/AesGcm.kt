package com.jihoon.safememo.core

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 암호문 형식이 손상되었을 때 발생 */
class CryptoFormatException(message: String) : Exception(message)

/**
 * AES-256-GCM 인증 암호화 (순수 JVM / Android 공용).
 *
 * 파일 형식: [1바이트 버전=1][1바이트 IV 길이=12][IV(12)][암호문 + GCM 태그(16)]
 * - IV 는 매번 새로 무작위 생성된다.
 * - AAD(추가 인증 데이터)로 파일 이름 등을 묶으면 다른 파일로 바꿔치기해도 복호화가 거부된다.
 * - Android Keystore 키(랜덤 IV 필수)와 일반 SecretKeySpec 모두에서 동작하도록
 *   IV 를 Cipher 가 생성하게 한다.
 */
object AesGcm {
    private const val VERSION: Byte = 1
    const val IV_SIZE = 12
    const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8

    fun encrypt(key: SecretKey, plaintext: ByteArray, aad: ByteArray? = null): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
        if (iv.size != IV_SIZE) throw CryptoFormatException("Unexpected IV size: ${iv.size}")
        val out = ByteArray(2 + IV_SIZE + ciphertext.size)
        out[0] = VERSION
        out[1] = IV_SIZE.toByte()
        System.arraycopy(iv, 0, out, 2, IV_SIZE)
        System.arraycopy(ciphertext, 0, out, 2 + IV_SIZE, ciphertext.size)
        return out
    }

    /**
     * 복호화. 키가 다르거나, 암호문/IV/AAD 가 1비트라도 바뀌면
     * javax.crypto.AEADBadTagException 을 던진다.
     */
    fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray? = null): ByteArray {
        if (blob.size < 2 + IV_SIZE + TAG_BYTES) throw CryptoFormatException("암호문이 너무 짧습니다")
        if (blob[0] != VERSION) throw CryptoFormatException("지원하지 않는 암호화 버전입니다")
        val ivLen = blob[1].toInt() and 0xFF
        if (ivLen != IV_SIZE) throw CryptoFormatException("IV 길이가 올바르지 않습니다")
        val iv = blob.copyOfRange(2, 2 + IV_SIZE)
        val ciphertext = blob.copyOfRange(2 + IV_SIZE, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }
}
