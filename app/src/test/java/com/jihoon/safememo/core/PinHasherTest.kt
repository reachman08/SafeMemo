package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {

    @Test
    fun hasher_defaultIterations() {
        assertEquals(120_000, PinHasher.DEFAULT_ITERATIONS)
    }

    @Test
    fun isValidPin_rules() {
        assertTrue(PinHasher.isValidPin("1234"))
        assertTrue(PinHasher.isValidPin("12345"))
        assertTrue(PinHasher.isValidPin("123456"))
        assertTrue(PinHasher.isValidPin("0000"))
        assertFalse(PinHasher.isValidPin("123"))
        assertFalse(PinHasher.isValidPin("1234567"))
        assertFalse(PinHasher.isValidPin("12a4"))
        assertFalse(PinHasher.isValidPin(""))
        assertFalse(PinHasher.isValidPin("１２３４")) // 전각 숫자 거부
    }

    @Test
    fun createAndVerify_success() {
        val stored = PinHasher.create("482913", 5_000)
        assertEquals(5_000, stored.iterations)
        assertEquals(16, stored.salt.size)
        assertEquals(32, stored.hash.size)
        assertTrue(PinHasher.verify("482913", stored))
    }

    @Test
    fun verify_wrongPinFails() {
        val stored = PinHasher.create("482913", 5_000)
        assertFalse(PinHasher.verify("482914", stored))
        assertFalse(PinHasher.verify("4829", stored))
        assertFalse(PinHasher.verify("", stored))
        assertFalse(PinHasher.verify("abcd", stored))
    }

    @Test
    fun samePinDifferentSalt_producesDifferentHash() {
        val a = PinHasher.create("1234", 5_000)
        val b = PinHasher.create("1234", 5_000)
        assertFalse(a.salt.contentEquals(b.salt))
        assertFalse(a.hash.contentEquals(b.hash))
        assertTrue(PinHasher.verify("1234", a))
        assertTrue(PinHasher.verify("1234", b))
    }

    @Test
    fun hash_isDeterministicForSameSaltAndIterations() {
        val salt = ByteArray(16) { it.toByte() }
        val h1 = PinHasher.hash("2468", salt, 3_000)
        val h2 = PinHasher.hash("2468", salt, 3_000)
        assertTrue(h1.contentEquals(h2))
        assertFalse(h1.contentEquals(PinHasher.hash("2468", salt, 3_001)))
    }

    @Test
    fun encodeDecode_roundTrip() {
        val stored = PinHasher.create("13579", 4_000)
        val encoded = PinHasher.encode(stored)
        assertTrue(encoded.startsWith("v1:4000:"))
        val decoded = PinHasher.decode(encoded)
        assertNotNull(decoded)
        assertEquals(stored, decoded)
        assertTrue(PinHasher.verify("13579", decoded!!))
    }

    @Test
    fun encodedString_doesNotContainPlaintextPin() {
        val stored = PinHasher.create("987654", 2_000)
        val encoded = PinHasher.encode(stored)
        assertFalse(encoded.contains("987654"))
    }

    @Test
    fun decode_rejectsInvalidStrings() {
        assertNull(PinHasher.decode(null))
        assertNull(PinHasher.decode(""))
        assertNull(PinHasher.decode("plaintext:1234"))
        assertNull(PinHasher.decode("v1:abc:AAAA:BBBB"))
        assertNull(PinHasher.decode("v1:100:AAAA:BBBB")) // iterations too low
        assertNull(PinHasher.decode("v2:5000:AAAA:BBBB"))
        assertNull(PinHasher.decode("v1:5000:!!!notbase64!!!:BBBB"))
        assertNull(PinHasher.decode("v1:5000:AAAA"))
    }

    @Test
    fun tamperedHash_isRejected() {
        val stored = PinHasher.create("1234", 2_000)
        val bad = stored.copy(hash = stored.hash.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() })
        assertFalse(PinHasher.verify("1234", bad))
    }
}
