package com.jihoon.safememo

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.jihoon.safememo.core.AesGcm
import com.jihoon.safememo.core.ArchiveCodec
import com.jihoon.safememo.core.MemoOrder
import com.jihoon.safememo.core.MemoRecord
import com.jihoon.safememo.core.TagGroup
import com.jihoon.safememo.core.TagGroups
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 암호화 금고 저장소.
 *
 * - 마스터 키: Android Keystore (AES-256-GCM, alias "safememo_master_key_v1") — 휴대폰 밖으로 나가지 않는다.
 * - 메모: vault/memos/<id>.enc — ArchiveCodec.encodeMemo 로 직렬화한 뒤 AES-256-GCM 암호화.
 *   AAD = "memo:<id>" 로 묶어 파일을 다른 ID 로 바꿔치기하면 복호화가 거부된다.
 * - 사진: vault/photos/<id>.enc — 사진 바이트를 AES-256-GCM 암호화. AAD = "photo:<id>".
 *   복호화는 메모리에서만 하며 갤러리/공용 저장소에 절대 쓰지 않는다.
 * - 카테고리 그룹(v1.3.0+): vault/tag_groups.enc — 그룹 목록(ArchiveCodec.encodeTagGroups)을
 *   AES-256-GCM 암호화. AAD = "tag_groups". 그룹 이름·카테고리 이름도 암호문으로만 저장된다.
 * - 사용자 지정 메모 순서(v1.5.1+): vault/memo_order.enc — 메모 ID 순서(MemoOrder.encode)를
 *   AES-256-GCM 암호화. AAD = "memo_order". 어떤 메모 ID 도 평문으로 남지 않는다.
 *   파일이 없거나 손상되었으면 빈 목록을 돌려줘 기존 기본 정렬로 자연스럽게 돌아간다.
 * - 모든 파일은 매번 새 무작위 IV 로 암호화되고, 임시 파일에 쓴 뒤 원자적으로 교체한다.
 */
