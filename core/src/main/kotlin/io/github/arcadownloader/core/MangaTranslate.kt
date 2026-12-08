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

/** 역식에 쓸 수 있는 AI (모두 무료 키). 앞의 것이 바쁘거나 한도면 키가 있는 다음 것으로 */
enum class TrProvider(val label: String, val keyHelp: String) {
    GEMINI("구글 Gemini", "aistudio.google.com → Get API key → Create API key"),
    MISTRAL("Mistral", "console.mistral.ai 가입 → API Keys → Create new key (무료 Experiment 요금제 선택)"),
    OPENROUTER("OpenRouter (무료 모델)", "openrouter.ai 가입 → Keys → Create Key"),
    /** 내 PC 에서 돌리는 Ollama·LM Studio (Qwen 등). 키 자리에 주소를 저장 */
    LOCAL("내 PC (Ollama·LM Studio)", "PC 에 Ollama 를 깔고 `ollama pull qwen2.5vl:7b` → 같은 와이파이에서 PC 주소(예: 192.168.0.10:11434). LM Studio 는 :1234"),
}

/**
 * 말풍선 하나: 위치는 그림 크기에 대한 비율(0~1), 원문, 번역.
 * top~right = 글자가 쓰인 자리(지울 곳), bTop~bRight = 그 글자를 담은 말풍선 전체(한국어를 앉힐 곳, 모르면 글자 자리와 같음)
 */
data class Bubble(
    val top: Float, val left: Float, val bottom: Float, val right: Float, val text: String, val translated: String,
    val bTop: Float = top, val bLeft: Float = left, val bBottom: Float = bottom, val bRight: Float = right,
)

/** 역식 맥락: 책 제목, 이름 표기, 앞 쪽 대사 (번역이 쪽마다 따로 놀지 않게) */
data class TrContext(
    val title: String = "",
    val names: Map<String, String> = emptyMap(),
    val previous: List<Bubble> = emptyList(),
    /** 긴 웹툰을 잘라 보낼 때 "n / m 조각" */
    val part: Int = 0,
    val parts: Int = 1,
)

/** 긴 그림(웹툰)을 잘라 보낼 조각: [start, end) 픽셀, 이 조각이 맡는 자리 [ownStart, ownEnd) (겹친 부분의 말풍선을 한 번만 쓰려고) */
data class Tile(val start: Int, val end: Int, val ownStart: Int, val ownEnd: Int)

/**
 * 만화 역식 (Gemini API, 사용자의 무료 키): 그림 한 장을 보내면 말풍선·글자 위치와 한국어 번역을 JSON 으로 받음.
 * 위치는 Gemini 방식 box_2d = [ymin, xmin, ymax, xmax] (0~1000).
 */
object MangaTranslate {
    /** 구글이 늘 최신 Flash 로 바꿔 주는 별칭 (특정 버전 이름은 1년쯤 지나면 없어짐) */
    const val DEFAULT_MODEL = "gemini-flash-latest"
    const val MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 저장 형식 버전 (2 = 말풍선 자리·식자한 그림. 1 은 다시 역식) */
    const val CACHE_VERSION = 2

