package com.jihoon.safememo.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/** 아카이브/메모 파일 내용이 손상되었을 때 */
class ArchiveFormatException(message: String) : Exception(message)

/**
 * 메모/백업의 직렬화 (순수 JVM / Android 공용).
 *
 * - MemoCodec: 메모 1개 → 바이트 (Android Keystore AES-GCM 으로 감싸 파일로 저장)
 *   제목·본문·태그·고정 여부·비밀 메모 여부·만든 시각·저장 시각
 *   + 첨부 사진 메타데이터 { id, fileName, caption }
 *   + v1.1.0: 개별 메모 잠금 { lockSalt, lockHash, lockIterations, lockHint }
 * - ArchiveCodec: 백업 아카이브 평문 = 매직 + 메모 목록 + 사진(메타 + 원본 바이트) 목록
 *   (이 평문 전체를 BackupCrypto 로 AES-256-GCM 암호화해 .safememo 파일이 된다)
 *
 * 하위 호환:
 * - v1.0.0 메모/백업은 매직 "SMEMO1" / "SMEMOAR1" 이고 잠금 필드가 없다 → 그대로 읽어 잠금 필드는 null/0 으로 채운다.
 * - v1.1.0 부터는 "SMEMO2" / "SMEMOAR2" 로 쓰고, 사진 목록 뒤에 잠금 필드를 덧붙인다.
 * - v1.2.0 부터는 "SMEMO3" / "SMEMOAR3" 로 쓰고, 잠금 필드 뒤에 비밀번호 형식(lockDigits) 정수를 덧붙인다.
 *   v1.0.0 · v1.1.0 파일/백업은 그대로 읽는다(형식은 '모름'으로 채운다).
 * - v1.3.0 부터는 백업 아카이브만 "SMEMOAR4" 로 쓰고, 사진 목록 뒤에 카테고리 그룹 목록
 *   { id, name, tags[] } 을 덧붙인다. 메모 파일 형식은 v1.2.0("SMEMO3") 그대로다.
 *   v1.0.0~v1.2.0 백업(SMEMOAR1/2/3)은 그대로 읽고 그룹 목록은 빈 목록으로 채운다.
 * - v1.4.7 부터는 메모 파일만 "SMEMO4", 백업 아카이브는 "SMEMOAR5" 로 쓰고,
 *   메모마다 v1.2.0 형식(SMEMO3) 끝(잠금 형식 뒤)에 아이콘 문자열(MemoIcons.sanitize)을 덧붙인다.
 *   v1.0.0~v1.4.6 파일/백업(SMEMO1~3 · SMEMOAR1~4)은 그대로 읽고 아이콘은 ""(없음)으로 채운다.
 * - v1.5.5 부터는 백업 아카이브만 "SMEMOAR6" 로 쓰고, 카테고리 그룹 목록 뒤에
 *   사용자가 끌어서 정한 메모 순서(memoOrder: ID 목록)를 덧붙인다.
 *   v1.0.0~v1.5.4 백업(SMEMOAR1~5)은 그대로 읽고 메모 순서는 빈 목록(기본 정렬)으로 채운다.
 *   메모 파일 형식은 v1.4.7("SMEMO4") 그대로다.
 * - v1.5.6: 메모 ID 기반 그룹(TagGroup.memoIds)을 백업·복원에서도 보존한다.
 *   매직은 "SMEMOAR6" 그대로 두고, 메모 순서 뒤에 **선택적 확장** "MEMOIDS1" + 그룹별 { id, memoIds[] } 를 덧붙인다
 *   (memoIds 가 있는 그룹이 하나도 없으면 아예 쓰지 않아 v1.5.5 와 바이트가 같다).
 *   v1.5.5 디코더는 메모 순서 뒤의 꼬리 바이트를 읽지 않고 끝내므로 새 백업을 그대로 열 수 있고(그 땐 memoIds 빈 목록),
 *   v1.5.6 디코더는 "MEMOIDS1" 확장이 없거나 옛 백업(SMEMOAR1~6)이면 memoIds 를 빈 목록으로 채운다.
 * - 카테고리 그룹 저장 파일(vault/tag_groups.enc 평문)은 v1.5.6 부터 "TAGGRP2" 매직을 쓰고,
 *   그룹마다 { id, name, tags[], memoIds[] } 를 저장한다. 옛 "TAGGRP1" 파일은 memoIds 빈 목록으로 그대로 읽는다.
 *
 * 문자열은 [4바이트 길이][UTF-8 바이트] 로 저장해 길이 제한(65535)을 피한다.
 */
