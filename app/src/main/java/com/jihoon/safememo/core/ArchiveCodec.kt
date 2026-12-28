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
 *   + 첨부 사진 메타데이터 { id, fileName, caption } 포함.
 * - ArchiveCodec: 백업 아카이브 평문 = 매직 "SMEMOAR1" + 메모 목록 + 사진(메타 + 원본 바이트) 목록
 *   (이 평문 전체를 BackupCrypto 로 AES-256-GCM 암호화해 .safememo 파일이 된다)
 *
 * 문자열은 [4바이트 길이][UTF-8 바이트] 로 저장해 길이 제한(65535)을 피한다.
 */
object ArchiveCodec {
    private const val MEMO_MAGIC = "SMEMO1"
    private const val ARCHIVE_MAGIC = "SMEMOAR1"
    private const val MAX_STRING_BYTES = 16 * 1024 * 1024
    private const val MAX_PHOTO_BYTES = 128 * 1024 * 1024
    private const val MAX_ITEMS = 200_000

    private class Reader(bytes: ByteArray) {
        private val bais = ByteArrayInputStream(bytes)
        val inp = DataInputStream(bais)

        fun consume(n: Int) {
            if (n < 0 || n > bais.available()) throw ArchiveFormatException("데이터가 잘렸거나 손상되었습니다")
        }

        fun readMagic(expected: String) {
            val magic = ByteArray(expected.length)
            consume(magic.size)
            inp.readFully(magic)
            if (String(magic, StandardCharsets.US_ASCII) != expected) {
                throw ArchiveFormatException("파일 형식이 맞지 않습니다")
            }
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

    private fun writeMemo(out: DataOutputStream, m: MemoRecord) {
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
    }

    private fun readMemo(r: Reader): MemoRecord {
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
        return MemoRecord(id, title, body, tags, pinned, isSecret, createdAt, updatedAt, photos)
    }

    // ---------- 메모 1개 ----------

    fun encodeMemo(memo: MemoRecord): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write(MEMO_MAGIC.toByteArray(StandardCharsets.US_ASCII))
            writeMemo(out, memo)
            out.flush()
        }
        return baos.toByteArray()
    }

    fun decodeMemo(bytes: ByteArray): MemoRecord {
        val r = Reader(bytes)
        r.readMagic(MEMO_MAGIC)
        return readMemo(r)
    }

    // ---------- 백업 아카이브 ----------

    fun encodeArchive(data: ArchiveData): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.write(ARCHIVE_MAGIC.toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(data.memos.size)
            for (m in data.memos) writeMemo(out, m)
            out.writeInt(data.photos.size)
            for (p in data.photos) {
                writeString(out, p.id)
                writeString(out, p.fileName)
                writeString(out, p.caption)
                if (p.bytes.size > MAX_PHOTO_BYTES) throw ArchiveFormatException("사진이 너무 큽니다")
                out.writeInt(p.bytes.size)
                out.write(p.bytes)
            }
            out.flush()
        }
        return baos.toByteArray()
    }

    fun decodeArchive(bytes: ByteArray): ArchiveData {
        val r = Reader(bytes)
        r.readMagic(ARCHIVE_MAGIC)
        val memoCount = r.readIntChecked(MAX_ITEMS)
        val memos = ArrayList<MemoRecord>(minOf(memoCount, 256))
        repeat(memoCount) { memos.add(readMemo(r)) }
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
        return ArchiveData(memos, photos)
    }
}

/** 백업 가져오기 시 기존 메모와 병합 (같은 ID 는 백업 내용으로 덮어씀, 순서 유지) */
object ArchiveMerger {
    fun merge(existing: List<MemoRecord>, incoming: List<MemoRecord>): List<MemoRecord> {
        val map = LinkedHashMap<String, MemoRecord>()
        for (m in existing) map[m.id] = m
        for (m in incoming) map[m.id] = m
        return map.values.toList()
    }
}
