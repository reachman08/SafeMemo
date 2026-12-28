package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * v1.4.7 제목 옆 아이콘 — 순수 Kotlin 검증([MemoIcons])과 직렬화/하위 호환 테스트.
 * - 기본 아이콘 32개: 비어 있지 않고 서로 겹치지 않으며 모두 유효하다
 * - sanitize: 줄바꿈·제어문자·공백·양방향/제로폭 문자 제거, 8코드포인트 제한(이모지 반으로 안 자름)
 * - MemoRecord.icon 이 암호화 메모 파일(SMEMO4)과 백업(SMEMOAR5)에 그대로 왕복된다
 * - 옛 형식(SMEMO3 메모 · SMEMOAR4 백업)에는 icon 이 없으므로 ""(아이콘 없음)으로 읽힌다
 */
class MemoIconTest {

    private fun baseMemo(icon: String = "", id: String = "11111111-1111-1111-1111-111111111111") = MemoRecord(
        id = id,
        title = "인터넷 비밀번호",
        body = "본문",
        tags = listOf("업무"),
        pinned = false,
        isSecret = false,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_100_000L,
        photos = listOf(PhotoRef("p1", "a.jpg", "설명")),
        lockSalt = "c2FsdA",
        lockHash = "aGFzaA",
        lockIterations = 120_000,
        lockHint = "힌트",
        lockDigits = PinKeypad.FORMAT_FOUR_DIGITS,
        icon = icon
    )

    // ---------- 기본 아이콘 목록 ----------

    @Test
    fun curatedIcons_nonEmptyUniqueAndAllValid() {
        val icons = MemoIcons.CURATED
        assertEquals(32, icons.size)
        assertTrue(icons.all { it.isNotEmpty() })
        assertEquals(icons.size, icons.toSet().size)
        assertTrue(icons.all { MemoIcons.isValid(it) })
        assertTrue(icons.all { MemoIcons.sanitize(it) == it })
    }

    @Test
    fun curatedIcons_coverEverydayKinds() {
        val icons = MemoIcons.CURATED
        // 메일·인터넷·비밀번호·은행·쇼핑·업무·여행·건강·집
        listOf("📧", "🌐", "🔑", "🔐", "💳", "🏦", "🛒", "📝", "✈️", "🏥", "🏠", "⚙️").forEach {
            assertTrue("missing $it", it in icons)
        }
    }

    // ---------- sanitize / isValid ----------

    @Test
    fun sanitize_emptyOrNull_isEmpty() {
        assertEquals("", MemoIcons.sanitize(""))
        assertEquals("", MemoIcons.sanitize(null))
        assertEquals("", MemoIcons.sanitize("   \n\t  "))
        assertEquals("", MemoIcons.sanitize("\u200B\u202E"))
    }

    @Test
    fun sanitize_keepsOneEmojiAndStripsControlAndWhitespace() {
        assertEquals("📧", MemoIcons.sanitize("📧"))
        assertEquals("📧", MemoIcons.sanitize(" 📧 "))
        assertEquals("📧", MemoIcons.sanitize("📧\n"))
        assertEquals("📧", MemoIcons.sanitize("\u0000📧\r\t"))
        assertEquals("📧", MemoIcons.sanitize("📧\u202E\u2028\uFEFF"))
        assertEquals("📧🌐", MemoIcons.sanitize("📧 🌐"))
        // 변형 선택자가 붙은 이모지(☁️·❤️·✈️·⚙️)는 그대로 둔다
        listOf("☁️", "❤️", "✈️", "⚙️").forEach { assertEquals(it, MemoIcons.sanitize(it)) }
    }

    @Test
    fun sanitize_capsAtEightCodePoints_withoutSplittingEmoji() {
        val many = "🌐".repeat(12)
        val cleaned = MemoIcons.sanitize(many)
        assertEquals(8, cleaned.codePointCount(0, cleaned.length))
        assertEquals("🌐".repeat(8), cleaned)
        // 서로게이트 쌍(😀 = U+1F600)이 반으로 잘리지 않는다
        val smiles = MemoIcons.sanitize("😀".repeat(10))
        assertEquals("😀".repeat(8), smiles)
        assertEquals(16, smiles.length)
    }

