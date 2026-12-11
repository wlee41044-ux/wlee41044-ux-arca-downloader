package io.github.arcadownloader.cloud

import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.core.TgChat
import io.github.arcadownloader.core.TgResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException

/** 텔레그램 오류 (토큰이 틀림, 채널 권한 없음 등 다시 시도해도 안 되는 것) */
class TelegramException(message: String, val retryable: Boolean = false, val code: Int = 0) : IOException(message)

/** 텔레그램 봇 API 호출 (토큰은 로그에 남기지 않음) */
class TelegramClient(private val http: OkHttpClient, private val token: String) {

    /** 봇 이름 (토큰 확인용) */
    suspend fun botName(): String {
        val r = call("getMe", form(emptyMap()))
        return ((r as? JsonObject)?.get("username") as? JsonPrimitive)?.contentOrNull ?: "bot"
    }

    /** 봇이 관리자로 들어간 채널 찾기 (최근 기록에서) */
    suspend fun findChannels(): List<TgChat> {
        val r = call("getUpdates", form(mapOf("allowed_updates" to "[\"channel_post\",\"my_chat_member\"]")))
        return Telegram.channels(r)
    }

    /** 봇이 관리자로 추가된 채널들 (오래된 것부터) */
    suspend fun adminChannels(): List<io.github.arcadownloader.core.TgChat> {
        val r = call("getUpdates", form(mapOf("allowed_updates" to "[\"my_chat_member\"]")))
        return Telegram.adminChannels(r)
    }

    suspend fun sendText(chatId: Long, text: String): Long {
        val r = call("sendMessage", form(mapOf("chat_id" to chatId.toString(), "text" to text, "disable_web_page_preview" to "true")))
        return Telegram.messageIds(r).firstOrNull() ?: 0L
    }

