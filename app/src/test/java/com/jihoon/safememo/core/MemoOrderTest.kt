package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

/**
 * v1.5.1 사용자 지정 메모 순서 단위 테스트
 * - 저장된 순서가 없을 때 기본 정렬(고정 먼저 → 저장 시각 최신순)
 * - 사용자가 끈 순서 보존(고정보다 우선), 새 메모는 맨 위 최신순
 * - 지워진 ID 정리(prune) · 잘못된 ID/중복 정리(normalize)
 * - 전체 목록과 부분집합(전체 vs 📁 그룹 폴더) 안에서 위/아래 이동, 맨 위/맨 아래, 잘못된 이동 무시
 * - 암호화 저장용 직렬화 encode/decode 왕복·손상 거부
 * - 잠긴 메모(비밀 메모·개별 비밀번호)의 잠금 상태·카드 가림 규칙이 순서 이동으로 바뀌지 않음
 */
class MemoOrderTest {

    private fun memo(
        id: String,
        pinned: Boolean = false,
        updatedAt: Long = 1_700_000_000_000L,
        title: String = "메모 $id",
        body: String = "본문 $id",
        tags: List<String> = emptyList(),
        isSecret: Boolean = false,
        lockHash: String? = null
    ) = MemoRecord(
        id = id,
        title = title,
        body = body,
        tags = tags,
        pinned = pinned,
        isSecret = isSecret,
        createdAt = updatedAt - 1_000,
        updatedAt = updatedAt,
        photos = emptyList(),
        lockSalt = if (lockHash != null) "c2FsdA" else null,
        lockHash = lockHash,
        lockIterations = if (lockHash != null) 120_000 else 0
    )

    // ---------- 기본 정렬 ----------

    @Test
    fun applyOrder_emptySavedOrder_usesPinnedThenUpdatedAtDesc() {
        val a = memo("m-a", updatedAt = 300)
        val b = memo("m-b", pinned = true, updatedAt = 100)
        val c = memo("m-c", updatedAt = 200)
        val out = MemoOrder.applyOrder(listOf(a, b, c), emptyList())
        assertEquals(listOf("m-b", "m-a", "m-c"), out.map { it.id })
    }

    @Test
    fun applyOrder_emptyAndSingletonLists_areSafe() {
        assertTrue(MemoOrder.applyOrder(emptyList(), listOf("m-a")).isEmpty())
        val a = memo("m-a")
        assertEquals(listOf(a), MemoOrder.applyOrder(listOf(a), listOf("m-a")))
        assertEquals(listOf(a), MemoOrder.applyOrder(listOf(a), emptyList()))
    }

    // ---------- 사용자 지정 순서 ----------

    @Test
    fun applyOrder_keepsExactSavedCustomOrder_evenOverPinned() {
        // 📌 고정 메모가 있어도 사용자가 끌어 놓은 순서가 그대로 우선한다
        val a = memo("m-a", updatedAt = 300)
        val b = memo("m-b", pinned = true, updatedAt = 200)
        val c = memo("m-c", updatedAt = 100)
        val out = MemoOrder.applyOrder(listOf(a, b, c), listOf("m-c", "m-a", "m-b"))
        assertEquals(listOf("m-c", "m-a", "m-b"), out.map { it.id })
    }

    @Test
    fun applyOrder_newMemoNotInSavedOrder_appearsAtTopByUpdatedAtDesc() {
        val a = memo("m-a", updatedAt = 300)
        val b = memo("m-b", updatedAt = 200)
        val n1 = memo("m-n1", updatedAt = 900)
        val n2 = memo("m-n2", updatedAt = 800)
        val out = MemoOrder.applyOrder(listOf(a, b, n1, n2), listOf("m-b", "m-a"))
        // 새 메모 두 개가 최신순으로 맨 위, 그 뒤에 저장된 사용자 순서
        assertEquals(listOf("m-n1", "m-n2", "m-b", "m-a"), out.map { it.id })
    }

