package io.github.arcadownloader.cloud

import io.github.arcadownloader.core.Mega
import io.github.arcadownloader.core.MegaCrypto
import io.github.arcadownloader.core.MegaException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong

/** 로그인 결과: 앱에는 이것만 저장 (비밀번호는 저장하지 않음) */
data class MegaSession(val email: String, val sid: String, val masterKey: ByteArray, val user: String)

/** MEGA 웹 API (mega.py 와 같은 방식). 업로드 전에 파일을 폰에서 암호화한다. */
class MegaClient(private val http: OkHttpClient, private var sid: String? = null, private val masterKey: ByteArray? = null) {
    private val seq = AtomicLong((Math.random() * 1_000_000_000).toLong())
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ---------------- 로그인 ----------------

    suspend fun login(emailRaw: String, password: String): MegaSession {
        val email = emailRaw.trim().lowercase()
        if (!Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""").matches(email))
            throw IOException("메가 이메일 주소를 전부 넣어 주세요 (예: 이름@gmail.com) — 아이디만 넣으면 메가가 -2 로 거절해요")
        val pre = Mega.first(request(buildJsonObject { put("a", "us0"); put("user", email) })) as JsonObject
        val version = (pre["v"] as? JsonPrimitive)?.intOrNull ?: 1
        val (passwordKey, uh) = if (version == 2) {
            val salt = MegaCrypto.b64decode((pre["s"] as JsonPrimitive).content)
            val (pk, auth) = withContext(Dispatchers.Default) { MegaCrypto.deriveV2(password, salt) }
            pk to MegaCrypto.b64encode(auth)
        } else {
            val pk = withContext(Dispatchers.Default) { MegaCrypto.prepareKeyV1(password) }
            pk to MegaCrypto.stringHashV1(email, pk)
        }
        val res = Mega.first(request(buildJsonObject { put("a", "us"); put("user", email); put("uh", uh) })) as JsonObject
        val master = MegaCrypto.aesEcbDecrypt(passwordKey, MegaCrypto.b64decode(res.str("k") ?: throw MegaException(-9)))
        val newSid = when {
            res.str("tsid") != null -> {
                val tsid = MegaCrypto.b64decode(res.str("tsid")!!)
                if (!MegaCrypto.checkTsid(tsid, master)) throw MegaException(-9)
                res.str("tsid")!!
            }
            res.str("csid") != null -> {
                val privk = MegaCrypto.aesEcbDecrypt(master, MegaCrypto.b64decode(res.str("privk") ?: throw MegaException(-9)))
                MegaCrypto.decryptCsid(MegaCrypto.b64decode(res.str("csid")!!), privk)
            }
            else -> throw MegaException(-9)
        }
        sid = newSid
        val user = res.str("u") ?: (Mega.first(request(buildJsonObject { put("a", "ug") })) as JsonObject).str("u")
            ?: throw MegaException(-9)
        return MegaSession(email, newSid, master, user)
    }

    /** (사용, 전체) 바이트 */
    suspend fun quota(): Pair<Long, Long> =
        Mega.parseQuota(Mega.first(request(buildJsonObject { put("a", "uq"); put("strg", 1) })) as JsonObject)

    // ---------------- 폴더 ----------------

    /** 내 클라우드 맨 위(루트)에서 이름이 같은 폴더를 찾거나 만들기 */
    suspend fun ensureTopFolder(name: String): String {
        val key = masterKey ?: throw MegaException(-15)
        val fetch = Mega.first(request(buildJsonObject { put("a", "f"); put("c", 1) })) as JsonObject
        val nodes = withContext(Dispatchers.Default) { Mega.parseNodes(fetch, key) }
        val root = nodes.firstOrNull { it.isRoot }?.handle ?: throw MegaException(-2)
        nodes.firstOrNull { it.isFolder && it.parent == root && it.name == name }?.let { return it.handle }
        return createFolder(name, root)
    }

    suspend fun createFolder(name: String, parent: String): String {
        val key = masterKey ?: throw MegaException(-15)
        val folderKey = MegaCrypto.randomBytes(16)
        val r = Mega.first(request(buildJsonObject {
            put("a", "p")
            put("t", parent)
            putJsonArray("n") {
                add(buildJsonObject {
                    put("h", "xxxxxxxx")
                    put("t", 1)
                    put("a", MegaCrypto.encryptAttr(name, folderKey))
                    put("k", MegaCrypto.encryptKey(folderKey, key))
                })
            }
        })) as JsonObject
        return newHandle(r)
    }

    // ---------------- 업로드 ----------------

    /** 파일 하나 올리기 → (새 파일 핸들, 노드 키 32바이트). onBytes(올린 바이트) 로 진행률 */
    suspend fun upload(file: File, parent: String, onBytes: suspend (Long) -> Unit = {}): Pair<String, ByteArray> {
        val key = masterKey ?: throw MegaException(-15)
        val size = file.length()
        // ssl=2: 업로드 주소를 https 로 받음 (안 주면 http 주소가 와서 안드로이드가 막음 — CLEARTEXT 오류)
        val target = (Mega.first(request(buildJsonObject { put("a", "u"); put("s", size); put("ssl", 2) })) as JsonObject).str("p")
            ?.let(::https) ?: throw MegaException(-2)
        val fileKey = MegaCrypto.randomBytes(16)
        val nonce = MegaCrypto.randomBytes(8)
        val enc = MegaCrypto.FileEncryptor(fileKey, nonce)
        var completion: String? = null
        val pieces = MegaCrypto.chunks(size).ifEmpty { listOf(0L to 0) }
        RandomAccessFile(file, "r").use { raf ->
            for ((offset, len) in pieces) {
                val plain = ByteArray(len)
                withContext(Dispatchers.IO) { raf.seek(offset); raf.readFully(plain) }
                val cipher = withContext(Dispatchers.Default) { enc.encryptChunk(offset, plain) }
                completion = postChunk("$target/$offset", cipher)
                onBytes(offset + len)
            }
        }
        val handle = completion?.takeIf { it.isNotBlank() } ?: throw IOException("MEGA 업로드가 끝나지 않았어요")
        handle.toIntOrNull()?.let { if (it < 0) throw MegaException(it) }
        val nodeKey = MegaCrypto.fileNodeKey(fileKey, nonce, enc.metaMac())
        val r = Mega.first(request(buildJsonObject {
            put("a", "p")
            put("t", parent)
            putJsonArray("n") {
                add(buildJsonObject {
                    put("h", handle)
                    put("t", 0)
                    put("a", MegaCrypto.encryptAttr(file.name, fileKey))
                    put("k", MegaCrypto.encryptKey(nodeKey, key))
                })
            }
        })) as JsonObject
        return newHandle(r) to nodeKey
    }

    /** 올린 파일을 다시 받아 풀기 (앱 안 뷰어용). nodeKey = 업로드 때 기억한 32바이트 키 */
    suspend fun download(handle: String, nodeKey: ByteArray, out: java.io.OutputStream, onProgress: (Long, Long) -> Unit) {
        val info = Mega.first(request(buildJsonObject { put("a", "g"); put("g", 1); put("n", handle); put("ssl", 2) })) as JsonObject
        val url = info.str("g")?.let(::https) ?: throw MegaException(-9)
        val total = (info["s"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: -1L
        val key = MegaCrypto.foldFileKey(nodeKey)
        val iv = nodeKey.copyOfRange(16, 24) + ByteArray(8)
        val cipher = javax.crypto.Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        }
        withContext(Dispatchers.IO) {
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("MEGA 파일 받기 실패 (HTTP ${r.code})")
                    r.body!!.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            cipher.update(buf, 0, n)?.let { out.write(it) }
                            done += n
                            onProgress(done, total)
                        }
                        cipher.doFinal()?.let { out.write(it) }
                    }
                }
            } catch (e: IOException) {
                throw IOException("MEGA 받기 실패: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /** 조각 하나 보내기 (서버가 바쁘면 몇 번 다시) */
    private suspend fun postChunk(url: String, data: ByteArray): String {
        var wait = 2_000L
        repeat(5) { attempt ->
            try {
                val text = withContext(Dispatchers.IO) {
                    http.newCall(Request.Builder().url(url).post(data.toRequestBody("application/octet-stream".toMediaType())).build())
                        .execute().use { r ->
                            if (!r.isSuccessful) throw IOException("MEGA 업로드 HTTP ${r.code}")
                            r.body?.string().orEmpty()
                        }
                }
                val code = text.trim().toIntOrNull()
                if (code != null && code < 0 && Mega.retryable(code) && attempt < 4) {
                    delay(wait); wait *= 2
                } else return text.trim()
            } catch (e: IOException) {
                if (attempt == 4) throw e
                delay(wait); wait *= 2
            }
        }
        throw IOException("MEGA 업로드 실패")
    }

    private fun newHandle(r: JsonObject): String =
        (((r["f"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("h")) ?: throw MegaException(-2)

    // ---------------- API 호출 ----------------

    /** 요청 하나 보내기 → 응답 전체(배열 또는 오류 숫자). 바쁨(-3 등)·빈 응답은 기다렸다 다시 */
    @Volatile private var cashChallenge: String? = null

    private suspend fun request(cmd: JsonObject): JsonElement {
        val body = buildJsonArray { add(cmd) }.toString()
        var wait = 1_000L
        var last = ""
        /** 메가가 402 로 작업 증명(hashcash)을 요구하면 풀어서 다음 요청에 붙임 */
        var cash: String? = null
        var solveInfo: String? = null
        // 다시 보낼 때는 같은 요청 번호로 (메가 SDK 처럼 — 확인 답(hashcash)이 그 요청 번호에 묶임)
        val reqId = seq.incrementAndGet()
        repeat(6) { attempt ->
            val url = Mega.API + "?id=" + reqId + (sid?.let { "&sid=$it" } ?: "")
            val (code, text) = withContext(Dispatchers.IO) {
                try {
                    // mega.py 처럼 Content-Type 없이 JSON 텍스트만 보냄
                    val req = Request.Builder().url(url)
                        .header("User-Agent", io.github.arcadownloader.download.Http.USER_AGENT)
                        .header("Accept", "*/*")
                        .apply { cash?.let { header("X-Hashcash", it) } }
                        .post(body.toByteArray(Charsets.UTF_8).toRequestBody(null))
                        .build()
                    http.newCall(req).execute().use { r ->
                        if (r.code == 402) cashChallenge = r.header("X-Hashcash")
                        r.code to r.body?.string().orEmpty()
                    }
                } catch (e: IOException) {
                    throw IOException("MEGA 연결 실패: ${e.javaClass.simpleName}")
                }
            }
            if (code == 402) {
                val stage = (cmd["a"] as? JsonPrimitive)?.contentOrNull ?: "?"
                val c = io.github.arcadownloader.core.MegaHashcash.parse(cashChallenge)
                if (c == null) {
                    // 확인 문제(X-Hashcash) 없이 402 = 메가가 이 연결(IP)·계정을 잠시 막음. 다시 두드리면 더 길어지니 바로 멈춤
                    val raw = cashChallenge?.let { "헤더 형식이 달라요: ${it.take(12)}…" } ?: "확인 문제 헤더 없음"
                    throw IOException(
                        (if (cash != null) "메가가 확인 답을 받지 않았어요 " else "메가가 지금 이 연결을 막고 있어요 ") +
                            "(HTTP 402, $raw, 단계 $stage${solveInfo?.let { ", $it" } ?: ""}). " +
                            "잠시(몇십 분~몇 시간) 뒤 다시 하거나 와이파이 ↔ 모바일 데이터를 바꿔 해 보세요",
                    )
                }
                val t0 = System.currentTimeMillis()
                cash = withContext(Dispatchers.Default) {
                    val job = coroutineContext[kotlinx.coroutines.Job]
                    io.github.arcadownloader.core.MegaHashcash.solve(c) { job?.isActive == false }
                }
                solveInfo = "확인 계산 쉬움 ${c.easiness} · ${(System.currentTimeMillis() - t0) / 1000}초"
                android.util.Log.i("MegaClient", "hashcash 단계 $stage: $solveInfo")
                last = "HTTP 402 (확인 계산은 했는데 계속 402, 단계 $stage, $solveInfo)"
                return@repeat
            }
            val parsed = if (code == 500 || code == 503) JsonPrimitive(-3)
            else runCatching { json.parseToJsonElement(text.trim()) }.getOrNull()
            if (parsed == null) {
                // 무엇이 왔는지 알 수 있게 (세션 값은 주소에만 있고 응답에는 없음)
                last = "HTTP $code, 응답: ${text.trim().take(80).ifEmpty { "(비어 있음)" }}"
                if (attempt < 5) { delay(wait); wait = (wait * 2).coerceAtMost(30_000) }
                return@repeat
            }
            val err = Mega.errorCode(parsed) ?: Mega.errorCode((parsed as? JsonArray)?.firstOrNull())
            if (err != null && Mega.retryable(err) && attempt < 5) {
                delay(wait); wait = (wait * 2).coerceAtMost(30_000)
                return@repeat
            }
            return parsed
        }
        if (last.isNotEmpty()) throw IOException("MEGA 응답을 읽을 수 없어요 ($last)")
        throw MegaException(-3)
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** 메가 저장 서버 주소가 http 로 와도 https 로 (메가 저장 서버는 둘 다 받음) */
private fun https(url: String) = if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url
