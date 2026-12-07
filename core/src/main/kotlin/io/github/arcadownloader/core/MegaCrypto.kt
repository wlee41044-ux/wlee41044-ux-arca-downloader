package io.github.arcadownloader.core

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.xor

/**
 * MEGA 의 암호화 규칙 (MEGA SDK / megatools / mega.py 와 같은 방식).
 * MEGA 는 서버에 올리기 전에 폰에서 암호화하고, 키는 계정 비밀번호에서 만든 키로 다시 암호화해 둔다.
 */
object MegaCrypto {
    private val random = SecureRandom()

    // ---------------- 인코딩 ----------------

    fun b64encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun b64decode(s: String): ByteArray {
        val clean = s.replace('+', '-').replace('/', '_').replace(",", "").trimEnd('=')
        return Base64.getUrlDecoder().decode(clean)
    }

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also(random::nextBytes)

    // ---------------- AES ----------------

    fun aesEcbEncrypt(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(data)

    fun aesEcbDecrypt(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES")) }.doFinal(data)

    private val ZERO_IV = ByteArray(16)

    fun aesCbcEncrypt(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ZERO_IV)) }.doFinal(data)

    fun aesCbcDecrypt(key: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ZERO_IV)) }.doFinal(data)

    /** 16바이트 단위로 0 채우기 */
    fun pad16(data: ByteArray): ByteArray = if (data.size % 16 == 0 && data.isNotEmpty()) data else data.copyOf(((data.size + 15) / 16).coerceAtLeast(1) * 16)

    fun xor(a: ByteArray, b: ByteArray): ByteArray = ByteArray(a.size) { a[it] xor b[it] }

    // ---------------- 로그인 키 ----------------

    /** 새 방식(v2) 계정: PBKDF2-HMAC-SHA512(비밀번호, salt, 100000회, 32바이트) → [비밀번호 키 16, 로그인 해시 16] */
    fun deriveV2(password: String, salt: ByteArray): Pair<ByteArray, ByteArray> {
        val dk = pbkdf2Sha512(password.toByteArray(Charsets.UTF_8), salt, 100_000, 32)
        return dk.copyOfRange(0, 16) to dk.copyOfRange(16, 32)
    }

    fun pbkdf2Sha512(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(password, "HmacSHA512")) }
        val out = ByteArray(length)
        var block = 1
        var pos = 0
        while (pos < length) {
            mac.update(salt)
            mac.update(ByteBuffer.allocate(4).putInt(block).array())
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 1 until iterations) {
                u = mac.doFinal(u)
                for (j in t.indices) t[j] = t[j] xor u[j]
            }
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            block++
        }
        return out
    }

    /** 예전 방식(v1) 계정의 비밀번호 키 (prepare_key) */
    fun prepareKeyV1(password: String): ByteArray {
        val arr = strToA32(password)
        var pkey = a32ToBytes(intArrayOf(0x93C467E3.toInt(), 0x7DB0C7A4, 0xD1BE3F81.toInt(), 0x0152CB56))
        val keys = (arr.indices step 4).map { j -> a32ToBytes(IntArray(4) { i -> if (i + j < arr.size) arr[i + j] else 0 }) }
        val ciphers = keys.map { k -> Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES")) } }
        repeat(0x10000) { for (c in ciphers) pkey = c.doFinal(pkey) }
        return pkey
    }

    /** 예전 방식(v1) 로그인 해시 (stringhash) */
    fun stringHashV1(email: String, key: ByteArray): String {
        val s32 = IntArray(4)
        strToA32(email).forEachIndexed { i, v -> s32[i % 4] = s32[i % 4] xor v }
        var h = a32ToBytes(s32)
        val c = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        repeat(0x4000) { h = c.doFinal(h) }
        val a = bytesToA32(h)
        return b64encode(a32ToBytes(intArrayOf(a[0], a[2])))
    }

    fun strToA32(s: String): IntArray {
        val b = s.toByteArray(Charsets.UTF_8)
        val padded = b.copyOf(((b.size + 3) / 4) * 4)
        return bytesToA32(padded)
    }

    fun a32ToBytes(a: IntArray): ByteArray = ByteBuffer.allocate(a.size * 4).apply { a.forEach { putInt(it) } }.array()
    fun bytesToA32(b: ByteArray): IntArray {
        val buf = ByteBuffer.wrap(b)
        return IntArray(b.size / 4) { buf.int }
    }

    // ---------------- 세션 (RSA) ----------------

    /** 개인키(마스터 키로 복호화한 것)에서 MPI 4개(p, q, d, u) 읽기 */
    fun parsePrivateKey(privk: ByteArray): List<BigInteger> {
        val out = mutableListOf<BigInteger>()
        var pos = 0
        repeat(4) {
            val bits = ((privk[pos].toInt() and 0xff) shl 8) or (privk[pos + 1].toInt() and 0xff)
            val len = (bits + 7) / 8
            out += BigInteger(1, privk.copyOfRange(pos + 2, pos + 2 + len))
            pos += 2 + len
        }
        return out
    }

    /** csid(MPI) 를 RSA 로 풀어 세션 ID(sid) 만들기 */
    fun decryptCsid(csid: ByteArray, privk: ByteArray): String {
        val (p, q, d) = parsePrivateKey(privk)
        val n = p * q
        val bits = ((csid[0].toInt() and 0xff) shl 8) or (csid[1].toInt() and 0xff)
        val c = BigInteger(1, csid.copyOfRange(2, 2 + (bits + 7) / 8))
        val m = c.modPow(d, n)
        var hex = m.toString(16)
        if (hex.length % 2 == 1) hex = "0$hex"
        val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        return b64encode(bytes.copyOf(43))
    }

    /** tsid(임시 세션) 확인: 앞 16바이트를 마스터 키로 암호화하면 뒤 16바이트와 같아야 함 */
    fun checkTsid(tsid: ByteArray, masterKey: ByteArray): Boolean =
        aesEcbEncrypt(masterKey, tsid.copyOfRange(0, 16)).contentEquals(tsid.copyOfRange(tsid.size - 16, tsid.size))

    // ---------------- 노드(파일/폴더) 속성 ----------------

    /** {"n":"이름"} → "MEGA{...}" 를 0 으로 채워 AES-CBC */
    fun encryptAttr(name: String, key16: ByteArray): String {
        val json = "MEGA" + kotlinx.serialization.json.buildJsonObject { put("n", kotlinx.serialization.json.JsonPrimitive(name)) }.toString()
        return b64encode(aesCbcEncrypt(key16, pad16(json.toByteArray(Charsets.UTF_8))))
    }

    /** 속성 풀기. 실패하면 null */
    fun decryptAttrName(attr: String, key16: ByteArray): String? = runCatching {
        val raw = aesCbcDecrypt(key16, pad16(b64decode(attr))).toString(Charsets.UTF_8).trimEnd('\u0000')
        if (!raw.startsWith("MEGA{")) return null
        val o = kotlinx.serialization.json.Json.parseToJsonElement(raw.substring(4)) as kotlinx.serialization.json.JsonObject
        (o["n"] as? kotlinx.serialization.json.JsonPrimitive)?.content
    }.getOrNull()

    /** 파일 키(32바이트) → 속성용 16바이트 키 (앞뒤 반을 XOR) */
    fun foldFileKey(key32: ByteArray): ByteArray = xor(key32.copyOfRange(0, 16), key32.copyOfRange(16, 32))

    // ---------------- 파일 암호화 ----------------

    /** 업로드 조각 경계: 128KB, 256KB, … 1MB 까지 늘리고 그 뒤는 1MB 씩 */
    fun chunks(size: Long): List<Pair<Long, Int>> {
        if (size == 0L) return emptyList()
        val out = mutableListOf<Pair<Long, Int>>()
        var p = 0L
        var s = 0x20000
        while (p + s < size) {
            out += p to s
            p += s
            if (s < 0x100000) s += 0x20000
        }
        out += p to (size - p).toInt()
        return out
    }

    /**
     * 파일 하나를 조각 단위로 암호화(AES-CTR) 하면서 MAC 계산.
     * key = 16바이트 AES 키, nonce = 8바이트
     */
    class FileEncryptor(private val key: ByteArray, private val nonce: ByteArray) {
        private val ecb = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        private var fileMac = ByteArray(16)

        /** offset 위치의 조각을 암호화 (offset 은 16의 배수) */
        fun encryptChunk(offset: Long, plain: ByteArray): ByteArray {
            // 조각 MAC: [nonce, nonce] 에서 시작해 16바이트씩 CBC-MAC
            var mac = nonce + nonce
            var i = 0
            while (i < plain.size) {
                val block = ByteArray(16)
                System.arraycopy(plain, i, block, 0, minOf(16, plain.size - i))
                mac = ecb.doFinal(xor(mac, block))
                i += 16
            }
            fileMac = ecb.doFinal(xor(fileMac, mac))
            // CTR: 카운터 = nonce(8) + 블록 번호(8)
            val iv = nonce + ByteBuffer.allocate(8).putLong(offset / 16).array()
            val ctr = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }
            return ctr.doFinal(plain)
        }

        /** 모든 조각을 넣은 뒤: 메타 MAC 8바이트 */
        fun metaMac(): ByteArray {
            val m = bytesToA32(fileMac)
            return a32ToBytes(intArrayOf(m[0] xor m[1], m[2] xor m[3]))
        }
    }

    /** 업로드 끝난 파일의 노드 키(32바이트): [키 xor (nonce+메타MAC), nonce, 메타MAC] */
    fun fileNodeKey(key: ByteArray, nonce: ByteArray, metaMac: ByteArray): ByteArray =
        xor(key, nonce + metaMac) + nonce + metaMac

    /** 노드 키를 마스터 키로 암호화 (16바이트씩 ECB) */
    fun encryptKey(nodeKey: ByteArray, masterKey: ByteArray): String = b64encode(aesEcbEncrypt(masterKey, nodeKey))

    /** "사용자핸들:키/다른사용자:키" 에서 내 것 풀기 */
    fun decryptNodeKey(k: String, userHandle: String, masterKey: ByteArray): ByteArray? {
        val mine = k.split('/').firstOrNull { it.substringBefore(':') == userHandle } ?: return null
        val enc = runCatching { b64decode(mine.substringAfter(':')) }.getOrNull() ?: return null
        if (enc.size != 16 && enc.size != 32) return null
        return aesEcbDecrypt(masterKey, enc)
    }
}