    @Test
    fun applyOrder_newMemoWithPinnedFlag_stillGoesTopGroup() {
        val a = memo("m-a", updatedAt = 300)
        val nPinned = memo("m-np", pinned = true, updatedAt = 100)
        val nPlain = memo("m-n", updatedAt = 900)
        val out = MemoOrder.applyOrder(listOf(a, nPinned, nPlain), listOf("m-a"))
        assertEquals(listOf("m-np", "m-n", "m-a"), out.map { it.id })
    }

    @Test
    fun applyOrder_ignoresIdsNotInMemos_andDuplicatesInSavedOrder() {
        val a = memo("m-a")
        val b = memo("m-b")
        val out = MemoOrder.applyOrder(listOf(a, b), listOf("gone", "m-b", "m-b", "m-a", "gone2"))
        assertEquals(listOf("m-b", "m-a"), out.map { it.id })
    }

    @Test
    fun applyOrder_doesNotMutateMemoObjects_returnsSameInstances() {
        val a = memo("m-a")
        val b = memo("m-b")
        val out = MemoOrder.applyOrder(listOf(a, b), listOf("m-b", "m-a"))
        assertSame(b, out[0])
        assertSame(a, out[1])
    }

    // ---------- normalize / prune ----------

    @Test
    fun normalize_trimsDropsInvalidAndDedupesKeepingFirstOrder() {
        val out = MemoOrder.normalize(
            listOf(" m-a ", "m-a", "", "  ", "bad/id", "..", "한글ID", "m_b", "m-c", "a".repeat(65), "m-b")
        )
        assertEquals(listOf("m-a", "m_b", "m-c", "m-b"), out)
    }

    @Test
    fun normalize_capsAtMaxOrderIds() {
        val many = (1..(MemoOrder.MAX_ORDER_IDS + 25)).map { "m-$it" }
        assertEquals(MemoOrder.MAX_ORDER_IDS, MemoOrder.normalize(many).size)
    }

    @Test
    fun prune_dropsDeletedMemoIdsCleanly() {
        val saved = listOf("m-a", "m-deleted", "m-b", "m-old", "m-c")
        val existing = listOf("m-c", "m-a", "m-b") // 존재 순서는 무관
        assertEquals(listOf("m-a", "m-b", "m-c"), MemoOrder.prune(saved, existing))
        assertEquals(emptyList<String>(), MemoOrder.prune(emptyList(), existing))
        assertEquals(emptyList<String>(), MemoOrder.prune(saved, emptyList()))
    }

    @Test
    fun prune_thenApplyOrder_omitsDeletedMemoAndKeepsRest() {
        val a = memo("m-a")
        val c = memo("m-c")
        val saved = listOf("m-b", "m-a", "m-c") // m-b 삭제됨
        val pruned = MemoOrder.prune(saved, listOf("m-a", "m-c"))
        assertEquals(listOf("m-a", "m-c"), pruned)
        assertEquals(listOf("m-a", "m-c"), MemoOrder.applyOrder(listOf(a, c), pruned).map { it.id })
    }

    // ---------- 전체 목록에서 이동 ----------

    @Test
    fun move_movesDownAndUpInFullList() {
        val order = listOf("A", "B", "C", "D")
        assertEquals(listOf("A", "C", "B", "D"), MemoOrder.move(order, "B", 2))
        assertEquals(listOf("A", "B", "D", "C"), MemoOrder.move(order, "D", 2))
        assertEquals(listOf("B", "A", "C", "D"), MemoOrder.moveUp(order, "B"))
        assertEquals(listOf("A", "C", "B", "D"), MemoOrder.moveDown(order, "B"))
    }

    @Test
    fun move_toTopAndBottom_andOutOfRangeClamps() {
        val order = listOf("A", "B", "C", "D")
        assertEquals(listOf("D", "A", "B", "C"), MemoOrder.move(order, "D", 0))
        assertEquals(listOf("B", "C", "D", "A"), MemoOrder.move(order, "A", 3))
        assertEquals(listOf("D", "A", "B", "C"), MemoOrder.move(order, "D", -99))
        assertEquals(listOf("B", "C", "D", "A"), MemoOrder.move(order, "A", 999))
    }

