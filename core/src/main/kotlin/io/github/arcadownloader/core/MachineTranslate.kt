package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 번역기(DeepL·Azure) 요청 만들기와 응답 읽기. 보내는 것은 대사 글자뿐 (그림은 안 보냄) */
object MachineTranslate {
    /** 원문 언어 */
    enum class Source(val label: String, val deepl: String, val code: String) {
        JA("일본어", "JA", "ja"),
        ZH("중국어", "ZH", ""),
        EN("영어", "EN", "en"),
    }

    /** 읽힌 글자로 언어 알아보기. 가나가 꽤 있으면 일본어, 한자만이면 중국어. 글자가 너무 적으면 null */
    fun detect(samples: List<String>): Source? {
        val s = samples.joinToString("")
        val kana = s.count { it in '\u3041'..'\u3096' || it in '\u30A1'..'\u30FA' }
        val han = s.count { it in '\u4E00'..'\u9FFF' }
        val latin = s.count { it in 'a'..'z' || it in 'A'..'Z' }
        return when {
            kana + han + latin < 8 -> null
            latin > (kana + han) * 2 -> Source.EN
            // 일본어 대사는 보통 절반 넘게 가나. 중국어를 일본어 인식으로 읽으면 가나가 조금 섞여 나오기도 함
            kana * 4 >= kana + han -> Source.JA
            else -> Source.ZH
        }
    }

    enum class Problem { KEY, QUOTA, BUSY, OTHER }

    private const val FREE = "https://api-free.deepl.com"
    private const val PRO = "https://api.deepl.com"

    /** 무료 키는 `:fx` 로 끝남. 키 모양만으로 모를 수 있어 나머지 주소도 차례로 */
    fun deeplHosts(key: String) = if (key.trim().endsWith(":fx")) listOf(FREE) else listOf(PRO, FREE)

    /** [context] = 앞뒤 대사 (번역되지 않고 글자 수에도 안 들어감) */
    fun deeplBody(texts: List<String>, context: String, from: Source): String = JsonObject(buildMap {
        put("text", JsonArray(texts.map { JsonPrimitive(it) }))
        put("source_lang", JsonPrimitive(from.deepl))
        put("target_lang", JsonPrimitive("KO"))
        if (context.isNotBlank()) put("context", JsonPrimitive(context))
    }).toString()

    fun parseDeepl(body: String): List<String> =
        Json.parseToJsonElement(body).jsonObject.getValue("translations").jsonArray.map { clean(it.jsonObject.getValue("text").jsonPrimitive.content) }

    /** 쓴 글자 수 / 한도 */
    fun parseDeeplUsage(body: String): Pair<Long, Long>? = runCatching {
        val o = Json.parseToJsonElement(body).jsonObject
        o.getValue("character_count").jsonPrimitive.longOrNull!! to o.getValue("character_limit").jsonPrimitive.longOrNull!!
    }.getOrNull()

    fun azureUrl(from: Source) = "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&to=ko" +
        // 중국어는 간체·번체를 알아서 알아보게 안 적음
        (if (from.code.isEmpty()) "" else "&from=${from.code}")

    fun azureBody(texts: List<String>): String = JsonArray(texts.map { JsonObject(mapOf("Text" to JsonPrimitive(it))) }).toString()

    fun parseAzure(body: String): List<String> = Json.parseToJsonElement(body).jsonArray.map {
        clean(it.jsonObject.getValue("translations").jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content)
    }

    /** 응답 코드 → 무슨 문제인지 (DeepL 456 = 글자 한도 다 씀, Azure 403 = 키 또는 한도) */
    fun problem(code: Int): Problem = when (code) {
        401, 403 -> Problem.KEY
        456 -> Problem.QUOTA
        429, in 500..599 -> Problem.BUSY
        else -> Problem.OTHER
    }

    /** 앞 쪽 대사 + 이 쪽 대사 (너무 길면 뒤쪽 [max] 글자) */
    fun context(previous: List<String>, current: List<String>, max: Int = 1500): String =
        (previous.takeLast(12) + current).joinToString("\n").takeLast(max)

    // ---- Gemini (선택): 대사 글자만 보내고 번호 붙은 JSON 배열로 받음 ----

    fun geminiUrl(model: String) = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

    fun geminiBody(texts: List<String>, previous: List<Pair<String, String>>, title: String, from: Source): String {
        val prompt = buildString {
            append("만화 대사를 ${from.label}에서 한국어로 번역해 줘. 작품 제목: $title\n")
            append("- 말풍선을 읽는 순서대로 줬어. 앞뒤 흐름을 보고 인물마다 말투(반말·존댓말)와 호칭, 이름 표기를 일정하게.\n")
            append("- 자연스러운 구어체로, 원문의 뜻과 세기를 그대로, 말풍선에 들어가게 짧게. 설명·주석 금지.\n")
            append("- 입력과 개수·순서가 같은 JSON 문자열 배열만 돌려줘.\n")
            if (previous.isNotEmpty()) append("앞 대사(번역하지 말고 참고):\n" + previous.takeLast(20).joinToString("\n") { "${it.first} → ${it.second}" } + "\n")
            append("번역할 대사:\n" + JsonArray(texts.map { JsonPrimitive(it) }))
        }
        fun obj(vararg p: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf(*p))
        return obj(
            "contents" to JsonArray(listOf(obj("parts" to JsonArray(listOf(obj("text" to JsonPrimitive(prompt))))))),
            "generationConfig" to obj("responseMimeType" to JsonPrimitive("application/json"), "temperature" to JsonPrimitive(0.4)),
        ).toString()
    }

    /** 개수가 안 맞거나 막혔으면 null (→ 다음 번역기로) */
    fun parseGemini(body: String, count: Int): List<String>? = runCatching {
        val text = Json.parseToJsonElement(body).jsonObject.getValue("candidates").jsonArray.first().jsonObject
            .getValue("content").jsonObject.getValue("parts").jsonArray.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("")
        Json.parseToJsonElement(text.substring(text.indexOf('['), text.lastIndexOf(']') + 1)).jsonArray.map { clean(it.jsonPrimitive.content) }
    }.getOrNull()?.takeIf { it.size == count && it.none(String::isBlank) }

    fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
