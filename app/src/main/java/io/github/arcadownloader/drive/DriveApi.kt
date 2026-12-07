package io.github.arcadownloader.drive

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import io.github.arcadownloader.download.await

/** 드라이브 용량이 가득 참 (storageQuotaExceeded) */
class DriveQuotaException(message: String) : IOException(message)

/** 파일/폴더가 없음 (404) */
class DriveNotFoundException(message: String) : IOException(message)

/** 그 밖의 드라이브 오류. [retryable] 이면 나중에 다시 시도할 만함 */
class DriveHttpException(val code: Int, val reason: String?, message: String, val retryable: Boolean) : IOException(message)

data class DriveAbout(val email: String?, val displayName: String?, val usage: Long, val limit: Long?)

/** Drive REST v3 (OkHttp). 계정 하나당 하나 */
class DriveApi(
    private val context: Context,
    private val http: OkHttpClient,
    val email: String,
) {
    private var token: String? = null
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun currentToken(): String = token ?: DriveAuth.token(context, email).also { token = it }

    /** 요청 보내기. 401 이면 토큰을 새로 받아 한 번 더. 오류는 예외로 바꾼다 */
    private suspend fun execute(build: (token: String) -> Request): Response {
        for (attempt in 0..1) {
            val response = http.newCall(build(currentToken())).await()
            if (response.code == 401 && attempt == 0) {
                response.close()
                token?.let { DriveAuth.invalidate(context, it) }
                token = null
                continue
            }
            if (response.isSuccessful) return response
            throw toException(response)
        }
        throw DriveAuthException("다시 로그인 필요 ($email)")
    }

    private fun toException(r: Response): IOException {
        val body = r.use { it.body?.string().orEmpty() }
        val err = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject }.getOrNull()
        val reason = runCatching {
            err?.get("errors")?.jsonArray?.firstOrNull()?.jsonObject?.get("reason")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val message = runCatching { err?.get("message")?.jsonPrimitive?.contentOrNull }.getOrNull() ?: "HTTP ${r.code}"
        return when {
            reason == "storageQuotaExceeded" || reason == "quotaExceeded" && message.contains("storage", true) ->
                DriveQuotaException("드라이브 용량 부족 ($email)")
            r.code == 401 -> DriveAuthException("다시 로그인 필요 ($email)")
            r.code == 404 -> DriveNotFoundException(message)
            r.code == 429 || r.code >= 500 || reason == "userRateLimitExceeded" || reason == "rateLimitExceeded" ->
                DriveHttpException(r.code, reason, "드라이브가 잠시 바빠요: $message", retryable = true)
            r.code == 403 && (reason == "insufficientPermissions" || reason == "authError") ->
                DriveAuthException("드라이브 권한이 없어요. 다시 로그인하세요 ($email)")
            else -> DriveHttpException(r.code, reason, "드라이브 오류: $message", retryable = false)
        }
    }

    private suspend fun jsonCall(build: (String) -> Request): JsonObject = withContext(Dispatchers.IO) {
        execute(build).use { json.parseToJsonElement(it.body?.string().orEmpty()).jsonObject }
    }

    private fun req(url: String, token: String) = Request.Builder().url(url).header("Authorization", "Bearer $token")

    suspend fun about(): DriveAbout {
        val o = jsonCall { t ->
            req("$API/about?fields=user(emailAddress,displayName),storageQuota(limit,usage)", t).build()
        }
        val user = o["user"] as? JsonObject
        val quota = o["storageQuota"] as? JsonObject
        return DriveAbout(
            email = user?.str("emailAddress"),
            displayName = user?.str("displayName"),
            usage = quota?.str("usage")?.toLongOrNull() ?: 0,
            limit = quota?.str("limit")?.toLongOrNull(),
        )
    }

    /** 이 앱이 만든 폴더 중 이름으로 찾기 (drive.file 범위라 앱이 만든 것만 보임) */
    suspend fun findFolder(name: String, parentId: String): String? {
        val q = "name = '${escape(name)}' and mimeType = '$FOLDER' and '${escape(parentId)}' in parents and trashed = false"
        val url = "$API/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("spaces", "drive")
            .build().toString()
        val o = jsonCall { t -> req(url, t).build() }
        return o["files"]?.jsonArray?.firstOrNull()?.jsonObject?.str("id")
    }

    suspend fun createFolder(name: String, parentId: String): String {
        val meta = buildJsonObject {
            put("name", name)
            put("mimeType", FOLDER)
            put("parents", JsonArray(listOf(JsonPrimitive(parentId))))
        }.toString().toRequestBody(JSON_TYPE)
        val o = jsonCall { t -> req("$API/files?fields=id", t).post(meta).build() }
        return o.str("id") ?: throw IOException("폴더 ID 없음")
    }

    /** 이름 바꾸기 (폴더/파일) */
    suspend fun rename(fileId: String, name: String) {
        val body = buildJsonObject { put("name", name) }.toString().toRequestBody(JSON_TYPE)
        jsonCall { t -> req("$API/files/$fileId?fields=id", t).patch(body).build() }
    }

    /** 지금 들어 있는 폴더 ID 들 */
    suspend fun parents(fileId: String): List<String> {
        val o = jsonCall { t -> req("$API/files/$fileId?fields=parents", t).build() }
        return o["parents"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    }

    /** 폴더 안에 (휴지통 아닌) 항목이 있나 */
    suspend fun hasChildren(folderId: String): Boolean {
        val url = "$API/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", "'${escape(folderId)}' in parents and trashed = false")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("pageSize", "1")
            .build().toString()
        val o = jsonCall { t -> req(url, t).build() }
        return o["files"]?.jsonArray?.isNotEmpty() == true
    }

    /** 다른 폴더로 옮기기 */
    suspend fun move(fileId: String, newParent: String) {
        val current = parents(fileId)
        val old = current.filter { it != newParent }
        if (old.isEmpty() && current.contains(newParent)) return
        val url = "$API/files/$fileId".toHttpUrl().newBuilder()
            .addQueryParameter("addParents", newParent)
            .apply { if (old.isNotEmpty()) addQueryParameter("removeParents", old.joinToString(",")) }
            .addQueryParameter("fields", "id")
            .build().toString()
        jsonCall { t -> req(url, t).patch("{}".toRequestBody(JSON_TYPE)).build() }
    }

    /** 있고 휴지통에 없으면 true, 지워졌으면 false */
    suspend fun exists(fileId: String): Boolean = try {
        val o = jsonCall { t -> req("$API/files/$fileId?fields=id,trashed", t).build() }
        (o["trashed"] as? JsonPrimitive)?.booleanOrNull != true
    } catch (e: DriveNotFoundException) {
        false
    }

    /** 파일 올리기 (재개 가능 업로드). 반환: 파일 ID */
    suspend fun upload(file: File, name: String, mime: String, parentId: String, onProgress: (Long) -> Unit): String =
        withContext(Dispatchers.IO) {
            val meta = buildJsonObject {
                put("name", name)
                put("parents", JsonArray(listOf(JsonPrimitive(parentId))))
            }.toString().toRequestBody(JSON_TYPE)
            val session = execute { t ->
                req("$UPLOAD/files?uploadType=resumable&fields=id", t)
                    .header("X-Upload-Content-Type", mime)
                    .header("X-Upload-Content-Length", file.length().toString())
                    .post(meta)
                    .build()
            }.use { it.header("Location") } ?: throw IOException("업로드 주소 없음")
            val ctx = coroutineContext
            val body = object : RequestBody() {
                override fun contentType(): MediaType = mime.toMediaType()
                override fun contentLength(): Long = file.length()
                override fun writeTo(sink: BufferedSink) {
                    file.source().use { src ->
                        var total = 0L
                        while (true) {
                            ctx.ensureActive()
                            val n = src.read(sink.buffer, 256 * 1024L)
                            if (n < 0) break
                            sink.emit()
                            total += n
                            onProgress(total)
                        }
                    }
                }
            }
            val o = execute { t -> req(session, t).put(body).build() }
                .use { json.parseToJsonElement(it.body?.string().orEmpty()).jsonObject }
            o.str("id") ?: throw IOException("파일 ID 없음")
        }

    /** 원본 받기 */
    suspend fun download(fileId: String, out: OutputStream, onProgress: (bytes: Long, total: Long) -> Unit) =
        withContext(Dispatchers.IO) {
            execute { t -> req("$API/files/$fileId?alt=media", t).build() }.use { r ->
                val body = r.body ?: throw IOException("빈 응답")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress(read, total)
                    }
                }
            }
        }

    /** 삭제 (폴더면 안의 파일도 함께). 이미 없으면 무시 */
    suspend fun delete(fileId: String) = withContext(Dispatchers.IO) {
        try {
            execute { t -> req("$API/files/$fileId", t).delete().build() }.close()
        } catch (_: DriveNotFoundException) {
        }
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        const val FOLDER = "application/vnd.google-apps.folder"
        const val ROOT_FOLDER_NAME = "아카 다운로더"
        private val JSON_TYPE = "application/json; charset=UTF-8".toMediaType()

        fun folderUrl(folderId: String) = "https://drive.google.com/drive/folders/$folderId"
        fun fileUrl(fileId: String) = "https://drive.google.com/file/d/$fileId/view"
    }
}