class VaultStore(context: Context) {
    private val context = context.applicationContext
    private val lock = Any()
    private val vaultDir = File(context.filesDir, "vault")
    private val memoDir = File(vaultDir, "memos").apply { mkdirs() }
    private val photoDir = File(vaultDir, "photos").apply { mkdirs() }
    private val tagGroupsFile = File(vaultDir, "tag_groups.enc")
    private val memoOrderFile = File(vaultDir, MemoOrder.FILE_NAME)

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun getOrCreateKey(): SecretKey = synchronized(lock) {
        val ks = keyStore()
        if (ks.containsAlias(ALIAS)) {
            (ks.getEntry(ALIAS, null) as KeyStore.SecretKeyEntry).secretKey
        } else {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .setUserAuthenticationRequired(false)
                    .build()
            )
            gen.generateKey()
        }
    }

    private fun aadMemo(id: String): ByteArray = "memo:$id".toByteArray(Charsets.UTF_8)
    private fun aadPhoto(id: String): ByteArray = "photo:$id".toByteArray(Charsets.UTF_8)
    private fun aadTagGroups(): ByteArray = "tag_groups".toByteArray(Charsets.UTF_8)
    private fun aadMemoOrder(): ByteArray = MemoOrder.AAD.toByteArray(Charsets.UTF_8)

    private fun memoFile(id: String) = File(memoDir, "$id.enc")
    private fun photoFile(id: String) = File(photoDir, "$id.enc")

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.outputStream().use { out ->
            out.write(bytes)
            out.flush()
            try {
                out.fd.sync()
            } catch (_: Throwable) {
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    // ---------- 메모 ----------

    fun saveMemo(memo: MemoRecord) {
        require(isSafeId(memo.id)) { "invalid memo id" }
        val plain = ArchiveCodec.encodeMemo(memo)
        val blob = AesGcm.encrypt(getOrCreateKey(), plain, aadMemo(memo.id))
        writeAtomic(memoFile(memo.id), blob)
    }

    fun loadMemos(): List<MemoRecord> {
        val out = mutableListOf<MemoRecord>()
        val files = memoDir.listFiles { f -> f.isFile && f.name.endsWith(".enc") } ?: return out
        val key = getOrCreateKey()
        for (f in files) {
            val id = f.name.removeSuffix(".enc")
            if (!isSafeId(id)) continue
            try {
                val plain = AesGcm.decrypt(key, f.readBytes(), aadMemo(id))
                val memo = ArchiveCodec.decodeMemo(plain)
                if (memo.id == id) out.add(memo)
            } catch (_: Throwable) {
                // 다른 키로 암호화되었거나 손상된 파일은 건너뛴다
            }
        }
        return out
    }

    fun deleteMemo(id: String) {
        if (isSafeId(id)) memoFile(id).delete()
    }

    // ---------- 사진 ----------

    fun savePhoto(id: String, bytes: ByteArray) {
        require(isSafeId(id)) { "invalid photo id" }
        val blob = AesGcm.encrypt(getOrCreateKey(), bytes, aadPhoto(id))
        writeAtomic(photoFile(id), blob)
    }

    fun readPhoto(id: String): ByteArray {
        require(isSafeId(id)) { "invalid photo id" }
        val blob = photoFile(id).readBytes()
        return AesGcm.decrypt(getOrCreateKey(), blob, aadPhoto(id))
    }

    fun deletePhoto(id: String) {
        if (isSafeId(id)) photoFile(id).delete()
    }

    fun photoExists(id: String): Boolean = isSafeId(id) && photoFile(id).isFile

    /** 어떤 메모에서도 참조하지 않는 사진 파일 정리 (고아 파일 삭제) */
    fun deleteOrphanPhotos(referenced: Set<String>) {
        val files = photoDir.listFiles { f -> f.isFile } ?: return
        for (f in files) {
            val name = f.name
            if (name.endsWith(".tmp")) {
                f.delete()
                continue
            }
            val id = name.removeSuffix(".enc")
            if (id !in referenced) f.delete()
        }
    }

    // ---------- 카테고리 그룹 (v1.3.0+) ----------

    fun saveTagGroups(groups: List<TagGroup>) {
        val plain = ArchiveCodec.encodeTagGroups(groups)
        val blob = AesGcm.encrypt(getOrCreateKey(), plain, aadTagGroups())
        writeAtomic(tagGroupsFile, blob)
    }

    /** 저장된 그룹 목록. 파일이 없거나(v1.2.0 이하에서 업데이트) 손상되었으면 빈 목록. */
    fun loadTagGroups(): List<TagGroup> {
        if (!tagGroupsFile.isFile) return emptyList()
        return try {
            val plain = AesGcm.decrypt(getOrCreateKey(), tagGroupsFile.readBytes(), aadTagGroups())
            TagGroups.normalizeAll(ArchiveCodec.decodeTagGroups(plain))
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // ---------- 사용자 지정 메모 순서 (v1.5.1+) ----------

    /**
     * 사용자가 끌어서 정한 메모 순서를 암호화해 저장한다.
     * 저장 전에 지금 vault 에 없는(지워진) 메모 ID 는 조용히 정리한다.
     */
    fun saveMemoOrder(order: List<String>) {
        val existing = memoDir.listFiles { f -> f.isFile && f.name.endsWith(".enc") }
            ?.mapNotNull { f -> f.name.removeSuffix(".enc").takeIf { isSafeId(it) } }
            ?.toSet() ?: emptySet()
        val clean = MemoOrder.prune(order, existing)
        val plain = MemoOrder.encode(clean)
        val blob = AesGcm.encrypt(getOrCreateKey(), plain, aadMemoOrder())
        writeAtomic(memoOrderFile, blob)
    }

    /** 저장된 사용자 지정 순서. 파일이 없거나(이전 버전에서 업데이트) 손상되었으면 빈 목록 → 기본 정렬. */
    fun loadMemoOrder(): List<String> {
        if (!memoOrderFile.isFile) return emptyList()
        return try {
            val plain = AesGcm.decrypt(getOrCreateKey(), memoOrderFile.readBytes(), aadMemoOrder())
            MemoOrder.normalize(MemoOrder.decode(plain))
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun clearAllData() {
        memoDir.listFiles()?.forEach { it.delete() }
        photoDir.listFiles()?.forEach { it.delete() }
        tagGroupsFile.delete()
        memoOrderFile.delete()
    }

    companion object {
        const val ALIAS = "safememo_master_key_v1"

        /** 파일 이름으로 쓰이는 ID 안전성 검사 (경로 이탈 차단) — 카테고리 그룹 ID 도 같은 규칙 */
        fun isSafeId(id: String): Boolean {
            if (id.isEmpty() || id.length > 64) return false
            if (id.contains("..")) return false
            return id.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '-' || it == '_' }
        }
    }
}