object ArchiveCodec {
    private const val MEMO_MAGIC_V1 = "SMEMO1"
    private const val MEMO_MAGIC_V2 = "SMEMO2"
    private const val MEMO_MAGIC_V3 = "SMEMO3"
    private const val MEMO_MAGIC_V4 = "SMEMO4"
    private const val ARCHIVE_MAGIC_V1 = "SMEMOAR1"
    private const val ARCHIVE_MAGIC_V2 = "SMEMOAR2"
    private const val ARCHIVE_MAGIC_V3 = "SMEMOAR3"
    private const val ARCHIVE_MAGIC_V4 = "SMEMOAR4"
    private const val ARCHIVE_MAGIC_V5 = "SMEMOAR5"
    private const val ARCHIVE_MAGIC_V6 = "SMEMOAR6"
    private const val TAG_GROUPS_MAGIC_V1 = "TAGGRP1"
    private const val TAG_GROUPS_MAGIC_V2 = "TAGGRP2"
    /** v1.5.6: SMEMOAR6 끝에 선택적으로 붙는 메모 ID 확장의 8바이트 표식 */
    private const val EXT_MEMO_IDS_MAGIC = "MEMOIDS1"
    private const val MAX_STRING_BYTES = 16 * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 128 * 1024 * 1024
    private const val MAX_ITEMS = 200_000
    private const val MAX_LOCK_ITERATIONS = 5_000_000
    private const val MIN_LOCK_DIGITS = -1
    private const val MAX_LOCK_DIGITS = 64

    private const val LOCK_FLAG_SALT = 1
    private const val LOCK_FLAG_HASH = 2
    private const val LOCK_FLAG_HINT = 4

    private class Reader(bytes: ByteArray) {
        private val bais = ByteArrayInputStream(bytes)
        val inp = DataInputStream(bais)

        fun consume(n: Int) {
            if (n < 0 || n > bais.available()) throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        }

        /** 매직을 읽고 어떤 형식인지 알려 준다. 알 수 없으면 예외 */
        fun readMagic(vararg expected: String) {
            consume(expected[0].length)
            val magic = ByteArray(expected[0].length)
            inp.readFully(magic)
            val s = String(magic, StandardCharsets.US_ASCII)
            if (s !in expected) throw ArchiveFormatException("파일 형식이 맞지 않습니다")
        }

        fun readString(): String {
            consume(4)
            val len = inp.readInt()
            if (len < 0 || len > MAX_STRING_BYTES) throw ArchiveFormatException("문자열 길이가 올바르지 않습니다")
            consume(len)
            val b = ByteArray(len)
            inp.readFully(b)
            return String(b, StandardCharsets.UTF_8)
        }

        fun readIntChecked(max: Int): Int {
            consume(4)
            val v = inp.readInt()
            if (v < 0 || v > max) throw ArchiveFormatException("개수가 올바르지 않습니다")
            return v
        }
    }

    private fun writeString(out: DataOutputStream, s: String) {
        val b = s.toByteArray(StandardCharsets.UTF_8)
        if (b.size > MAX_STRING_BYTES) throw ArchiveFormatException("문자열이 너무 깁니다")
        out.writeInt(b.size)
        out.write(b)
    }

