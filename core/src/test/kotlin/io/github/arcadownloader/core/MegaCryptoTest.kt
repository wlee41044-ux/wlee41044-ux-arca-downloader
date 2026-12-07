package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** node.js 로 따로 구현한 MEGA 알고리즘 결과(mega_vectors.json)와 같은지 */
class MegaCryptoTest {
    private val v = Json.parseToJsonElement(javaClass.classLoader!!.getResource("mega_vectors.json")!!.readText()) as JsonObject
    private fun s(k: String) = (v[k] as JsonPrimitive).content
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun pbkdf2MatchesNode() {
        val (pk, auth) = MegaCrypto.deriveV2("비밀번호Pass!", hex("0123456789abcdef0123456789abcdef"))
        assertEquals(s("pbkdf2"), (pk + auth).hex())
    }

    @Test
    fun v1KeyAndHashMatchNode() {
        val pkey = MegaCrypto.prepareKeyV1("hunter2-long-password")
        assertEquals(s("prepareKey"), pkey.hex())
        assertEquals(s("stringHash"), MegaCrypto.stringHashV1("user@example.com", pkey))
    }

    @Test
    fun chunkBoundariesMatchNode() {
        val expected = (v["chunks"] as JsonArray).map { (it as JsonArray).let { a -> a[0].jsonPrimitive.content.toLong() to a[1].jsonPrimitive.int } }
        assertEquals(expected, MegaCrypto.chunks(1_500_007))
        assertEquals(listOf(0L to 10), MegaCrypto.chunks(10))
        assertTrue(MegaCrypto.chunks(0).isEmpty())
    }

    @Test
    fun fileEncryptionAndMacMatchNode() {
        val size = 1_500_007
        val data = ByteArray(size) { i -> ((i * 31 + (i shr 8)) and 255).toByte() }
        val enc = MegaCrypto.FileEncryptor(hex("00112233445566778899aabbccddeeff"), hex("0102030405060708"))
        val sha = MessageDigest.getInstance("SHA-256")
        for ((off, len) in MegaCrypto.chunks(size.toLong())) {
            sha.update(enc.encryptChunk(off, data.copyOfRange(off.toInt(), off.toInt() + len)))
        }
        assertEquals(s("cipherSha256"), sha.digest().hex())
        assertEquals(s("metaMac"), enc.metaMac().hex())
    }

    @Test
    fun attributesMatchNodeAndRoundTrip() {
        val key = hex("ffeeddccbbaa99887766554433221100")
        assertEquals(s("attr"), MegaCrypto.encryptAttr("폴더 이름", key))
        assertEquals("폴더 이름", MegaCrypto.decryptAttrName(s("attr"), key))
        assertNull(MegaCrypto.decryptAttrName(s("attr"), hex("00000000000000000000000000000000")))
    }

    @Test
    fun rsaSessionMatchesNode() {
        assertEquals(s("sid"), MegaCrypto.decryptCsid(hex(s("csid")), hex(s("privk"))))
    }

    @Test
    fun nodeKeysAndFolderNames() {
        val master = hex("000102030405060708090a0b0c0d0e0f")
        val folderKey = hex("a0a1a2a3a4a5a6a7a8a9aaabacadaeaf")
        val node = JsonObject(mapOf(
            "h" to JsonPrimitive("H1"), "p" to JsonPrimitive("ROOT"), "u" to JsonPrimitive("me"), "t" to JsonPrimitive(1),
            "a" to JsonPrimitive(MegaCrypto.encryptAttr("아카 다운로더", folderKey)),
            "k" to JsonPrimitive("other:AAAA/me:" + MegaCrypto.encryptKey(folderKey, master)),
        ))
        val root = JsonObject(mapOf("h" to JsonPrimitive("ROOT"), "t" to JsonPrimitive(2)))
        val nodes = Mega.parseNodes(JsonObject(mapOf("f" to JsonArray(listOf(root, node)))), master)
        assertEquals(MegaNode("ROOT", null, 2, null), nodes[0])
        assertEquals(MegaNode("H1", "ROOT", 1, "아카 다운로더"), nodes[1])
        // 파일 키(32바이트)는 반씩 XOR 해서 속성 키로
        val fileKey = MegaCrypto.fileNodeKey(folderKey, hex("0102030405060708"), hex("1112131415161718"))
        assertEquals(32, fileKey.size)
        assertEquals(folderKey.hex(), MegaCrypto.foldFileKey(fileKey).hex())
    }

    @Test
    fun tsidCheck() {
        val master = hex("000102030405060708090a0b0c0d0e0f")
        val head = hex("55555555555555555555555555555555")
        val tsid = head + ByteArray(10) + MegaCrypto.aesEcbEncrypt(master, head)
        assertTrue(MegaCrypto.checkTsid(tsid, master))
    }

    @Test
    fun errors() {
        assertEquals(-9, Mega.errorCode(JsonPrimitive(-9)))
        assertNull(Mega.errorCode(JsonPrimitive(0)))
        try { Mega.first(JsonArray(listOf(JsonPrimitive(-17)))); throw AssertionError() } catch (e: MegaException) { assertEquals(-17, e.code) }
    }
}