    val PROMPT = """
        You are an experienced Korean scanlator (번역+식자 팀) working on one comic page (manga, manhwa, manhua or webtoon).
        First read the whole page, and the context below if given, to understand the scene, who is speaking to whom, and the mood.
        Then find every speech bubble, thought bubble, caption/narration box and dialogue written outside bubbles.
        Skip sound effects drawn as part of the art, signatures, watermarks, page numbers and credits.
        For each one return:
        - "box_2d": [ymin, xmin, ymax, xmax] a tight box around the text itself, normalized to 0-1000
        - "bubble_2d": [ymin, xmin, ymax, xmax] the whole bubble or box containing that text (same as box_2d if there is none), 0-1000
        - "text": the original text exactly (join vertical columns in reading order)
        - "ko": the Korean translation
        Translation rules (write like a skilled human Korean scanlator, not a machine):
        - Translate the meaning and feeling naturally, not word for word. Use expressions Korean readers actually use in comics.
        - Keep each character's speech level consistent: friends, family, rivals, to younger people -> 반말; polite, strangers, to superiors -> 존댓말. Match the personality (rough, cute, cold, old-fashioned, polite).
        - Honorifics: -san -> "씨" or omit, -kun/-chan -> omit or a natural nickname, senpai -> 선배, sensei -> 선생님, onii-chan -> 오빠/형 by speaker gender.
        - Names: standard Korean Hangul spelling; never romanize. Follow the given name spellings exactly.
        - Keep lines about as short as the original so they fit the bubble. Keep "...", "!", "?!", "~" like the original. Localize interjections (えっ -> 엇, はぁ -> 하아, うん -> 응).
        - No notes, explanations, brackets, romanization or the original text inside "ko".
        - If the text is already Korean, copy it as is.
        Also return "names": {"name as written": "Korean spelling"} for character and place names on this page.
        Order items in reading order (right-to-left for Japanese manga, left-to-right otherwise).
        Respond with only JSON {"items": [...], "names": {...}}, no other words. If there is no text, respond with {"items": [], "names": {}}.
    """.trimIndent()

    /** 맥락까지 붙인 요청 문구 */
    fun prompt(ctx: TrContext = TrContext()): String = buildString {
        append(PROMPT)
        val extra = buildList {
            if (ctx.title.isNotBlank()) add("- Title of the book: ${ctx.title.take(120)}")
            if (ctx.names.isNotEmpty()) add("- Use these Korean name spellings: " + ctx.names.entries.take(40).joinToString(", ") { "${it.key} = ${it.value}" })
            val prev = ctx.previous.filter { it.text.isNotBlank() }.takeLast(12)
            if (prev.isNotEmpty()) add("- Dialogue just before this page (original => Korean), keep continuity and speech levels:\n" +
                prev.joinToString("\n") { "  ${it.text.replace('\n', ' ').take(80)} => ${it.translated.replace('\n', ' ').take(80)}" })
            if (ctx.parts > 1) add("- This image is part ${ctx.part + 1} of ${ctx.parts} of one tall webtoon page (cut top to bottom). Text cut off at the very top or bottom edge may be skipped; it is handled in the next part.")
        }
        if (extra.isNotEmpty()) append("\n\nContext:\n").append(extra.joinToString("\n"))
    }

    /** 세로로 긴 그림을 자를 조각들 (가로의 1.6배 높이, 가로의 25% 겹침). 그리 길지 않으면 한 조각 */
    fun tiles(width: Int, height: Int): List<Tile> {
        if (width <= 0 || height <= (width * 2.2f).toInt()) return listOf(Tile(0, height, 0, height))
        val tileH = (width * 1.6f).toInt()
        val overlap = (width * 0.25f).toInt()
        val starts = mutableListOf(0)
        while (starts.last() + tileH < height) starts += minOf(starts.last() + tileH - overlap, height - tileH)
        return starts.mapIndexed { i, s ->
            val e = minOf(s + tileH, height)
            val own0 = if (i == 0) 0 else (s + starts[i - 1] + tileH) / 2 // 겹친 부분의 가운데
            val own1 = if (i == starts.lastIndex) height else (starts[i + 1] + e) / 2
            Tile(s, e, own0, own1)
        }
    }

    /** 조각 안 비율(0~1) → 전체 그림 비율. 가운데가 이 조각이 맡은 자리 밖이면 null (옆 조각이 씀) */
    fun fromTile(b: Bubble, t: Tile, height: Int): Bubble? {
        val h = (t.end - t.start).toFloat()
        fun y(v: Float) = (t.start + v * h) / height
        val center = t.start + (b.top + b.bottom) / 2f * h
        if (center < t.ownStart || center >= t.ownEnd) return null
        return b.copy(top = y(b.top), bottom = y(b.bottom), bTop = y(b.bTop), bBottom = y(b.bBottom))
    }

    /** 바쁠 때(503) 대신 쓸 가벼운 Gemini (무료 한도도 더 넉넉) */
    const val GEMINI_LITE = "gemini-flash-lite-latest"
    const val MISTRAL_URL = "https://api.mistral.ai/v1/chat/completions"
    const val MISTRAL_MODEL = "mistral-small-latest"
    const val OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions"
    const val OPENROUTER_MODELS = "https://openrouter.ai/api/v1/models"
    const val LOCAL_MODEL = "qwen2.5vl:7b"