    @Test
    fun isValid_onlyAcceptsCleanNonEmptyIcons() {
        assertTrue(MemoIcons.isValid("📧"))
        assertTrue(MemoIcons.isValid("☁️"))
        assertFalse(MemoIcons.isValid(""))
        assertFalse(MemoIcons.isValid("📧\n"))
        assertFalse(MemoIcons.isValid(" 📧"))
        assertFalse(MemoIcons.isValid("📧🌐🔑🔐🆔📱💻☁️⭐")) // 9개 > 8
    }

    @Test
    fun display_returnsCleanIconOrEmpty() {
        assertEquals("📧", MemoIcons.display("📧"))
        assertEquals("", MemoIcons.display(""))
        assertEquals("", MemoIcons.display(null))
        assertEquals("🔑", MemoIcons.display(" 🔑\n"))
    }

    // ---------- MemoRecord.icon 직렬화 왕복 ----------

    @Test
    fun memoCodec_roundTrip_withIcon() {
        val memo = baseMemo(icon = "📧")
        val bytes = ArchiveCodec.encodeMemo(memo)
        assertEquals("SMEMO4", String(bytes, 0, 6, StandardCharsets.US_ASCII))
        val decoded = ArchiveCodec.decodeMemo(bytes)
        assertEquals(memo, decoded)
        assertEquals("📧", decoded.icon)
        // 잠금 필드·사진·태그 등 나머지 필드도 그대로
        assertEquals(memo.lockHint, decoded.lockHint)
        assertEquals(memo.photos, decoded.photos)
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, decoded.lockDigits)
    }

    @Test
    fun memoCodec_roundTrip_withoutIcon_isEmptyString() {
        val memo = baseMemo(icon = "")
        assertEquals("", ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo)).icon)
    }

    @Test
    fun memoCodec_unsafeIconIsSanitizedOnSaveAndRead() {
        val memo = baseMemo(icon = " 📧\n\u202E ")
        val decoded = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(memo))
        assertEquals("📧", decoded.icon)
        // 저장할 때 정리된 값이 들어가므로 encode 결과는 깨끗한 아이콘을 가진 메모와 같다
        assertEquals(ArchiveCodec.encodeMemo(baseMemo(icon = "📧")).toList(), ArchiveCodec.encodeMemo(memo).toList())
    }

    @Test
    fun memoCodec_iconWithSecretMemoAndNoLockFields_roundTrips() {
        val secret = MemoRecord(
            id = "22222222-2222-2222-2222-222222222222",
            title = "비밀 메모",
            body = "본문",
            tags = emptyList(),
            pinned = true,
            isSecret = true,
            createdAt = 1L,
            updatedAt = 2L,
            photos = emptyList(),
            icon = "🔐"
        )
        val decoded = ArchiveCodec.decodeMemo(ArchiveCodec.encodeMemo(secret))
        assertEquals(secret, decoded)
        assertEquals("🔐", decoded.icon)
        assertTrue(decoded.isLocked)
    }

    // ---------- 백업 아카이브 왕복 + 옛 형식 하위 호환 ----------

    private fun writeStr(out: DataOutputStream, s: String) {
        val b = s.toByteArray(StandardCharsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
    }

    /** v1.4.6까지의 메모 형식(SMEMO3: 아이콘 없음) */
    private fun legacyWriteMemoV3(out: DataOutputStream, m: MemoRecord) {
        writeStr(out, m.id)
        writeStr(out, m.title)
        writeStr(out, m.body)
        out.writeInt(m.tags.size)
        for (t in m.tags) writeStr(out, t)
        out.writeBoolean(m.pinned)
        out.writeBoolean(m.isSecret)
        out.writeLong(m.createdAt)
        out.writeLong(m.updatedAt)
        out.writeInt(m.photos.size)
        for (p in m.photos) {
            writeStr(out, p.id)
            writeStr(out, p.fileName)
            writeStr(out, p.caption)
        }
        var flags = 0
        if (m.lockSalt != null) flags = flags or 1
        if (m.lockHash != null) flags = flags or 2
        if (m.lockHint != null) flags = flags or 4
        out.writeInt(flags)
        if (m.lockSalt != null) writeStr(out, m.lockSalt)
        if (m.lockHash != null) writeStr(out, m.lockHash)
        out.writeInt(m.lockIterations)
        if (m.lockHint != null) writeStr(out, m.lockHint)
        out.writeInt(m.lockDigits)
    }

    private fun legacyEncodeMemoV3(m: MemoRecord): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMO3".toByteArray(StandardCharsets.US_ASCII))
            legacyWriteMemoV3(out, m)
        }
        return baos.toByteArray()
    }

    /** v1.4.6까지의 백업 형식(SMEMOAR4: 카테고리 그룹 있음, 아이콘 없음) */
    private fun legacyEncodeArchiveV4(
        memos: List<MemoRecord>,
        photos: List<ArchivePhoto>,
        groups: List<TagGroup>
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write("SMEMOAR4".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(memos.size)
            for (m in memos) legacyWriteMemoV3(out, m)
            out.writeInt(photos.size)
            for (p in photos) {
                writeStr(out, p.id)
                writeStr(out, p.fileName)
                writeStr(out, p.caption)
                out.writeInt(p.bytes.size)
                out.write(p.bytes)
            }
            out.writeInt(groups.size)
            for (g in groups) {
                writeStr(out, g.id)
                writeStr(out, g.name)
                out.writeInt(g.tags.size)
                for (t in g.tags) writeStr(out, t)
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun archiveCodec_roundTrip_withIconsPhotosAndGroups() {
        val groups = listOf(TagGroup("group-work", "업무", listOf("업무", "비밀번호")))
        val archive = ArchiveData(
            memos = listOf(
                baseMemo(icon = "📧"),
                baseMemo(icon = "🌐", id = id2()).copy(isSecret = true, lockSalt = null, lockHash = null, lockIterations = 0, lockHint = null, lockDigits = PinKeypad.FORMAT_UNKNOWN),
                baseMemo(icon = "", id = id3()).copy(pinned = true)
            ),
            photos = listOf(ArchivePhoto("p1", "a.jpg", "설명", byteArrayOf(1, 2, 3))),
            tagGroups = groups
        )
        val bytes = ArchiveCodec.encodeArchive(archive)
        assertEquals("SMEMOAR6", String(bytes, 0, 8, StandardCharsets.US_ASCII))
        val blob = BackupCrypto.encrypt(bytes, "backup-icon-v147".toCharArray(), 12_000)
        val decoded = ArchiveCodec.decodeArchive(BackupCrypto.decrypt(blob, "backup-icon-v147".toCharArray()))
        assertEquals(archive.memos, decoded.memos)
        assertEquals(listOf("📧", "🌐", ""), decoded.memos.map { it.icon })
        assertEquals(groups, decoded.tagGroups)
        assertEquals(1, decoded.photos.size)
    }

    private fun id2() = "22222222-2222-2222-2222-222222222222"
    private fun id3() = "33333333-3333-3333-3333-333333333333"

    @Test
    fun legacyMemoV3_withoutIcon_decodesWithEmptyIcon() {
        val old = baseMemo(icon = "")
        val decoded = ArchiveCodec.decodeMemo(legacyEncodeMemoV3(old))
        assertEquals(old, decoded)
        assertEquals("", decoded.icon)
    }

    @Test
    fun legacyArchiveV4_withoutIcon_decodesWithEmptyIconsAndKeepsGroups() {
        val groups = listOf(TagGroup("group-ac", "중요", listOf("업무", "여행")))
        val photos = listOf(ArchivePhoto("p1", "a.jpg", "설명", byteArrayOf(9, 8, 7)))
        val legacy = legacyEncodeArchiveV4(listOf(baseMemo(icon = ""), baseMemo(icon = "", id = id2())), photos, groups)
        val decoded = ArchiveCodec.decodeArchive(legacy)
        assertEquals(listOf("", ""), decoded.memos.map { it.icon })
        assertEquals(groups, decoded.tagGroups)
        assertEquals(1, decoded.photos.size)
        assertEquals("a.jpg", decoded.photos[0].fileName)
        assertEquals("힌트", decoded.memos[0].lockHint)
        assertEquals(PinKeypad.FORMAT_FOUR_DIGITS, decoded.memos[0].lockDigits)
    }

    @Test
    fun legacyArchiveV4_withoutIcon_survivesBackupCryptoRoundTrip() {
        val legacy = legacyEncodeArchiveV4(listOf(baseMemo(icon = "")), emptyList(), emptyList())
        val blob = BackupCrypto.encrypt(legacy, "pw-12345678".toCharArray(), 12_000)
        val decoded = ArchiveCodec.decodeArchive(BackupCrypto.decrypt(blob, "pw-12345678".toCharArray()))
        assertEquals(1, decoded.memos.size)
        assertEquals("", decoded.memos[0].icon)
        assertTrue(decoded.tagGroups.isEmpty())
    }
}