    @Test
    fun move_invalidAndNoOpMoves_returnSameOrder() {
        val order = listOf("A", "B", "C")
        assertEquals(order, MemoOrder.move(order, "ZZZ", 1))
        assertEquals(order, MemoOrder.move(order, "A", 0))
        assertEquals(order, MemoOrder.move(order, "B", 1))
        assertEquals(emptyList<String>(), MemoOrder.move(emptyList(), "A", 0))
        // 경계에서 위/아래 이동은 그대로
        assertEquals(order, MemoOrder.moveUp(order, "A"))
        assertEquals(order, MemoOrder.moveDown(order, "C"))
        assertEquals(order, MemoOrder.moveUp(order, "UNKNOWN"))
        assertEquals(order, MemoOrder.moveDown(order, "UNKNOWN"))
    }

    // ---------- 부분집합(전체 vs 📁 그룹 폴더) 안에서 이동 ----------

    @Test
    fun reorderVisible_changesOnlyVisibleSlotsAndKeepsHiddenMemosInPlace() {
        val full = listOf("A", "B", "C", "D", "E")
        val visible = listOf("B", "D")
        val out = MemoOrder.reorderVisible(full, visible, listOf("D", "B"))
        assertEquals(listOf("A", "D", "C", "B", "E"), out)
    }

    @Test
    fun moveInSubset_worksForGroupFolderSubset() {
        val full = listOf("A", "B", "C", "D", "E")
        val folder = listOf("B", "D", "E") // 📁 그룹 폴더에 보이는 메모
        // 폴더 안에서 E 를 맨 위로
        assertEquals(listOf("A", "E", "C", "B", "D"), MemoOrder.moveInSubset(full, folder, "E", 0))
        // 폴더 안에서 B 를 한 칸 아래로 (D 와 자리 교환)
        assertEquals(listOf("A", "D", "C", "B", "E"), MemoOrder.moveDownInSubset(full, folder, "B"))
        // 폴더 안에서 E 를 한 칸 위로
        assertEquals(listOf("A", "B", "C", "E", "D"), MemoOrder.moveUpInSubset(full, folder, "E"))
        // 그룹에 없는 메모는 무시
        assertEquals(full, MemoOrder.moveInSubset(full, folder, "A", 1))
    }

    @Test
    fun moveInSubset_boundariesAreNoOps() {
        val full = listOf("A", "B", "C", "D", "E")
        val folder = listOf("B", "D")
        assertEquals(full, MemoOrder.moveUpInSubset(full, folder, "B"))
        assertEquals(full, MemoOrder.moveDownInSubset(full, folder, "D"))
        assertEquals(full, MemoOrder.moveInSubset(full, emptyList(), "B", 0))
        assertEquals(full, MemoOrder.moveInSubset(full, folder, "B", 0))
    }

    @Test
    fun reorderVisible_invalidPermutationsAreSafeNoOp() {
        val full = listOf("A", "B", "C", "D")
        assertEquals(full, MemoOrder.reorderVisible(full, listOf("B", "D"), listOf("D", "A"))) // 다른 집합
        assertEquals(full, MemoOrder.reorderVisible(full, listOf("B", "D"), listOf("D"))) // 개수 불일치
        assertEquals(full, MemoOrder.reorderVisible(full, listOf("B", "B"), listOf("B", "B"))) // 중복 부분집합
        assertEquals(full, MemoOrder.reorderVisible(full, listOf("B", "Z"), listOf("Z", "B"))) // 전체에 없는 ID
        assertEquals(full, MemoOrder.reorderVisible(full, emptyList(), emptyList()))
    }

