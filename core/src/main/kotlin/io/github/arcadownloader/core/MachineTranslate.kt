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
        RU("러시아어", "RU", "ru"),
        TH("태국어", "TH", "th"),
    }

    /** 로마자로 읽은 글이 깨졌는지: 글자·숫자가 섞인 낱말(「310H」「79k」)이 많으면 영어가 아님 */
    fun garbledLatin(latin: List<String>): Boolean {
        val tokens = latin.joinToString(" ").split(Regex("[^A-Za-z0-9]+")).filter { it.length >= 2 }
        if (tokens.size < 6) return false
        val mixed = tokens.count { t -> t.any(Char::isDigit) && t.any(Char::isLetter) }
        return mixed >= 3 && mixed >= tokens.size * 0.15f
    }

    /** 가로로 읽는 언어 (일본어·중국어 말고는 줄을 띄어서 이어 붙임) */
    val Source.spaced get() = this != Source.JA && this != Source.ZH

    private fun isCyrillic(c: Char) = c in '\u0400'..'\u04FF'
    private fun isThai(c: Char) = c in '\u0E00'..'\u0E7F'
    private val ENGLISH = setOf("the", "you", "and", "to", "is", "it", "what", "this", "that", "are", "i'm", "don't", "me", "my", "your", "of", "in", "no", "yes", "oh", "just", "so", "we", "he", "she", "do", "not", "can", "be", "have")

    /**
     * 러시아어·태국어 알아보기. ML Kit 은 키릴·태국 문자를 못 읽어서 Tesseract(러시아어 [rus], 태국어 [tha]: 글자, 확신 0~100)로 읽은 것으로 봄.
     * 흔한 영어 단어가 꽤 보이면 영어로 두고(null), 확신 높은 키릴·태국 글자가 충분할 때만.
     * 키릴 문자를 로마자로 읽으면 「310H」「hhh00」처럼 숫자가 섞인 낱말이 많이 나옴 → 그러면 러시아어 확신 기준을 낮춤
     * (재요청 캡처: 러시아어 만화가 「SHYDAOHT OW 507」처럼 깨져 영어로 번역됨 — 깨진 글자 속 「Oh」 가 영어 단어로 세어졌음).
     */
    fun otherScript(latin: List<String>, rus: List<Pair<String, Int>>, tha: List<Pair<String, Int>>, cjk: List<String> = emptyList()): Source? {
        // 중국어 인식(ML Kit, 일본 만화 모델은 무엇이든 일본어로 읽어 버려서 안 씀)으로 한자·가나가 또렷이 읽히면 러시아어·태국어가 아님
        // (재요청 캡처: 세로쓰기 중국어를 로마자로 읽으니 깨져 보여 러시아어로 잘못 정하고 엉터리 번역이 됨)
        val c = cjk.joinToString("").filter(Char::isLetter)
        val hanKana = c.count { it in '\u3041'..'\u30FA' || it in '\u4E00'..'\u9FFF' }
        if (hanKana >= 8 && hanKana >= c.length * 0.4f) return null
        val garbled = garbledLatin(latin)
        val sureRus = rus.filter { it.second >= if (garbled) 40 else 65 }.joinToString("") { it.first }
        val cyr = sureRus.count(::isCyrillic)
        val sureTha = tha.filter { it.second >= 45 }.joinToString("") { it.first }
        val thai = sureTha.count(::isThai)
        val tokens = latin.joinToString(" ").lowercase().split(Regex("[^a-z0-9']+")).filter { it.isNotBlank() }
        val english = tokens.count { it in ENGLISH }
        return when {
            !garbled && english >= 3 && english >= tokens.size * 0.12f -> null
            thai >= 10 && thai >= sureTha.count(Char::isLetter) * 0.7f -> Source.TH
            cyr >= 10 && cyr >= sureRus.count(Char::isLetter) * 0.8f -> Source.RU
            else -> null
        }
    }

    /** 이미 읽어 둔 대사로 언어 알아보기. 가나가 꽤 있으면 일본어, 한자만이면 중국어. 글자가 너무 적으면 null */
    fun detect(samples: List<String>): Source? {
        val s = samples.joinToString("")
        val kana = s.count(::isKana)
        val han = s.count { it in '\u4E00'..'\u9FFF' }
        val latin = s.count { it in 'a'..'z' || it in 'A'..'Z' }
        val cyr = s.count(::isCyrillic)
        val thai = s.count(::isThai)
        return when {
            thai >= 8 && thai > kana + han + latin -> Source.TH
            cyr >= 8 && cyr > kana + han + latin -> Source.RU
            kana + han + latin < 8 -> null
            latin > (kana + han) * 2 -> Source.EN
            kana * 4 >= kana + han -> Source.JA
            else -> Source.ZH
        }
    }

    private fun isKana(c: Char) = c in '\u3041'..'\u3096' || c in '\u30A1'..'\u30FA'
    /** 일본어 글에는 거의 안 나오는 중국어 글자 */
    private const val CHINESE_ONLY = "你妳们們这這吗嗎吧呢啊哪怎么麼她它给让讓还没说话对谁为爱过嘛啦咱俩跟您谢现样时"

    /**
     * 같은 글자들을 세 가지로 읽은 결과로 언어 정하기.
     * 세로쓰기 일본어를 일반 글자 인식으로 읽으면 가나가 깨져 중국어·영어처럼 보이므로, **확실한 증거가 있을 때만** 중국어·영어로 보고 나머지는 일본어.
     * [manga] = 일본어 만화 모델, [chinese] = 중국어 인식, [latin] = 로마자도 읽는 인식
     */
    fun decide(manga: List<String>, chinese: List<String>, latin: List<String>): Source {
        val words = latin.flatMap { Regex("[A-Za-z']{3,}").findAll(it).map { m -> m.value } }
        val letters = latin.sumOf { t -> t.count(Char::isLetter) }
        if (words.size >= 4 && words.sumOf { it.length } >= letters * 0.6) return Source.EN
        val m = manga.joinToString("").filter(Char::isLetter)
        val kana = if (m.isEmpty()) 0f else m.count(::isKana).toFloat() / m.length
        val z = chinese.joinToString("")
        val marks = z.filter { it in CHINESE_ONLY }
        val han = z.count { it in '\u4E00'..'\u9FFF' }
        return if (kana < 0.5f && marks.length >= 3 && marks.toSet().size >= 2 && marks.length >= han * 0.06f) Source.ZH else Source.JA
    }

    enum class Problem { KEY, QUOTA, BUSY, OTHER }

    private const val FREE = "https://api-free.deepl.com"
    private const val PRO = "https://api.deepl.com"

    /** 무료 키는 `:fx` 로 끝남. 키 모양만으로 모를 수 있어 나머지 주소도 차례로 */
    fun deeplHosts(key: String) = if (key.trim().endsWith(":fx")) listOf(FREE) else listOf(PRO, FREE)

    /** 만화 대사용 말투 지시 (DeepL custom_instructions: 10개, 하나에 300자까지) */
    private val tone = listOf(
        "These lines are consecutive manga speech bubbles in reading order. Translate them as one flowing conversation. If a sentence continues across bubbles, keep it open with connective endings (~는데, ~니까, ~고, ~면) instead of ending it in every bubble.",
        "Write natural spoken Korean like a published Korean manga. Avoid stiff, literal, textbook phrasing.",
        "Vary sentence endings as real speech does: ~할게, ~할래, ~잖아, ~거든, ~지, ~네, ~더라, ~냐, ~라고. Do not keep repeating ~할 거야, ~것이다 or ~입니다.",
        "Use casual speech (반말) by default; polite speech (존댓말) only when the speaker is clearly polite in the original. Never mix them for one speaker.",
        "Drop pronouns Korean would leave out. Avoid 당신, 그녀 and 그; use the name, a title or nothing.",
        "Keep the strength and emotion, including rough or excited speech. Keep lines short enough for a bubble. Do not explain.",
    )

    /** 사용자가 적은 인물·말투 메모를 지시로 (줄마다, 너무 길면 나눔. 최대 4개) */
    fun instructions(memo: String): List<String> {
        val notes = mutableListOf<String>()
        for (line in memo.lines().map(::clean).filter { it.isNotEmpty() }.flatMap { it.chunked(240) }) {
            if (notes.isNotEmpty() && notes.last().length + line.length < 240) notes[notes.size - 1] += " / $line" else notes += line
        }
        return tone + notes.take(4).map { "Characters, names and tone to follow: $it" }
    }

    /** [context] = 앞뒤 대사 (번역되지 않고 글자 수에도 안 들어감). [instructions] 가 비면 지시 없이 */
    fun deeplBody(texts: List<String>, context: String, from: Source, instructions: List<String> = emptyList()): String = JsonObject(buildMap {
        if (instructions.isNotEmpty()) put("custom_instructions", JsonArray(instructions.take(10).map { JsonPrimitive(it.take(300)) }))
        put("text", JsonArray(texts.map { JsonPrimitive(it) }))
        put("source_lang", JsonPrimitive(from.deepl))
        put("target_lang", JsonPrimitive("KO"))
        if (context.isNotBlank()) put("context", JsonPrimitive(context))
    }).toString()

    fun parseDeepl(body: String): List<String> =
        Json.parseToJsonElement(body).jsonObject.getValue("translations").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content.trim() }

    /** 대화를 한 덩어리로(한 줄 = 말풍선 하나) 보낸 답을 말풍선별로. 줄 수가 다르면 null (→ 하나씩 다시) */
    fun splitLines(text: String, count: Int): List<String>? =
        text.lines().map(::clean).filter { it.isNotEmpty() }.takeIf { it.size == count }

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

    fun geminiBody(texts: List<String>, previous: List<Pair<String, String>>, title: String, from: Source, memo: String = ""): String {
        val prompt = buildString {
            append("만화 대사를 ${from.label}에서 한국어로 번역해 줘. 결과는 반드시 한국어(영어 등 다른 언어 금지). 작품 제목: $title\n")
            append("- 말풍선을 읽는 순서대로 줬어. 앞뒤 흐름을 보고 인물마다 말투(반말·존댓말)와 호칭, 이름 표기를 일정하게.\n")
            append("- 한 문장이 여러 말풍선에 나뉘면 번역도 이어지게. 말끝을 다양하게(~할게, ~할래, ~잖아, ~거든, ~지, ~네), \"~할 거야\" 를 되풀이하지 말 것.\n")
            append("- 자연스러운 구어체로, 원문의 뜻과 세기를 그대로, 말풍선에 들어가게 짧게. 설명·주석 금지.\n")
            append("- 입력과 개수·순서가 같은 JSON 문자열 배열만 돌려줘.\n")
            if (memo.isNotBlank()) append("- 인물·말투 메모: ${memo.trim()}\n")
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