    private fun writeMemoV3(out: DataOutputStream, m: MemoRecord) {
        writeString(out, m.id)
        writeString(out, m.title)
        writeString(out, m.body)
        out.writeInt(m.tags.size)
        for (t in m.tags) writeString(out, t)
        out.writeBoolean(m.pinned)
        out.writeBoolean(m.isSecret)
        out.writeLong(m.createdAt)
        out.writeLong(m.updatedAt)
        out.writeInt(m.photos.size)
        for (p in m.photos) {
            writeString(out, p.id)
            writeString(out, p.fileName)
            writeString(out, p.caption)
        }
        // v1.1.0 잠금 필드
        var flags = 0
        if (m.lockSalt != null) flags = flags or LOCK_FLAG_SALT
        if (m.lockHash != null) flags = flags or LOCK_FLAG_HASH
        if (m.lockHint != null) flags = flags or LOCK_FLAG_HINT
        out.writeInt(flags)
        if (m.lockSalt != null) writeString(out, m.lockSalt)
        if (m.lockHash != null) writeString(out, m.lockHash)
        out.writeInt(m.lockIterations)
        if (m.lockHint != null) writeString(out, m.lockHint)
        // v1.2.0 비밀번호 형식 (-1 모름 / 0 긴/문자 / 4 4자리 숫자)
        if (m.lockDigits < MIN_LOCK_DIGITS || m.lockDigits > MAX_LOCK_DIGITS) {
            throw ArchiveFormatException("잠금 형식이 올바르지 않습니다")
        }
        out.writeInt(m.lockDigits)
    }

    /** v1.4.7: SMEMO4 — v1.2.0 형식(SMEMO3) 끝에 정리된 아이콘 문자열을 덧붙인다 */
    private fun writeMemoV4(out: DataOutputStream, m: MemoRecord) {
        writeMemoV3(out, m)
        writeString(out, MemoIcons.sanitize(m.icon))
    }

    private fun readMemo(
        r: Reader,
        withLock: Boolean,
        withLockDigits: Boolean = false,
        withIcon: Boolean = false
    ): MemoRecord {
        val id = r.readString()
        val title = r.readString()
        val body = r.readString()
        val tagCount = r.readIntChecked(MAX_ITEMS)
        val tags = ArrayList<String>(minOf(tagCount, 64))
        repeat(tagCount) { tags.add(r.readString()) }
        r.consume(1 + 1 + 8 + 8 + 4)
        val pinned = r.inp.readBoolean()
        val isSecret = r.inp.readBoolean()
        val createdAt = r.inp.readLong()
        val updatedAt = r.inp.readLong()
        val photoCount = r.inp.readInt()
        if (photoCount < 0 || photoCount > MAX_ITEMS) throw ArchiveFormatException("사진 개수가 올바르지 않습니다")
        val photos = ArrayList<PhotoRef>(minOf(photoCount, 64))
        repeat(photoCount) {
            val pid = r.readString()
            val fileName = r.readString()
            val caption = r.readString()
            photos.add(PhotoRef(pid, fileName, caption))
        }
        if (!withLock) {
            return MemoRecord(id, title, body, tags, pinned, isSecret, createdAt, updatedAt, photos)
        }
        r.consume(4)
        val flags = r.inp.readInt()
        if (flags and (LOCK_FLAG_SALT or LOCK_FLAG_HASH or LOCK_FLAG_HINT).inv() != 0) {
            throw ArchiveFormatException("잠금 정보가 올바르지 않습니다")
        }
        val lockSalt = if (flags and LOCK_FLAG_SALT != 0) r.readString() else null
        val lockHash = if (flags and LOCK_FLAG_HASH != 0) r.readString() else null
        r.consume(4)
        val lockIterations = r.inp.readInt()
        if (lockIterations < 0 || lockIterations > MAX_LOCK_ITERATIONS) {
            throw ArchiveFormatException("잠금 반복 횟수가 올바르지 않습니다")
        }
        val lockHint = if (flags and LOCK_FLAG_HINT != 0) r.readString() else null
        var lockDigits = PinKeypad.FORMAT_UNKNOWN
        if (withLockDigits) {
            r.consume(4)
            lockDigits = r.inp.readInt()
            if (lockDigits < MIN_LOCK_DIGITS || lockDigits > MAX_LOCK_DIGITS) {
                throw ArchiveFormatException("잠금 형식이 올바르지 않습니다")
            }
        }
        // v1.4.7: SMEMO4/AR5 — 잠금 형식 뒤 아이콘. 옛 형식에는 없으므로 ""(아이콘 없음).
        val icon = if (withIcon) MemoIcons.sanitize(r.readString()) else ""
        return MemoRecord(
            id, title, body, tags, pinned, isSecret, createdAt, updatedAt, photos,
            lockSalt = lockSalt,
            lockHash = lockHash,
            lockIterations = lockIterations,
            lockHint = lockHint,
            lockDigits = lockDigits,
            icon = icon
        )
    }