    /** "192.168.0.10:11434" 같은 입력 → OpenAI 방식 주소. 포트만 없으면 Ollama 기본 11434 */
    fun localUrl(input: String): String? {
        var s = input.trim().trimEnd('/')
        if (s.isEmpty()) return null
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        val afterScheme = s.substringAfter("://")
        val hostPort = afterScheme.substringBefore('/')
        if (hostPort.isEmpty()) return null
        val path = afterScheme.removePrefix(hostPort)
        val scheme = s.substringBefore("://")
        val hp = if (':' in hostPort) hostPort else "$hostPort:11434"
        val p = when {
            path.endsWith("/chat/completions") -> path
            path.endsWith("/v1") -> "$path/chat/completions"
            path.isEmpty() -> "/v1/chat/completions"
            else -> "$path/v1/chat/completions"
        }
        return "$scheme://$hp$p"
    }

    fun openAiBody(model: String, imageBase64: String, mime: String, jsonMode: Boolean = true, prompt: String = PROMPT): String = buildJsonObject {
        put("model", model)
        put("temperature", 0.2)
        if (jsonMode) put("response_format", buildJsonObject { put("type", "json_object") })
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", prompt) })
                    add(buildJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", "data:$mime;base64,$imageBase64") }) })
                })
            })
        })
    }.toString()

    /** OpenAI 방식 응답 → 말풍선들 */
    fun parseOpenAi(body: String): List<Bubble> = parseOpenAiResult(body).first

    fun parseOpenAiResult(body: String): Pair<List<Bubble>, Map<String, String>> {
        val root = json.parseToJsonElement(body).jsonObject
        val text = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            ?: return emptyList<Bubble>() to emptyMap()
        return parseResult(text)
    }

    /** OpenAI 방식 오류 응답 → 사람이 볼 말 */
    fun openAiError(provider: String, code: Int, body: String?): String {
        val msg = runCatching {
            val e = json.parseToJsonElement(body.orEmpty()).jsonObject["error"]
            (e as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: e?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        return when (code) {
            401, 403 -> "$provider 키가 올바르지 않아요"
            402 -> "$provider 크레딧이 필요해요"
            404 -> "$provider 모델을 찾을 수 없어요"
            429 -> "$provider 무료 사용량을 넘었어요"
            in 500..599 -> "$provider 서버가 바빠요"
            else -> "$provider 오류 $code" + (msg?.let { ": ${it.take(80)}" } ?: "")
        }
    }

    /** OpenRouter 모델 목록에서 그림을 읽을 수 있는 무료 모델 고르기 (잘 아는 계열 먼저) */
    fun pickOpenRouterModel(listBody: String): String? {
        val data = runCatching { json.parseToJsonElement(listBody).jsonObject["data"]?.jsonArray }.getOrNull() ?: return null
        val free = data.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val pricing = o["pricing"] as? JsonObject
            val isFree = id.endsWith(":free") || (pricing?.get("prompt")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() == 0.0 &&
                pricing["completion"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() == 0.0)
            val inputs = ((o["architecture"] as? JsonObject)?.get("input_modalities") as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            id.takeIf { isFree && "image" in inputs && !id.startsWith("openrouter/") }
        }
        val prefer = listOf("gemini", "qwen", "llama-4", "mistral", "gemma")
        return free.sortedBy { id -> prefer.indexOfFirst { it in id }.let { if (it < 0) prefer.size else it } }.firstOrNull()
    }

    fun url(model: String) = "https://generativelanguage.googleapis.com/v1beta/models/${model.trim().ifEmpty { DEFAULT_MODEL }}:generateContent"

    /** [thinking] = 생각을 짧게(thinkingLevel low). 그 설정을 모르는 모델이면 false 로 다시 */
    fun requestBody(imageBase64: String, mime: String, thinking: Boolean = true, prompt: String = PROMPT): String = buildJsonObject {
        put("contents", buildJsonArray {
            add(buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("inline_data", buildJsonObject { put("mime_type", mime); put("data", imageBase64) }) })
                    add(buildJsonObject { put("text", prompt) })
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
    fun parse(body: String): List<Bubble> = parseGeminiResult(body).first

    fun parseGeminiResult(body: String): Pair<List<Bubble>, Map<String, String>> {
        val root = json.parseToJsonElement(body).jsonObject
        val text = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            ?: return emptyList<Bubble>() to emptyMap()
        return parseResult(text)
    }

    /** 모델 답: {"items":[...], "names":{...}} 또는 (예전·작은 모델) 배열만 */
    fun parseResult(text: String): Pair<List<Bubble>, Map<String, String>> {
        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val s = cleaned.indexOf('{')
        val e = cleaned.lastIndexOf('}')
        val obj = if (s >= 0 && e > s && (cleaned.indexOf('[').let { it < 0 || it > s })) {
            runCatching { json.parseToJsonElement(cleaned.substring(s, e + 1)) as? JsonObject }.getOrNull()
        } else null
        if (obj != null && obj["items"] is JsonArray) {
            val names = (obj["names"] as? JsonObject)?.mapNotNull { (k, v) ->
                runCatching { v.jsonPrimitive.contentOrNull }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() && k.isNotBlank() }?.let { k.trim() to it }
            }?.toMap().orEmpty()
            return items(obj["items"] as JsonArray) to names
        }
        return parseItems(cleaned) to emptyMap()
    }

    /** 모델이 준 JSON 배열(코드 블록으로 감싸도 됨) → 말풍선들. 위치가 이상한 건 버림 */
    fun parseItems(text: String): List<Bubble> {
        val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arr = runCatching { json.parseToJsonElement(cleaned.substring(start, end + 1)) as? JsonArray }.getOrNull() ?: return emptyList()
        return items(arr)
    }

    private fun box(o: JsonObject, key: String): List<Float>? =
        runCatching { (o[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.doubleOrNull } }.getOrNull()
            ?.takeIf { it.size == 4 }?.map { (it / 1000.0).coerceIn(0.0, 1.0).toFloat() }
            ?.takeIf { it[2] > it[0] && it[3] > it[1] }

    private fun items(arr: JsonArray): List<Bubble> = arr.mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val (y0, x0, y1, x1) = box(o, "box_2d") ?: return@mapNotNull null
        val ko = runCatching { o["ko"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim().orEmpty()
        if (ko.isEmpty()) return@mapNotNull null
        // 말풍선 자리: 글자 자리를 품어야 함 (아니면 둘을 합침)
        val bb = box(o, "bubble_2d")
        val (by0, bx0, by1, bx1) = if (bb == null) listOf(y0, x0, y1, x1)
            else listOf(minOf(bb[0], y0), minOf(bb[1], x0), maxOf(bb[2], y1), maxOf(bb[3], x1))
        Bubble(y0, x0, y1, x1, runCatching { o["text"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim().orEmpty(), ko, by0, bx0, by1, bx1)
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
        put("v", CACHE_VERSION); put("w", width); put("h", height)
        put("items", buildJsonArray {
            for (b in bubbles) add(buildJsonObject {
                put("box_2d", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive(b.top * 1000)); add(kotlinx.serialization.json.JsonPrimitive(b.left * 1000))
                    add(kotlinx.serialization.json.JsonPrimitive(b.bottom * 1000)); add(kotlinx.serialization.json.JsonPrimitive(b.right * 1000))
                })
                put("bubble_2d", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive(b.bTop * 1000)); add(kotlinx.serialization.json.JsonPrimitive(b.bLeft * 1000))
                    add(kotlinx.serialization.json.JsonPrimitive(b.bBottom * 1000)); add(kotlinx.serialization.json.JsonPrimitive(b.bRight * 1000))
                })
                put("text", b.text); put("ko", b.translated)
            })
        })
    }.toString()

    fun fromCache(s: String): Triple<Int, Int, List<Bubble>>? = runCatching {
        val o = json.parseToJsonElement(s).jsonObject
        if ((o["v"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1) < CACHE_VERSION) return null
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