    @Test
    fun applyOrder_filteredSubset_matchesRelativeOrderOfFullList() {
        // 전체 5개 중 📁 그룹 폴더에 3개가 보이고, 새 메모 1개가 아직 저장 순서에 없다
        val a = memo("m-a", updatedAt = 100)
        val b = memo("m-b", updatedAt = 200)
        val c = memo("m-c", updatedAt = 300)
        val d = memo("m-d", updatedAt = 400)
        val e = memo("m-e", updatedAt = 500)
        val all = listOf(a, b, c, d, e)
        val saved = listOf("m-d", "m-b", "m-a", "m-e", "m-c")
        val full = MemoOrder.applyOrder(all, saved).map { it.id }
        assertEquals(listOf("m-d", "m-b", "m-a", "m-e", "m-c"), full)

        // '전체' 목록에 보이는 부분 (폴더에 든 b,d 는 제외)
        val rootMemos = listOf(a, c, e)
        val rootOrder = MemoOrder.applyOrder(rootMemos, saved).map { it.id }
        assertEquals(listOf("m-a", "m-e", "m-c"), rootOrder)
        // 부분집합 순서는 전체 순서의 부분수열과 같다
        assertEquals(rootOrder, full.filter { it in rootMemos.map { m -> m.id }.toSet() })

        // 새 메모가 들어오면 전체·폴더 모두 맨 위에 최신순
        val fresh = memo("m-new", updatedAt = 999)
        val all2 = all + fresh
        val full2 = MemoOrder.canonicalFullOrder(all2, saved)
        assertEquals("m-new", full2.first())
        assertEquals(listOf("m-d", "m-b"), MemoOrder.applyOrder(listOf(b, d), saved).map { it.id })
        assertEquals("m-new", MemoOrder.applyOrder(listOf(b, d, fresh), saved).first().id)
    }

    @Test
    fun dragWithinGroupFolder_updatesFullOrderAndRoundTripsThroughSavedOrder() {
        // 사용자 시나리오: 전체 순서 [A,B,C,D,E], 📁 폴더에 [B,D,E] → 폴더에서 E 를 맨 위로 끌어 놓음
        val memos = listOf(
            memo("A", updatedAt = 500),
            memo("B", updatedAt = 400),
            memo("C", updatedAt = 300),
            memo("D", updatedAt = 200),
            memo("E", updatedAt = 100)
        )
        var saved = listOf("A", "B", "C", "D", "E")
        val visible = listOf("B", "D", "E")
        val full = MemoOrder.canonicalFullOrder(memos, saved)
        val newVisible = listOf("E", "B", "D")
        saved = MemoOrder.reorderVisible(full, visible, newVisible)
        assertEquals(listOf("A", "E", "C", "B", "D"), saved)
        // 앱을 다시 시작해도(encode→decode) 폴더 안 순서·전체 순서가 그대로다
        val reloaded = MemoOrder.decode(MemoOrder.encode(saved))
        assertEquals(saved, reloaded)
        assertEquals(listOf("A", "E", "C", "B", "D"), MemoOrder.applyOrder(memos, reloaded).map { it.id })
        // 폴더 안에서 보면 [E,B,D]
        val folder = memos.filter { it.id in visible }
        assertEquals(listOf("E", "B", "D"), MemoOrder.applyOrder(folder, reloaded).map { it.id })
    }

    // ---------- 직렬화 ----------

    @Test
    fun encodeDecode_roundTrip_preservesOrder() {
        val order = listOf("m-a", "550e8400-e29b-41d4-a716-446655440000", "m_c", "m-1")
        val bytes = MemoOrder.encode(order)
        assertEquals("MEMORD1", String(bytes, 0, 7, StandardCharsets.US_ASCII))
        assertEquals(order, MemoOrder.decode(bytes))
    }

    @Test
    fun encodeDecode_emptyAndSanitized() {
        assertEquals(emptyList<String>(), MemoOrder.decode(MemoOrder.encode(emptyList())))
        val bytes = MemoOrder.encode(listOf(" m-a ", "bad/id", "m-a", "m-b"))
        assertEquals(listOf("m-a", "m-b"), MemoOrder.decode(bytes))
    }