    // ---------- 카테고리 그룹 (v1.3.0) ----------

    private fun writeGroup(out: DataOutputStream, g: TagGroup, withMemoIds: Boolean = false) {
        if (!TagGroups.isValidId(g.id)) throw ArchiveFormatException("그룹 ID가 올바르지 않습니다")
        if (g.name.isBlank()) throw ArchiveFormatException("그룹 이름이 비어 있습니다")
        if (g.tags.size > MAX_ITEMS) throw ArchiveFormatException("카테고리 개수가 올바르지 않습니다")
        writeString(out, g.id)
        writeString(out, g.name)
        out.writeInt(g.tags.size)
        for (t in g.tags) {
            if (t.isBlank()) throw ArchiveFormatException("카테고리 이름이 비어 있습니다")
            writeString(out, t)
        }
        if (withMemoIds) {
            val ids = TagGroups.normalizeMemoIds(g.memoIds)
            if (ids.size > MAX_ITEMS) throw ArchiveFormatException("메모 개수가 올바르지 않습니다")
            out.writeInt(ids.size)
            for (id in ids) {
                if (id.isBlank()) throw ArchiveFormatException("메모 ID가 올바르지 않습니다")
                writeString(out, id)
            }
        }
    }

    private fun readGroups(r: Reader, withMemoIds: Boolean = false): List<TagGroup> {
        val count = r.readIntChecked(MAX_ITEMS)
        val groups = ArrayList<TagGroup>(minOf(count, 32))
        repeat(count) {
            val id = r.readString()
            val name = r.readString()
            if (!TagGroups.isValidId(id)) throw ArchiveFormatException("그룹 ID가 올바르지 않습니다")
            if (name.isBlank()) throw ArchiveFormatException("그룹 이름이 비어 있습니다")
            val tagCount = r.readIntChecked(MAX_ITEMS)
            val tags = ArrayList<String>(minOf(tagCount, 32))
            repeat(tagCount) {
                val t = r.readString()
                if (t.isBlank()) throw ArchiveFormatException("카테고리 이름이 비어 있습니다")
                tags.add(t)
            }
            val memoIds: List<String> = if (withMemoIds) {
                val idCount = r.readIntChecked(MAX_ITEMS)
                val ids = ArrayList<String>(minOf(idCount, 64))
                repeat(idCount) {
                    val mid = r.readString().trim()
                    if (mid.isEmpty()) throw ArchiveFormatException("메모 ID가 올바르지 않습니다")
                    ids.add(mid)
                }
                TagGroups.normalizeMemoIds(ids)
            } else emptyList()
            groups.add(TagGroup(id = id, name = name, tags = tags, memoIds = memoIds))
        }
        return groups
    }

    /** 카테고리 그룹 저장 파일(vault/tag_groups.enc 평문) 직렬화 (v1.5.6: TAGGRP2 · memoIds 포함) */
    fun encodeTagGroups(groups: List<TagGroup>): ByteArray {
        if (groups.size > MAX_ITEMS) throw ArchiveFormatException("그룹 개수가 올바르지 않습니다")
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write(TAG_GROUPS_MAGIC_V2.toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(groups.size)
            for (g in groups) writeGroup(out, g, withMemoIds = true)
            out.flush()
        }
        return baos.toByteArray()
    }

    fun decodeTagGroups(bytes: ByteArray): List<TagGroup> {
        if (bytes.size < TAG_GROUPS_MAGIC_V1.length) throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        val r = Reader(bytes)
        r.readMagic(TAG_GROUPS_MAGIC_V1, TAG_GROUPS_MAGIC_V2)
        val magic = String(bytes, 0, TAG_GROUPS_MAGIC_V1.length, StandardCharsets.US_ASCII)
        return readGroups(r, withMemoIds = magic == TAG_GROUPS_MAGIC_V2)
    }

