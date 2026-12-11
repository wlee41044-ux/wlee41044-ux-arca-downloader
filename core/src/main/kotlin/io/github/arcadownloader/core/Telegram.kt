package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** 봇이 관리자인 채널 */
data class TgChat(val id: Long, val title: String)

/** 텔레그램 봇 API 응답 */
sealed interface TgResult {
    data class Ok(val result: kotlinx.serialization.json.JsonElement) : TgResult
    /** 너무 빨리 보냄: N초 기다리기 */
    data class Wait(val seconds: Int) : TgResult
    data class Error(val code: Int, val description: String) : TgResult
}

/** 텔레그램 봇 API (사진을 비공개 채널에 원본 파일로 올리기) */
object Telegram {
    const val MAX_UPLOAD = 50L * 1024 * 1024
    /** 앨범 하나에 최대 10개 */
    const val GROUP = 10
    /** 한 번 요청에 실어 보낼 수 있는 크기 (봇 API 는 요청 전체가 50MB 를 넘으면 413). 여유를 둠 */
    const val REQUEST_LIMIT = 45L * 1024 * 1024

    /**
     * 앨범 나누기: 순서대로, 10개 이하이면서 합계가 [REQUEST_LIMIT] 이하가 되게.
     * 혼자서 한도를 넘는 파일(50MB 이하)은 혼자 한 묶음.
     */
    fun <T> groups(items: List<T>, size: (T) -> Long, limit: Long = REQUEST_LIMIT, max: Int = GROUP): List<List<T>> {
        val out = mutableListOf<List<T>>()
        var cur = mutableListOf<T>()
        var sum = 0L
        for (it in items) {
            val s = size(it)
            if (cur.isNotEmpty() && (cur.size >= max || sum + s > limit)) {
                out += cur
                cur = mutableListOf()
                sum = 0L
            }
            cur += it
            sum += s
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun api(token: String, method: String) = "https://api.telegram.org/bot$token/$method"

    fun parse(body: String): TgResult {
        val o = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return TgResult.Error(0, "텔레그램 응답을 읽을 수 없어요")
        if ((o["ok"] as? JsonPrimitive)?.booleanOrNull == true) return TgResult.Ok(o["result"] ?: JsonPrimitive(true))
        val code = (o["error_code"] as? JsonPrimitive)?.intOrNull ?: 0
        val retry = ((o["parameters"] as? JsonObject)?.get("retry_after") as? JsonPrimitive)?.intOrNull
        if (code == 429) return TgResult.Wait(retry ?: 30)
        return TgResult.Error(code, (o["description"] as? JsonPrimitive)?.contentOrNull ?: "텔레그램 오류 ($code)")
    }

    /** getUpdates 결과에서 채널 찾기 (채널 글, 봇이 관리자로 추가된 기록) */
    fun channels(updates: kotlinx.serialization.json.JsonElement): List<TgChat> {
        val arr = updates as? JsonArray ?: return emptyList()
        val out = linkedMapOf<Long, TgChat>()
        for (u in arr.filterIsInstance<JsonObject>()) {
            for (key in listOf("channel_post", "edited_channel_post", "my_chat_member")) {
                val chat = (u[key] as? JsonObject)?.get("chat") as? JsonObject ?: continue
                if ((chat["type"] as? JsonPrimitive)?.contentOrNull != "channel") continue
                val id = (chat["id"] as? JsonPrimitive)?.longOrNull ?: continue
                out[id] = TgChat(id, (chat["title"] as? JsonPrimitive)?.contentOrNull ?: id.toString())
            }
        }
        return out.values.toList()
    }

    /** getUpdates 결과에서 봇이 "관리자로" 추가된 채널들 (오래된 것부터, 나중에 빠진 채널은 뺌) */
    fun adminChannels(updates: kotlinx.serialization.json.JsonElement): List<TgChat> {
        val arr = updates as? JsonArray ?: return emptyList()
        val out = linkedMapOf<Long, TgChat>()
        for (u in arr.filterIsInstance<JsonObject>()) {
            val m = u["my_chat_member"] as? JsonObject ?: continue
            val chat = m["chat"] as? JsonObject ?: continue
            if ((chat["type"] as? JsonPrimitive)?.contentOrNull != "channel") continue
            val id = (chat["id"] as? JsonPrimitive)?.longOrNull ?: continue
            val status = ((m["new_chat_member"] as? JsonObject)?.get("status") as? JsonPrimitive)?.contentOrNull
            out.remove(id)
            if (status == "administrator") out[id] = TgChat(id, (chat["title"] as? JsonPrimitive)?.contentOrNull ?: id.toString())
        }
        return out.values.toList()
    }

    /** 봇 토큰 모양 (BotFather 가 주는 "123456789:AA…") — 복사한 글에서 찾기 */
    private val TOKEN = Regex("""\b(\d{6,12}:[A-Za-z0-9_-]{30,50})\b""")
    fun findToken(text: String?): String? = text?.let { TOKEN.find(it)?.groupValues?.get(1) }

    /** 봇을 채널 관리자로 넣는 텔레그램 링크 (채널 고르기 → 권한 확인 화면이 열림) */
    fun addToChannelLink(botUsername: String) =
        "https://t.me/$botUsername?startchannel&admin=post_messages+edit_messages+delete_messages"

    /** BotFather 대화를 열고 입력칸에 [text] 를 미리 넣는 링크 (사용자는 보내기만 누름) */
    fun botFatherLink(text: String) =
        "https://t.me/BotFather?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    /** 새 봇 아이디 제안: arca_ + 영문·숫자 6자 + _bot (겹치기 어렵게) */
    fun suggestBotUsername(random: java.util.Random = java.util.Random()): String {
        val chars = "abcdefghijkmnpqrstuvwxyz23456789"
        return "arca_" + (1..6).map { chars[random.nextInt(chars.length)] }.joinToString("") + "_bot"
    }

    /** 보낸 메시지들의 번호 (sendMediaGroup 은 배열, sendDocument 는 하나) */
    fun messageIds(result: kotlinx.serialization.json.JsonElement): List<Long> = when (result) {
        is JsonArray -> result.filterIsInstance<JsonObject>().mapNotNull { (it["message_id"] as? JsonPrimitive)?.longOrNull }
        is JsonObject -> listOfNotNull((result["message_id"] as? JsonPrimitive)?.longOrNull)
        else -> emptyList()
    }

    /** 보낸 문서들의 (메시지 번호, file_id) — file_id 는 나중에 앱 안에서 다시 받을 때 씀 */
    fun documents(result: kotlinx.serialization.json.JsonElement): List<Pair<Long, String?>> {
        val list = when (result) {
            is JsonArray -> result.filterIsInstance<JsonObject>()
            is JsonObject -> listOf(result)
            else -> emptyList()
        }
        return list.mapNotNull { m ->
            val id = (m["message_id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val media = (m["document"] ?: m["video"] ?: m["animation"]) as? JsonObject
            val photo = (m["photo"] as? JsonArray)?.lastOrNull() as? JsonObject
            val fileId = ((media ?: photo)?.get("file_id") as? JsonPrimitive)?.contentOrNull
            id to fileId
        }
    }

    /** getFile 결과의 file_path → 받을 주소 */
    fun filePath(result: kotlinx.serialization.json.JsonElement): String? =
        ((result as? JsonObject)?.get("file_path") as? JsonPrimitive)?.contentOrNull

    fun fileUrl(token: String, path: String) = "https://api.telegram.org/file/bot$token/$path"

    /** 봇이 받을 수 있는 파일 크기 (getFile 제한) */
    const val MAX_DOWNLOAD = 20L * 1024 * 1024

    /** 보관함 기록 "tg:<메시지>:<file_id>" 풀기 */
    fun parseRef(ref: String?): Pair<Long, String?>? {
        if (ref == null || !ref.startsWith("tg:")) return null
        val rest = ref.removePrefix("tg:")
        val msg = rest.substringBefore(':').toLongOrNull() ?: return null
        return msg to rest.substringAfter(':', "").ifEmpty { null }
    }

    /** 비공개 채널 메시지 링크: -100XXXX → https://t.me/c/XXXX/<번호> */
    fun messageLink(chatId: Long, messageId: Long): String {
        val s = chatId.toString()
        val internal = if (s.startsWith("-100")) s.removePrefix("-100") else s.removePrefix("-")
        return "https://t.me/c/$internal/$messageId"
    }

    /** 앨범 첫 파일 설명: 제목, 원본 주소, (몇 번째 묶음) — 1024자 제한 */
    fun caption(title: String, url: String, part: Int, parts: Int): String {
        // 직접 올린 글은 원본 주소가 없으니 빼고
        val tail = (if (UrlExtractor.isUpload(url)) "" else "\n$url") + if (parts > 1) "\n($part/$parts)" else ""
        val maxTitle = (1024 - tail.length).coerceAtLeast(10)
        return title.take(maxTitle) + tail
    }

    /** 한 묶음을 보낸 뒤 쉴 시간(초): 채널에 1분 20개 제한 → 넉넉히 개당 3.5초 */
    fun pauseAfter(count: Int): Long = maxOf(3_000L, count * 3_500L)
}