    @Test
    fun decode_rejectsCorruptData() {
        assertThrows(ArchiveFormatException::class.java) { MemoOrder.decode(ByteArray(0)) }
        assertThrows(ArchiveFormatException::class.java) { MemoOrder.decode("NOTMAGC1".toByteArray() + ByteArray(8)) }
        val good = MemoOrder.encode(listOf("m-a", "m-b"))
        assertThrows(ArchiveFormatException::class.java) { MemoOrder.decode(good.copyOfRange(0, good.size - 2)) }

        // 잘못된 ID 가 들어 있으면 거부
        val badId = ByteArrayOutputStream()
        DataOutputStream(badId).use { out ->
            out.write("MEMORD1".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(1)
            val b = "../evil".toByteArray(StandardCharsets.UTF_8)
            out.writeInt(b.size)
            out.write(b)
        }
        assertThrows(ArchiveFormatException::class.java) { MemoOrder.decode(badId.toByteArray()) }

        // 말도 안 되게 큰 개수·길이 거부
        val hugeCount = ByteArrayOutputStream()
        DataOutputStream(hugeCount).use { out ->
            out.write("MEMORD1".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(MemoOrder.MAX_ORDER_IDS + 1)
        }
        assertThrows(ArchiveFormatException::class.java) { MemoOrder.decode(hugeCount.toByteArray()) }

        val hugeLen = ByteArrayOutputStream()
        DataOutputStream(hugeLen).use { out ->
            out.write("MEMORD1".toByteArray(StandardCharsets.US_ASCII))
            out.writeInt(1)
            out.writeInt(999_999)
        }
        assertThrows(ArchiveFormatException::class.java) { MemoOrder.decode(hugeLen.toByteArray()) }
    }

    @Test
    fun encodeDecode_withAesGcm_aadKeepsOrderEncryptedAndBound() {
        // VaultStore 가 쓰는 방식 그대로: MemoOrder.encode 평문을 AesGcm + AAD "memo_order" 로 감싼다
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val plain = MemoOrder.encode(listOf("m-a", "m-b"))
        val blob = AesGcm.encrypt(key, plain, MemoOrder.AAD.toByteArray(StandardCharsets.UTF_8))
        // 암호문에는 평문 ID 가 그대로 드러나지 않는다
        val asText = String(blob, StandardCharsets.ISO_8859_1)
        assertFalse(asText.contains("m-a"))
        assertEquals(listOf("m-a", "m-b"), MemoOrder.decode(AesGcm.decrypt(key, blob, MemoOrder.AAD.toByteArray(StandardCharsets.UTF_8))))
        // 다른 AAD 로는 복호화 거부
        assertThrows(Exception::class.java) {
            AesGcm.decrypt(key, blob, "other".toByteArray(StandardCharsets.UTF_8))
        }
    }

    // ---------- 잠긴 메모 개인정보 보호 유지 ----------

    @Test
    fun reorderAndApplyOrder_doNotAlterLockedMemoPrivacyOrFields() {
        val secret = memo("m-s", title = "비밀 제목", body = "비밀 본문", tags = listOf("비밀태그"), isSecret = true)
        val locked = memo("m-l", title = "잠긴 제목", body = "잠긴 본문", lockHash = "aGFzaA")
        val normal = memo("m-n", title = "보통", body = "보통 본문")
        val all = listOf(secret, locked, normal)
        val before = all.map { MemoCardPrivacy.visibilityFor(it) }

        var saved = MemoOrder.canonicalFullOrder(all, listOf("m-n", "m-s", "m-l"))
        saved = MemoOrder.moveInSubset(saved, listOf("m-s", "m-l"), "m-l", 0)
        val out = MemoOrder.applyOrder(all, saved)
        assertEquals(listOf("m-n", "m-l", "m-s"), out.map { it.id })
        // 카드 가림 규칙·잠금 상태·내용은 그대로
        val after = out.map { MemoCardPrivacy.visibilityFor(it) }
        assertEquals(before.toSet(), after.toSet())
        val outLocked = out.first { it.id == "m-l" }
        val outSecret = out.first { it.id == "m-s" }
        assertTrue(outLocked.isLocked)
        assertTrue(outSecret.isLocked)
        assertTrue(outSecret.isSecret)
        assertFalse(MemoCardPrivacy.visibilityFor(outLocked).showBody)
        assertFalse(MemoCardPrivacy.visibilityFor(outSecret).showPhotos)
        assertEquals("🔑", MemoCardPrivacy.visibilityFor(outLocked).lockIcon)
        assertEquals("🔒", MemoCardPrivacy.visibilityFor(outSecret).lockIcon)
        // 순서 이동은 원본 메모 객체를 바꾸지 않는다
        assertEquals("비밀 본문", secret.body)
        assertEquals("aGFzaA", locked.lockHash)
        assertEquals(listOf("비밀태그"), secret.tags)
    }
}