    /** 파일 여러 개(최대 10)를 원본 그대로(문서로) 보내기 → 파일마다 (메시지 번호, file_id) */
    suspend fun sendDocuments(chatId: Long, files: List<File>, caption: String?): List<Pair<Long, String?>> {
        require(files.size in 1..Telegram.GROUP)
        if (files.size == 1) {
            val f = files[0]
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("chat_id", chatId.toString())
                .apply { if (caption != null) addFormDataPart("caption", caption) }
                .addFormDataPart("disable_content_type_detection", "true")
                .addFormDataPart("document", f.name, f.asRequestBody(FileNames.mimeType(f.name).toMediaType()))
                .build()
            return Telegram.documents(call("sendDocument", body))
        }
        val media = buildJsonArray {
            files.forEachIndexed { i, _ ->
                add(buildJsonObject {
                    put("type", "document")
                    put("media", "attach://f$i")
                    put("disable_content_type_detection", true)
                    if (i == 0 && caption != null) put("caption", caption)
                })
            }
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("media", media.toString())
            .apply { files.forEachIndexed { i, f -> addFormDataPart("f$i", f.name, f.asRequestBody(FileNames.mimeType(f.name).toMediaType())) } }
            .build()
        return Telegram.documents(call("sendMediaGroup", body))
    }

    /** 채널 정보 (고정 메시지 포함) */
    suspend fun getChat(chatId: Long): JsonElement = call("getChat", form(mapOf("chat_id" to chatId.toString())))

    /** 메시지 고정 (알림 없이). 채널에서는 봇에 '메시지 수정' 권한이 있어야 함 */
    suspend fun pin(chatId: Long, messageId: Long) {
        call("pinChatMessage", form(mapOf("chat_id" to chatId.toString(), "message_id" to messageId.toString(), "disable_notification" to "true")))
    }

    suspend fun deleteMessage(chatId: Long, messageId: Long) {
        call("deleteMessage", form(mapOf("chat_id" to chatId.toString(), "message_id" to messageId.toString())))
    }

    /** 이미 보낸 문서 메시지의 파일을 바꿈 (같은 메시지 그대로, 고정도 유지) */
    suspend fun replaceDocument(chatId: Long, messageId: Long, file: File, caption: String) {
        val media = buildJsonObject {
            put("type", "document")
            put("media", "attach://f0")
            put("caption", caption)
            put("disable_content_type_detection", true)
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId.toString())
            .addFormDataPart("message_id", messageId.toString())
            .addFormDataPart("media", media.toString())
            .addFormDataPart("f0", file.name, file.asRequestBody("application/gzip".toMediaType()))
            .build()
        call("editMessageMedia", body)
    }

    /**
     * 채널 메시지의 파일을 이 봇의 file_id 로 다시 얻기 (file_id 는 봇마다 달라서, 앱을 다시 깔고 봇을 새로 만들면 예전 것이 안 됨).
     * 같은 채널에 잠깐 전달했다가 바로 지움.
     */
    suspend fun freshFileId(chatId: Long, messageId: Long): String? {
        val r = call("forwardMessage", form(mapOf(
            "chat_id" to chatId.toString(), "from_chat_id" to chatId.toString(),
            "message_id" to messageId.toString(), "disable_notification" to "true",
        )))
        val (copyId, fileId) = Telegram.documents(r).firstOrNull() ?: return null
        runCatching { deleteMessage(chatId, copyId) }
        return fileId
    }

    /**
     * 보관함 기록(메시지 번호 + file_id)으로 받기. file_id 가 없거나 이 봇 것이 아니면 새로 얻어서 받음.
     * 새로 얻었으면 그 file_id 를 돌려줌 (기록 고치기용), 아니면 null.
     */
    suspend fun downloadMessage(chatId: Long, messageId: Long, fileId: String?, out: java.io.OutputStream, onProgress: (Long, Long) -> Unit): String? {
        if (fileId != null) {
            try {
                download(fileId, out, onProgress)
                return null
            } catch (e: TelegramException) {
                if (e.code != 400 || e.message.orEmpty().contains("너무 커요")) throw e
            }
        }
        val fresh = freshFileId(chatId, messageId) ?: throw TelegramException("채널에서 이 파일을 찾지 못했어요 (메시지가 지워졌을 수 있어요)")
        download(fresh, out, onProgress)
        return fresh
    }

    /** 채널에 올린 파일을 다시 받기 (앱 안 뷰어용, 20MB 까지) */
    suspend fun download(fileId: String, out: java.io.OutputStream, onProgress: (Long, Long) -> Unit) {
        val path = Telegram.filePath(call("getFile", form(mapOf("file_id" to fileId))))
            ?: throw TelegramException("텔레그램 파일 경로를 받지 못했어요")
        withContext(Dispatchers.IO) {
            try {
                http.newCall(Request.Builder().url(Telegram.fileUrl(token, path)).build()).execute().use { r ->
                    if (!r.isSuccessful) throw TelegramException("텔레그램 파일 받기 실패 (HTTP ${r.code})", retryable = r.code >= 500)
                    val body = r.body ?: throw IOException("빈 응답")
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
            } catch (e: TelegramException) {
                throw e
            } catch (e: IOException) {
                throw IOException("텔레그램 연결 실패: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun form(fields: Map<String, String>): RequestBody =
        okhttp3.FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()

    /** 호출. 너무 빠르면(429) 기다렸다가 다시 (최대 5번) */
    private suspend fun call(method: String, body: RequestBody): JsonElement {
        repeat(5) {
            val text = withContext(Dispatchers.IO) {
                try {
                    http.newCall(Request.Builder().url(Telegram.api(token, method)).post(body).build()).execute().use { it.body?.string().orEmpty() }
                } catch (e: IOException) {
                    // 오류 메시지에 주소(토큰 포함)가 들어가지 않게
                    throw IOException("텔레그램 연결 실패: ${e.javaClass.simpleName}")
                }
            }
            when (val r = Telegram.parse(text)) {
                is TgResult.Ok -> return r.result
                is TgResult.Wait -> delay((r.seconds + 1) * 1000L)
                is TgResult.Error -> throw TelegramException(describe(r), retryable = r.code >= 500 || r.code == 0, code = r.code)
            }
        }
        throw TelegramException("텔레그램이 계속 기다리라고 해요. 잠시 뒤 다시 시도해 주세요", retryable = true)
    }

    private fun describe(e: TgResult.Error): String = when {
        e.code == 401 || e.code == 404 -> "텔레그램 봇 토큰이 틀렸어요"
        e.code == 403 -> "봇이 채널에 글을 쓸 수 없어요. 봇을 채널 관리자로 추가하고 '메시지 보내기' 권한을 켜 주세요"
        e.code == 400 && e.description.contains("file is too big", true) -> "파일이 너무 커요 (텔레그램 봇은 20MB 넘는 파일을 앱으로 다시 받을 수 없어요)"
        e.code == 413 -> "파일이 너무 커요 (텔레그램 50MB 제한)"
        e.description.contains("chat not found", true) -> "채널을 찾을 수 없어요. 봇을 채널 관리자로 다시 추가해 주세요"
        else -> "텔레그램 오류: ${e.description}"
    }

}
