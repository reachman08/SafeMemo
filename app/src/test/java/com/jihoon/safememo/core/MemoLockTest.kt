package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MemoLockTest {

    @Test
    fun isValidPassword_rules() {
        assertTrue(MemoLock.isValidPassword("1234"))
        assertTrue(MemoLock.isValidPassword("abcd"))
        assertTrue(MemoLock.isValidPassword("내 비밀번호"))
        assertFalse(MemoLock.isValidPassword("123"))
        assertFalse(MemoLock.isValidPassword(""))
        assertFalse(MemoLock.isValidPassword("    "))
        assertFalse(MemoLock.isValidPassword("a".repeat(65)))
        assertTrue(MemoLock.isValidPassword("a".repeat(64)))
    }

    @Test
    fun create_rejectsShortOrBlankPassword() {
        assertThrows(IllegalArgumentException::class.java) { MemoLock.create("123") }
        assertThrows(IllegalArgumentException::class.java) { MemoLock.create("   ") }
    }

    @Test
    fun create_storesOnlySaltAndHash() {
        val fields = MemoLock.create("1234", "내 생일", 5_000)
        assertEquals(5_000, fields.iterations)
        assertEquals(16, Base64.getDecoder().decode(fields.salt).size)
        assertEquals(32, Base64.getDecoder().decode(fields.hash).size)
        assertFalse(fields.salt.contains("1234"))
        assertFalse(fields.hash.contains("1234"))
        assertEquals("내 생일", fields.hint)
    }

    @Test
    fun createAndVerify_correctAndWrong() {
        val fields = MemoLock.create("open-sesame", null, 4_000)
        assertNull(fields.hint)
        assertTrue(MemoLock.verify("open-sesame", fields.salt, fields.hash, fields.iterations))
        assertFalse(MemoLock.verify("open-sesamf", fields.salt, fields.hash, fields.iterations))
        assertFalse(MemoLock.verify("OPEN-SESAME", fields.salt, fields.hash, fields.iterations))
        assertFalse(MemoLock.verify("", fields.salt, fields.hash, fields.iterations))
        assertFalse(MemoLock.verify("open-sesame", fields.salt, fields.hash, fields.iterations + 1))
    }

    @Test
    fun verify_rejectsMalformedStoredFields() {
        val fields = MemoLock.create("1234", null, 3_000)
        assertFalse(MemoLock.verify("1234", null, fields.hash, fields.iterations))
        assertFalse(MemoLock.verify("1234", fields.salt, null, fields.iterations))
        assertFalse(MemoLock.verify("1234", "not-base64!!", fields.hash, fields.iterations))
        assertFalse(MemoLock.verify("1234", fields.salt, fields.hash, 0))
        assertFalse(MemoLock.verify("1234", fields.salt, fields.hash, -1))
        assertFalse(MemoLock.verify("1234", fields.salt, fields.hash, 99_000_000))
    }

    @Test
    fun verify_tamperedHashFails() {
        val fields = MemoLock.create("1234", null, 3_000)
        val raw = Base64.getDecoder().decode(fields.hash)
        raw[0] = (raw[0].toInt() xor 1).toByte()
        val bad = Base64.getEncoder().withoutPadding().encodeToString(raw)
        assertFalse(MemoLock.verify("1234", fields.salt, bad, fields.iterations))
    }

    @Test
    fun samePasswordDifferentSalt_producesDifferentHash() {
        val a = MemoLock.create("1234", null, 3_000)
        val b = MemoLock.create("1234", null, 3_000)
        assertNotEquals(a.salt, b.salt)
        assertNotEquals(a.hash, b.hash)
        assertTrue(MemoLock.verify("1234", a.salt, a.hash, a.iterations))
        assertTrue(MemoLock.verify("1234", b.salt, b.hash, b.iterations))
    }

    @Test
    fun hint_normalization() {
        assertNull(MemoLock.normalizeHint(null))
        assertNull(MemoLock.normalizeHint(""))
        assertNull(MemoLock.normalizeHint("   "))
        assertEquals("우리 강아지", MemoLock.normalizeHint("  우리 강아지  "))
        assertEquals(60, MemoLock.normalizeHint("가".repeat(100))!!.length)
        assertEquals("힌트", MemoLock.create("1234", "  힌트  ", 2_000).hint)
    }

    @Test
    fun verifyAgainstMemoRecord() {
        val fields = MemoLock.create("mypass", "힌트", 2_000)
        val memo = MemoRecord(
            id = "id", title = "t", body = "b", tags = emptyList(), pinned = false, isSecret = false,
            createdAt = 1, updatedAt = 2, photos = emptyList(),
            lockSalt = fields.salt, lockHash = fields.hash, lockIterations = fields.iterations, lockHint = fields.hint
        )
        assertTrue(memo.hasIndividualLock)
        assertTrue(memo.isLocked)
        assertTrue(MemoLock.verify("mypass", memo))
        assertFalse(MemoLock.verify("wrong", memo))
    }

    @Test
    fun memoRecord_lockFlags() {
        val plain = MemoRecord("1", "t", "b", emptyList(), false, false, 1, 2, emptyList())
        assertFalse(plain.hasIndividualLock)
        assertFalse(plain.isLocked)
        val secret = plain.copy(isSecret = true)
        assertFalse(secret.hasIndividualLock)
        assertTrue(secret.isLocked)
        val fields = MemoLock.create("1234", null, 2_000)
        val locked = plain.copy(lockSalt = fields.salt, lockHash = fields.hash, lockIterations = fields.iterations)
        assertTrue(locked.hasIndividualLock)
        assertTrue(locked.isLocked)
    }

    // ---------- 10분 빠른 확인 세션 ----------

    @Test
    fun session_newSessionUntil_isTenMinutes() {
        assertEquals(10 * 60 * 1000L, MemoLock.SESSION_WINDOW_MS)
        assertEquals(1_000_000L + 600_000L, MemoLock.newSessionUntil(1_000_000L))
    }

    @Test
    fun session_activeWithinWindow_expiredAtOrAfter() {
        val now = 5_000_000L
        val until = MemoLock.newSessionUntil(now)
        assertTrue(MemoLock.isSessionActive(until, now))
        assertTrue(MemoLock.isSessionActive(until, now + 1))
        assertTrue(MemoLock.isSessionActive(until, until - 1))
        assertFalse(MemoLock.isSessionActive(until, until))
        assertFalse(MemoLock.isSessionActive(until, until + 1))
        assertFalse(MemoLock.isSessionActive(0L, now))
        assertFalse(MemoLock.isSessionActive(until, now - 10_000L))
    }

    @Test
    fun session_remainingMinutes_roundsUp() {
        val now = 1_000_000L
        val until = MemoLock.newSessionUntil(now)
        assertEquals(10, MemoLock.sessionRemainingMinutes(until, now))
        assertEquals(10, MemoLock.sessionRemainingMinutes(until, now + 1))
        assertEquals(9, MemoLock.sessionRemainingMinutes(until, now + 60_000L))
        assertEquals(1, MemoLock.sessionRemainingMinutes(until, now + 540_000L))
        assertEquals(1, MemoLock.sessionRemainingMinutes(until, until - 1))
        assertEquals(0, MemoLock.sessionRemainingMinutes(until, until))
        assertEquals(0, MemoLock.sessionRemainingMinutes(0L, now))
    }

    @Test
    fun session_clearedValueIsInactive() {
        // 세션 해제(0) · 정리 후에는 바로 잠김
        assertFalse(MemoLock.isSessionActive(0L, 123_456L))
        assertTrue(MemoLock.isSessionActive(MemoLock.newSessionUntil(123_456L), 123_456L))
    }
}
