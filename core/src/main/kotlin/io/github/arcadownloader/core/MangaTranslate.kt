package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 말풍선 하나: 위치는 그림 크기에 대한 비율(0~1), 원문, 번역 */
data class Bubble(val top: Float, val left: Float, val bottom: Float, val right: Float, val text: String, val translated: String)

/**
 * 만화 역식 (Gemini API, 사용자의 무료 키): 그림 한 장을 보내면 말풍선·글자 위치와 한국어 번역을 JSON 으로 받음.
 * 위치는 Gemini 방식 box_2d = [ymin, xmin, ymax, xmax] (0~1000).
 */
object MangaTranslate {
    /** 구글이 늘 최신 Flash 로 바꿔 주는 별칭 (특정 버전 이름은 1년쯤 지나면 없어짐) */
    const val DEFAULT_MODEL = "gemini-flash-latest"
    const val MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val PROMPT = """
        This is a page of a comic/manga/webtoon. Find every speech bubble, caption box and piece of dialogue or narration text
        (skip sound effects drawn as art, signatures and watermarks). For each one return:
        - "box_2d": [ymin, xmin, ymax, xmax] of the bubble's inner text area, normalized to 0-1000
        - "text": the original text exactly as written
        - "ko": a natural Korean translation that fits a comic (keep tone, honorifics and names; use casual speech if the original is casual)
        If the text is already Korean, copy it to "ko". Order the items in reading order.
        Respond with only a JSON array, no other words. If there is no text, respond with [].
    """.trimIndent()

    fun url(model: String) = "https://generativelanguage.googleapis.com/v1beta/models/${model.trim().ifEmpty { DEFAULT_MODEL }}:generateContent"

    /** [thinking] = 생각을 짧게(thinkingLevel low). 그 설정을 모르는 모델이면 false 로 다시 */
    fun requestBody(imageBase64: String, mime: String, thinking: Boolean = true): String = buildJsonObject {
        put("contents", buildJsonArray {
            add(buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("inline_data", buildJsonObject { put("mime_type", mime); put("data", imageBase64) }) })
                    add(buildJsonObject { put("text", PROMPT) })
                })
            })
        })
        put("generationConfig", buildJsonObject {
            put("responseMimeType", "application/json")
            put("temperature", 0.2)
            // 생각하는 모델(Gemini 3 등)이 한 쪽에 몇 분씩 붙잡지 않게
            if (thinking) put("thinkingConfig", buildJsonObject { put("thinkingLevel", "low") })
        })
    }.toString()

    /** generateContent 응답 → 말풍선들 */
    fun parse(body: String): List<Bubble> {
        val root = json.parseToJsonElement(body).jsonObject
        val text = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            ?: return emptyList()
        return parseItems(text)
    }

    /** 모델이 준 JSON 배열(코드 블록으로 감싸도 됨) → 말풍선들. 위치가 이상한 건 버림 */
    fun parseItems(text: String): List<Bubble> {
        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatching { json.parseToJsonElement(cleaned.substring(start, end + 1)) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val box = (o["box_2d"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.doubleOrNull }?.takeIf { it.size == 4 } ?: return@mapNotNull null
            val (y0, x0, y1, x1) = box.map { (it / 1000.0).coerceIn(0.0, 1.0).toFloat() }
            val ko = o["ko"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (ko.isEmpty() || y1 <= y0 || x1 <= x0) return@mapNotNull null
            Bubble(y0, x0, y1, x1, o["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(), ko)
        }
    }

    /**
     * 모델 목록(GET /v1beta/models) 에서 역식에 쓸 모델 고르기: generateContent 되는 Flash 중
     * 별칭 gemini-flash-latest → 정식(미리보기 아님) 가장 높은 버전 → 미리보기 가장 높은 버전. lite·이미지·음성·임베딩 제외.
     */
    fun pickModel(listBody: String): String? {
        val models = runCatching { json.parseToJsonElement(listBody).jsonObject["models"]?.jsonArray }.getOrNull() ?: return null
        val names = models.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") ?: return@mapNotNull null
            val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            name.takeIf { "generateContent" in methods }
        }.filter { n ->
            n.startsWith("gemini") && "flash" in n &&
                listOf("lite", "image", "tts", "audio", "live", "embedding", "thinking-exp", "8b").none { it in n }
        }
        if (DEFAULT_MODEL in names) return DEFAULT_MODEL
        fun version(n: String) = Regex("""gemini-(\d+(?:\.\d+)?)""").find(n)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val stable = names.filter { "preview" !in it && "exp" !in it && !Regex("""-\d{3,}$""").containsMatchIn(it) }
        return (stable.ifEmpty { names }).sortedWith(compareByDescending<String> { version(it) }.thenBy { it.length }).firstOrNull()
    }

    /** 오류 응답에서 사람이 볼 말 (키 값은 들어 있지 않음) */
    fun errorMessage(code: Int, body: String?): String {
        val msg = runCatching { json.parseToJsonElement(body.orEmpty()).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull }.getOrNull()
        return when (code) {
            400 -> if (msg?.contains("API key", ignoreCase = true) == true) "API 키가 올바르지 않아요" else "요청 오류: ${msg ?: code}"
            401, 403 -> "API 키가 올바르지 않거나 막혔어요"
            404 -> "모델을 찾을 수 없어요 (설정에서 모델 이름 확인)"
            429 -> "무료 사용량을 넘었어요. 잠시(1분) 뒤 또는 내일 다시 돼요"
            in 500..599 -> "Gemini 서버가 바빠요. 잠시 뒤 다시"
            else -> msg ?: "오류 $code"
        }
    }

    /** 저장용 (폰 안 캐시): 그림 크기 + 말풍선 */
    fun toCache(width: Int, height: Int, bubbles: List<Bubble>): String = buildJsonObject {
        put("w", width); put("h", height)
        put("items", buildJsonArray {
            for (b in bubbles) add(buildJsonObject {
                put("box_2d", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive(b.top * 1000)); add(kotlinx.serialization.json.JsonPrimitive(b.left * 1000))
                    add(kotlinx.serialization.json.JsonPrimitive(b.bottom * 1000)); add(kotlinx.serialization.json.JsonPrimitive(b.right * 1000))
                })
                put("text", b.text); put("ko", b.translated)
            })
        })
    }.toString()

    fun fromCache(s: String): Triple<Int, Int, List<Bubble>>? = runCatching {
        val o = json.parseToJsonElement(s).jsonObject
        Triple(o["w"]!!.jsonPrimitive.contentOrNull!!.toInt(), o["h"]!!.jsonPrimitive.contentOrNull!!.toInt(), parseItems(o["items"].toString()))
    }.getOrNull()

    /** 칸(가로·세로 px)에 글자 수만큼 들어가게 대강 맞춘 글자 크기(px) */
    fun fitTextPx(widthPx: Float, heightPx: Float, chars: Int, minPx: Float, maxPx: Float): Float {
        if (chars <= 0) return maxPx
        // 한글 한 글자 ≈ 정사각형, 줄 간격 1.25 배
        val s = kotlin.math.sqrt((widthPx * heightPx) / (chars * 1.25f)) * 0.9f
        return s.coerceIn(minPx, maxPx)
    }
}