    // ---------- 메모 1개 ----------

    fun encodeMemo(memo: MemoRecord): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write(MEMO_MAGIC_V4.toByteArray(StandardCharsets.US_ASCII))
            writeMemoV4(out, memo)
            out.flush()
        }
        return baos.toByteArray()
    }

    fun decodeMemo(bytes: ByteArray): MemoRecord {
        if (bytes.size < MEMO_MAGIC_V3.length) throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        val r = Reader(bytes)
        r.readMagic(MEMO_MAGIC_V1, MEMO_MAGIC_V2, MEMO_MAGIC_V3, MEMO_MAGIC_V4)
        val magic = String(bytes, 0, MEMO_MAGIC_V3.length, StandardCharsets.US_ASCII)
        return readMemo(
            r,
            withLock = magic != MEMO_MAGIC_V1,
            withLockDigits = magic == MEMO_MAGIC_V3 || magic == MEMO_MAGIC_V4,
            withIcon = magic == MEMO_MAGIC_V4
        )
    }

    // ---------- 백업 아카이브 ----------

    fun encodeArchive(data: ArchiveData): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write(ARCHIVE_MAGIC_V6.toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(data.memos.size)
            for (m in data.memos) writeMemoV4(out, m)
            out.writeInt(data.photos.size)
            for (p in data.photos) {
                writeString(out, p.id)
                writeString(out, p.fileName)
                writeString(out, p.caption)
                if (p.bytes.size > MAX_PHOTO_BYTES) throw ArchiveFormatException("사진이 너무 큽니다")
                out.writeInt(p.bytes.size)
                out.write(p.bytes)
            }
            // v1.3.0: 카테고리 그룹 목록 (SMEMOAR6 본문에서는 예전 형식 그대로 — memoIds 는 아래 확장에 쓴다)
            if (data.tagGroups.size > MAX_ITEMS) throw ArchiveFormatException("그룹 개수가 올바르지 않습니다")
            out.writeInt(data.tagGroups.size)
            for (g in data.tagGroups) writeGroup(out, g, withMemoIds = false)
            // v1.5.5: 사용자 지정 메모 순서 (정리된 ID 만 저장)
            val order = MemoOrder.normalize(data.memoOrder)
            out.writeInt(order.size)
            for (id in order) writeString(out, id)
            // v1.5.6: 메모 ID 기반 그룹의 memoIds 확장 (비어 있는 그룹만 있으면 쓰지 않는다 → v1.5.5 와 같은 바이트)
            val memoIdGroups = data.tagGroups.filter { TagGroups.normalizeMemoIds(it.memoIds).isNotEmpty() }
            if (memoIdGroups.isNotEmpty()) {
                out.write(EXT_MEMO_IDS_MAGIC.toByteArray(StandardCharsets.US_ASCII))
                out.writeInt(memoIdGroups.size)
                for (g in memoIdGroups) {
                    if (!TagGroups.isValidId(g.id)) throw ArchiveFormatException("그룹 ID가 올바르지 않습니다")
                    writeString(out, g.id)
                    val ids = TagGroups.normalizeMemoIds(g.memoIds)
                    if (ids.size > MAX_ITEMS) throw ArchiveFormatException("메모 개수가 올바르지 않습니다")
                    out.writeInt(ids.size)
                    for (id in ids) {
                        if (id.isBlank()) throw ArchiveFormatException("메모 ID가 올바르지 않습니다")
                        writeString(out, id)
                    }
                }
            }
            out.flush()
        }
        return baos.toByteArray()
    }

    fun decodeArchive(bytes: ByteArray): ArchiveData {
        if (bytes.size < ARCHIVE_MAGIC_V3.length) throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        val r = Reader(bytes)
        r.readMagic(
            ARCHIVE_MAGIC_V1, ARCHIVE_MAGIC_V2, ARCHIVE_MAGIC_V3, ARCHIVE_MAGIC_V4, ARCHIVE_MAGIC_V5, ARCHIVE_MAGIC_V6
        )
        val magic = String(bytes, 0, ARCHIVE_MAGIC_V3.length, StandardCharsets.US_ASCII)
        val withLock = magic != ARCHIVE_MAGIC_V1
        val withLockDigits = magic == ARCHIVE_MAGIC_V3 || magic == ARCHIVE_MAGIC_V4 || magic == ARCHIVE_MAGIC_V5 || magic == ARCHIVE_MAGIC_V6
        val withIcon = magic == ARCHIVE_MAGIC_V5 || magic == ARCHIVE_MAGIC_V6
        val memoCount = r.readIntChecked(MAX_ITEMS)
        val memos = ArrayList<MemoRecord>(minOf(memoCount, 256))
        repeat(memoCount) { memos.add(readMemo(r, withLock, withLockDigits, withIcon)) }
        val photoCount = r.readIntChecked(MAX_ITEMS)
        val photos = ArrayList<ArchivePhoto>(minOf(photoCount, 256))
        repeat(photoCount) {
            val id = r.readString()
            val fileName = r.readString()
            val caption = r.readString()
            r.consume(4)
            val len = r.inp.readInt()
            if (len < 0 || len > MAX_PHOTO_BYTES) throw ArchiveFormatException("사진 길이가 올바르지 않습니다")
            r.consume(len)
            val b = ByteArray(len)
            r.inp.readFully(b)
            photos.add(ArchivePhoto(id, fileName, caption, b))
        }
        // v1.3.0+: 사진 목록 뒤 카테고리 그룹. 옛 백업(V1~V3)에는 없으므로 빈 목록.
        val tagGroups = if (magic == ARCHIVE_MAGIC_V4 || magic == ARCHIVE_MAGIC_V5 || magic == ARCHIVE_MAGIC_V6) readGroups(r) else emptyList()
        // v1.5.5: SMEMOAR6 에만 있는 사용자 지정 메모 순서. 옛 백업(V1~V5)에는 없으므로 빈 목록.
        val memoOrder = if (magic == ARCHIVE_MAGIC_V6) {
            val count = r.readIntChecked(MAX_ITEMS)
            val ids = ArrayList<String>(minOf(count, 256))
            val seen = HashSet<String>()
            repeat(count) {
                val id = r.readString().trim()
                if (MemoOrder.isValidId(id) && seen.add(id)) ids.add(id)
            }
            ids
        } else emptyList()
        // v1.5.6: SMEMOAR6 꼬리에 선택적으로 붙는 memoIds 확장. 없으면(옛 SMEMOAR6 · 옛 백업) 빈 목록 그대로.
        val memoIdsByGroup = HashMap<String, List<String>>()
        if (magic == ARCHIVE_MAGIC_V6 && r.inp.available() >= EXT_MEMO_IDS_MAGIC.length) {
            r.readMagic(EXT_MEMO_IDS_MAGIC)
            val groupCount = r.readIntChecked(MAX_ITEMS)
            repeat(groupCount) {
                val gid = r.readString()
                val idCount = r.readIntChecked(MAX_ITEMS)
                val ids = ArrayList<String>(minOf(idCount, 64))
                repeat(idCount) {
                    val mid = r.readString().trim()
                    if (mid.isEmpty()) throw ArchiveFormatException("메모 ID가 올바르지 않습니다")
                    ids.add(mid)
                }
                memoIdsByGroup[gid] = TagGroups.normalizeMemoIds(ids)
            }
        }
        val groupsWithMemoIds = if (memoIdsByGroup.isEmpty()) tagGroups else tagGroups.map { g ->
            val ids = memoIdsByGroup[g.id]
            if (ids == null) g else g.copy(memoIds = ids)
        }
        return ArchiveData(memos, photos, groupsWithMemoIds, memoOrder)
    }
}

/**
 * 백업 가져오기 시 기존 메모와 병합 (v1.5.5 부터 실제 규칙은 [MemoDedup.merge]).
 * 같은 ID 는 더 최근에 수정된(updatedAt 이 큰) 백업 내용만 반영하고, 내용이 같은 중복 메모는 추가하지 않는다.
 */
object ArchiveMerger {
    fun merge(existing: List<MemoRecord>, incoming: List<MemoRecord>): List<MemoRecord> =
        MemoDedup.merge(existing, incoming).merged
}
