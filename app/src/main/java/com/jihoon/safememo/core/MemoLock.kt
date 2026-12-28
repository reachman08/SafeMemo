package com.jihoon.safememo.core

import java.security.MessageDigest
import java.util.Base64

/**
 * 개별 메모 잠금(비밀번호) + 10분 빠른 확인 세션 — 순수 JVM 로직 (단위 테스트 가능).
 *
 * - 비밀번호 원문은 절대 저장하지 않는다.
 * - 무작위 16바이트 salt + PBKDF2WithHmacSHA256(기본 120,000회) → 32바이트 해시.
 * - MemoRecord 에는 lockSalt / lockHash 를 Base64(no padding) 문자열로, 반복 횟수를 lockIterations 로 나눠 저장한다.
 * - 세션(빠른 확인)은 메모리에서만 유지되는 절대 시각 타임스탬프(ms)로 판단한다.
 */
object MemoLock {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 64
    const val HINT_MAX_LENGTH = 60
    /** 빠른 확인으로 잠긴 메모를 여는 유지 시간: 10분 */
    const val SESSION_WINDOW_MS = 10 * 60 * 1000L
    const val DEFAULT_ITERATIONS = PinHasher.DEFAULT_ITERATIONS
    private const val MIN_ITERATIONS = 1_000
    private const val MAX_ITERATIONS = 5_000_000

    data class LockFields(
        val salt: String,
        val hash: String,
        val iterations: Int,
        val hint: String?
    )

    fun isValidPassword(password: String): Boolean =
        password.length in MIN_LENGTH..MAX_LENGTH && password.isNotBlank()

    /** 비밀번호 원문이 아니라 salt·해시·반복 횟수만 담는다 */
    fun create(password: String, hint: String? = null, iterations: Int = DEFAULT_ITERATIONS): LockFields {
        require(isValidPassword(password)) { "invalid password" }
        val salt = PinHasher.newSalt()
        val hash = PinHasher.hash(password, salt, iterations)
        val enc = Base64.getEncoder().withoutPadding()
        return LockFields(
            salt = enc.encodeToString(salt),
            hash = enc.encodeToString(hash),
            iterations = iterations,
            hint = normalizeHint(hint)
        )
    }

    /** 비어 있는 힌트는 null 로 저장한다 (빈 문자열 금지) */
    fun normalizeHint(hint: String?): String? =
        hint?.trim()?.takeIf { it.isNotEmpty() }?.take(HINT_MAX_LENGTH)

    fun verify(
        password: String,
        saltB64: String?,
        hashB64: String?,
        iterations: Int
    ): Boolean {
        if (password.isEmpty()) return false
        if (saltB64.isNullOrBlank() || hashB64.isNullOrBlank()) return false
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) return false
        return try {
            val dec = Base64.getDecoder()
            val salt = dec.decode(saltB64)
            val hash = dec.decode(hashB64)
            if (salt.size != PinHasher.SALT_BYTES || hash.size != PinHasher.HASH_BITS / 8) return false
            val candidate = PinHasher.hash(password, salt, iterations)
            MessageDigest.isEqual(candidate, hash)
        } catch (_: Throwable) {
            false
        }
    }

    fun verify(password: String, memo: MemoRecord): Boolean =
        verify(password, memo.lockSalt, memo.lockHash, memo.lockIterations)

    // ---------- 빠른 확인(세션) 판단 ----------

    /** sessionUntilMs(절대 시각 ms)이 nowMs 보다 미래면 아직 10분 해제 유지 중 */
    fun isSessionActive(sessionUntilMs: Long, nowMs: Long): Boolean =
        sessionUntilMs > nowMs && sessionUntilMs - nowMs <= SESSION_WINDOW_MS

    /** 남은 분 (올림, 0~10). 이미 끝났으면 0 */
    fun sessionRemainingMinutes(sessionUntilMs: Long, nowMs: Long): Int {
        val remain = sessionUntilMs - nowMs
        if (remain <= 0) return 0
        return ((remain + 59_999L) / 60_000L).toInt().coerceAtMost(10)
    }

    /** 확인 성공 시각 nowMs 기준으로 세션 만료 시각을 계산 */
    fun newSessionUntil(nowMs: Long): Long = nowMs + SESSION_WINDOW_MS
}
