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
    /** 원문 언어. [deepl]·[code] = 번역기에 보내는 이름, [polite] = 존댓말로 옮길 표시(말투 지시와 [Tone] 이 씀) */
    enum class Source(val label: String, val deepl: String, val code: String, val script: Script, internal val manner: String, internal val polite: Regex? = null) {
        JA("일본어", "JA", "ja", Script.CJK, "です/ます means 존댓말; plain forms mean 반말. Render 先輩 as 선배, お兄ちゃん as 오빠 or 형, お姉ちゃん as 누나 or 언니.", Regex("です|ます|ません|ました|でした|ください|ございま|でしょう")),
        ZH("중국어", "ZH", "", Script.CJK, "您 or 请 means 존댓말; 你 between friends means 반말. Render 哥, 姐 as 형/오빠, 누나/언니. Choose the sense that fits comic dialogue, not news style.", Regex("您|请|請")),
        EN("영어", "EN", "en", Script.LATIN, "English does not mark politeness: use 반말 between friends, and 존댓말 to strangers, bosses or with sir/ma'am.", Regex("\\b(sir|ma'am|madam|please)\\b", RegexOption.IGNORE_CASE)),
        RU("러시아어", "RU", "ru", Script.CYRILLIC, "ты means 반말; вы or -те imperatives to one person mean 존댓말. братец, брат as 형 or 오빠.", Regex("(?<!\\p{L})(вы|вас|вам|вами|ваш\\p{L}*|\\p{L}{3,}йте|пожалуйста)(?!\\p{L})", RegexOption.IGNORE_CASE)),
        TH("태국어", "TH", "th", Script.THAI, "ครับ, ค่ะ, คะ mean 존댓말; without them use 반말. Render รุ่นพี่ as 선배, พี่ as 형/오빠/누나/언니. Particles นะ, สิ, ล่ะ set the mood; do not translate them literally.", Regex("ครับ|ค่ะ|คะ|ขอรับ")),
        ES("스페인어", "ES", "es", Script.LATIN, "tú/vos means 반말; usted means 존댓말.", Regex("\\b(usted|ustedes|señor|señora)\\b", RegexOption.IGNORE_CASE)),
        PT("포르투갈어", "PT", "pt", Script.LATIN, "você/tu between friends means 반말; o senhor/a senhora means 존댓말.", Regex("\\b(senhor|senhora)\\b", RegexOption.IGNORE_CASE)),
        FR("프랑스어", "FR", "fr", Script.LATIN, "tu means 반말; vous to one person means 존댓말.", Regex("\\b(vous|votre|vos)\\b", RegexOption.IGNORE_CASE)),
        DE("독일어", "DE", "de", Script.LATIN, "du means 반말; Sie means 존댓말.", Regex("(?<=\\s)(Sie|Ihnen|Ihre?n?)\\b")),
        IT("이탈리아어", "IT", "it", Script.LATIN, "tu means 반말; Lei means 존댓말.", Regex("(?<=\\s)Lei\\b|\\bsignor[ea]?\\b")),
        NL("네덜란드어", "NL", "nl", Script.LATIN, "jij/je means 반말; u means 존댓말.", Regex("\\b(u|uw)\\b")),
        PL("폴란드어", "PL", "pl", Script.LATIN, "ty means 반말; pan/pani means 존댓말.", Regex("\\b(pan|pani|pana)\\b", RegexOption.IGNORE_CASE)),
        TR("튀르키예어", "TR", "tr", Script.LATIN, "sen means 반말; siz to one person means 존댓말.", Regex("\\b(siz|sizi|size|sizin|efendim)\\b", RegexOption.IGNORE_CASE)),
        VI("베트남어", "VI", "vi", Script.LATIN, "cậu/tớ, mày/tao mean 반말; ạ, dạ mean 존댓말. Render anh, chị as 형/오빠, 누나/언니.", Regex("(?<!\\p{L})(ạ|dạ|thưa)(?!\\p{L})", RegexOption.IGNORE_CASE)),
        ID("인도네시아어", "ID", "id", Script.LATIN, "kamu/aku, lu/gue mean 반말; Anda/saya mean 존댓말.", Regex("\\b(Anda|saya|Bapak|Ibu)\\b")),
        UK("우크라이나어", "UK", "uk", Script.CYRILLIC, "ти means 반말; ви to one person means 존댓말.", Regex("(?<!\\p{L})(ви|вас|вам|ваш\\p{L}*)(?!\\p{L})", RegexOption.IGNORE_CASE)),
        EL("그리스어", "EL", "el", Script.GREEK, "εσύ means 반말; εσείς to one person means 존댓말."),
        AR("아랍어", "AR", "ar", Script.ARABIC, "Use 반말 between friends; 존댓말 with سيدي or حضرتك.", Regex("سيدي|سيدتي|حضرتك")),
        FA("페르시아어", "FA", "fa", Script.ARABIC, "تو means 반말; شما to one person means 존댓말.", Regex("شما")),
        HI("힌디어", "HI", "hi", Script.DEVANAGARI, "तू/तुम mean 반말; आप means 존댓말.", Regex("आप")),
        TA("타밀어", "TA", "ta", Script.TAMIL, "நீ means 반말; நீங்கள் to one person means 존댓말.", Regex("நீங்கள்|உங்கள்")),
        TE("텔루구어", "TE", "te", Script.TELUGU, "నువ్వు means 반말; మీరు to one person means 존댓말.", Regex("మీరు|మీకు"));

        /** 이 언어를 읽는 모델 */
        val reader get() = if (this == VI) Script.VIETNAMESE else script
        /** 낱말을 띄어 쓰는 언어 (일본어·중국어만 붙여 씀) */
        val spaced get() = script != Script.CJK
        /** 그림 칸을 오른쪽부터 읽는 언어 (중국어는 세로쓰기일 때만이라 따로) */
        val rtl get() = this == JA || script == Script.ARABIC
    }

    /** 로마자 언어마다 아주 흔한 낱말과 그 언어에만 있는 글자 */
    private val WORDS = mapOf(
        Source.EN to ("the you and to is it what this that are i'm don't my your of in yes oh just we he she do not can be have was for with so me on but get all know like here how why who it's that's you're no if at now out up" to ""),
        Source.ES to ("el que los las una por para con esto está estás pero como más muy aquí qué sí tu mi te me lo se es un y yo él ella eso hay vamos gracias bien nada todo ahora tengo quiero puede eres" to "ñ¿¡"),
        Source.PT to ("o os uma por para com isso está você não mas como mais muito aqui que sim eu ele ela é um do da em meu minha te me se vamos obrigado bem nada tudo agora tenho quero pode foi" to "ãõ"),
        Source.FR to ("le les une des pour avec ça est c'est pas mais comme plus très ici que qui oui non je tu il elle on nous vous mon ma ton de du et un j'ai rien tout suis es bien quoi moi toi fais" to "œêè«»ëû"),
        Source.DE to ("der die das und ist nicht ich du er sie wir was mit für auf ein eine den dem zu so aber wie hier ja nein mein dein mich dich es noch nur auch doch habe hast bist bin war schon" to "ßäöü"),
        Source.IT to ("il gli una per con questo è non ma come più molto qui che sì no io tu lui lei un del della di mio mia ti mi si sono sei bene niente tutto ora ho hai cosa perché anche" to "òìù"),
        Source.NL to ("de het een en is niet ik je jij hij zij we wat met voor op maar hoe hier ja nee mijn jouw dat dit te van heb hebt ben bent was nog ook wel geen" to ""),
        Source.PL to ("się nie to jest co na do w z że jak tak ja ty on ona my mnie ci mi go czy ale już tylko tu tego jestem jesteś ma mam dobrze bardzo" to "łąęśźżćń"),
        Source.TR to ("bir bu ne ve için ama çok değil ben sen o biz var yok mı mi mu da de gibi daha evet hayır şey nasıl beni seni bana sana iyi ki her" to "ğış"),
        Source.VI to ("là không có của và tôi cậu tớ anh em này đó gì cho được rồi với mà thì đã sẽ ở một người đi chị ta nó sao vậy đang" to "ăơưđạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ"),
        Source.ID to ("yang dan di ini itu tidak aku kamu apa ya dengan untuk ada saja sudah akan bisa kita dia kau nggak gak lagi jangan mau tapi kenapa saya ke dari juga harus belum sini" to ""),
    ).mapValues { (_, v) -> v.first.split(' ').toSet() to v.second }

    /** 로마자 언어의 흔한 낱말이 얼마나 들었는지 (다른 문자를 로마자로 잘못 읽은 글이면 낮음) */
    fun latinShare(text: String): Float {
        val tokens = Regex("[\\p{L}']+").findAll(text.lowercase().replace('’', '\'')).map { it.value }.toList()
        return if (tokens.size < 4) 0f else WORDS.values.maxOf { w -> tokens.count { it.length > 1 && it in w.first } } / tokens.size.toFloat()
    }

    /** 로마자로 쓴 글이 어느 언어인지. 뚜렷하지 않으면 null */
    fun latinLanguage(text: String): Source? {
        val t = text.lowercase().replace('’', '\'')
        val tokens = Regex("[\\p{L}']+").findAll(t).map { it.value }.toList()
        if (tokens.size < 3) return null
        val score = WORDS.mapValues { (_, v) -> tokens.count { it in v.first } + minOf(tokens.size * 0.5f, t.count { it in v.second } * 0.7f) }
        val best = score.maxByOrNull { it.value }!!
        val next = score.filterKeys { it != best.key }.maxOf { it.value }
        return best.key.takeIf { best.value >= 2 && best.value >= tokens.size * 0.12f && best.value >= next * 1.25f }
    }

    /** 이미 읽은 글([script] 모델로)의 언어. 글자가 적거나 뚜렷하지 않으면 null */
    fun languageOf(text: String, script: Script): Source? {
        val n = text.count(script::owns)
        return when (script) {
            Script.LATIN -> latinLanguage(text)
            Script.CJK -> if (n < 4) null else if (text.count(Script::isKana) >= n * 0.15f) Source.JA else Source.ZH
            Script.CYRILLIC -> if (n < 4) null else if (ukrainian(text, n)) Source.UK else Source.RU
            Script.ARABIC -> if (n < 4) null else if (text.count { it in "پچژگکی" } >= maxOf(2f, n * 0.03f)) Source.FA else Source.AR
            Script.KOREAN -> null
            Script.VIETNAMESE -> Source.VI
            else -> if (n < 4) null else Source.entries.first { it.script == script }
        }
    }

    private val UKRAINIAN = "що це він вона вони але мені тобі мене тебе чому хто зараз дуже немає треба також якщо робиш".split(' ').toSet()

    /** 러시아어에 없는 글자(і ї є ґ)나 낱말로. 러시아어에만 있는 글자(ы э ъ ё)가 있으면 아님 */
    private fun ukrainian(text: String, n: Int): Boolean {
        if (text.any { it in "ыэъёЫЭЪЁ" }) return false
        val own = text.count { it in "іїєґІЇЄҐ" }
        val words = Regex("\\p{L}+").findAll(text.lowercase()).map { it.value }.filter { it in UKRAINIAN }.distinct().count()
        return own >= maxOf(2f, n * 0.02f) || words >= (if (own > 0) 1 else 2)
    }

    /** 저장해 둔 대사로 언어 알아보기 (가장 많은 문자로) */
    fun detect(samples: List<String>): Source? {
        val s = samples.joinToString("\n")
        val script = (Script.entries - Script.VIETNAMESE).maxByOrNull { k -> s.count(k::owns) } ?: return null
        return if (s.count(script::owns) < 8) null else languageOf(s, script)
    }

    /** GONE = 이 번역기(모델)를 지금 아예 못 씀 */
    enum class Problem { KEY, QUOTA, BUSY, GONE, OTHER }

    private const val FREE = "https://api-free.deepl.com"
    private const val PRO = "https://api.deepl.com"

    /** 무료 키는 `:fx` 로 끝남. 키 모양만으로 모를 수 있어 나머지 주소도 차례로 */
    fun deeplHosts(key: String) = if (key.trim().endsWith(":fx")) listOf(FREE) else listOf(PRO, FREE)

    /** 만화 대사용 말투 지시 (DeepL custom_instructions: 10개, 하나에 300자까지) */
    private fun tone(from: Source) = listOf(
        "These lines are consecutive comic speech bubbles in reading order. Translate them as one flowing conversation. If a sentence continues across bubbles, keep it open with connective endings (~는데, ~니까, ~고, ~면) instead of ending it in every bubble.",
        "Write natural spoken Korean like a published Korean comic. Avoid stiff, literal, textbook phrasing. Vary sentence endings: ~할게, ~할래, ~잖아, ~거든, ~지, ~네, ~더라, ~냐. Do not keep repeating ~할 거야 or ~것이다.",
        "Use casual speech (반말) by default; polite speech (존댓말) only when the speaker is clearly polite in the original. Never mix them for one speaker.",
        from.manner.take(300),
        "Drop pronouns Korean would leave out. Avoid 당신, 그녀 and 그; use the name, a title or nothing. Keep the strength and emotion, including rough or excited speech. Keep lines short enough for a bubble. Do not explain.",
        "The text was read from images and may contain small misread letters: silently read the intended word from context. Output only Korean, never another language, and never add lines that are not in the source.",
    )

    /** 사용자가 적은 인물·말투 메모를 지시로 (줄마다, 너무 길면 나눔. 최대 4개) */
    fun instructions(memo: String, from: Source = Source.JA): List<String> {
        val notes = mutableListOf<String>()
        for (line in memo.lines().map(::clean).filter { it.isNotEmpty() }.flatMap { it.chunked(240) }) {
            if (notes.isNotEmpty() && notes.last().length + line.length < 240) notes[notes.size - 1] += " / $line" else notes += line
        }
        return tone(from) + notes.take(4).map { "Characters, names and tone to follow: $it" }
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

    fun azureUrl(from: Source, html: Boolean = false) = "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&to=ko" +
        // 중국어는 간체·번체를 알아서 알아보게 안 적음
        (if (from.code.isEmpty()) "" else "&from=${from.code}") + if (html) "&textType=html" else ""

    /** 포털에 적힌 「Korea Central」도 받게 */
    fun azureRegion(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()

    fun azureBody(texts: List<String>): String = JsonArray(texts.map { JsonObject(mapOf("Text" to JsonPrimitive(it))) }).toString()

    fun parseAzure(body: String): List<String> = Json.parseToJsonElement(body).jsonArray.map {
        clean(it.jsonObject.getValue("translations").jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content)
    }

    /** 응답 코드 → 무슨 문제인지 (DeepL 456 = 글자 한도 다 씀, Azure 403 = 키 또는 한도) */
    fun problem(code: Int): Problem = when (code) {
        401, 403 -> Problem.KEY
        456 -> Problem.QUOTA
        404 -> Problem.GONE
        429, in 500..599 -> Problem.BUSY
        else -> Problem.OTHER
    }

    /** 앞 쪽 대사 + 이 쪽 대사 (너무 길면 뒤쪽 [max] 글자) */
    fun context(previous: List<String>, current: List<String>, max: Int = 1500): String =
        (previous.takeLast(12) + current).joinToString("\n").takeLast(max)

    // ---- Gemini (선택): 대사 글자만 보내고 번호 붙은 JSON 배열로 받음 ----

    /** Gemini 오류가 무슨 문제인지와, 기다리라는 시간(밀리초, 모르면 0). 무료 키는 분당 한도(잠깐 기다리면 됨)와 하루 한도(오늘은 끝)가 따로 있음 */
    fun geminiProblem(code: Int, body: String): Pair<Problem, Long> = when {
        code == 400 && body.contains("API_KEY_INVALID") -> Problem.KEY to 0L
        code == 429 && body.contains("PerDay", ignoreCase = true) -> Problem.QUOTA to 0L
        code == 429 -> Problem.BUSY to (Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull() ?: 0L) * 1000
        else -> problem(code) to 0L
    }

    fun geminiUrl(model: String) = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

    fun geminiBody(texts: List<String>, previous: List<Pair<String, String>>, title: String, from: Source, memo: String = "", /** 다른 언어 대사도 섞여 있음 */ others: List<Source> = emptyList()): String {
        val rules = buildString {
            append("너는 만화를 한국어로 옮기는 전문 번역가야. ${from.label} 만화 대사를 한국 정식 발매본처럼 자연스럽게 옮겨 줘.\n")
            append("- 결과는 반드시 한국어만. 원문이나 다른 언어를 남기지 말 것. 원문에 없는 말·설명·주석을 보태지 말 것.\n")
            if (others.isNotEmpty()) append("- ${others.joinToString("·") { it.label }} 대사도 섞여 있어. 그것도 한국어로.\n")
            append("- 대사는 읽는 차례대로야. 앞뒤를 보고 누가 누구에게 하는 말인지 짐작해서, 인물마다 말투(반말·존댓말)와 호칭·이름 표기를 끝까지 똑같이.\n")
            append("- 기본은 반말. 원문이 분명히 공손할 때만 존댓말. 이 언어의 단서: ${from.manner}\n")
            append("- 입으로 하는 말처럼: 직역투 금지. \"당신·그녀·그것\" 대신 이름·호칭을 쓰거나 생략. 말끝은 다양하게(~할게, ~할래, ~잖아, ~거든, ~지, ~네, ~냐, ~더라).\n")
            append("  예: \"나는 당신을 기다리고 있었습니다\" (X) → \"기다렸잖아\" (O), \"그것은 불가능합니다\" (X) → \"그건 안 돼\" (O)\n")
            append("- 한 문장이 여러 대사로 나뉘면 번역도 ~는데, ~니까, ~고 처럼 이어지게. 감정과 세기(욕·비명·속삭임)는 그대로, 말풍선에 들어가게 짧게.\n")
            append("- 글자 인식으로 읽은 글이라 글자가 조금 틀렸을 수 있어. 문맥으로 바로잡아 읽되, 도저히 뜻을 모르겠으면 ko 를 빈 문자열로.\n")
            append("- 답은 JSON 배열만: [{\"n\":번호,\"ko\":\"번역\"}]. 번호는 입력과 똑같이, 빠짐없이.\n")
            if (memo.isNotBlank()) append("- 인물·말투 메모(가장 우선): ${memo.trim()}\n")
        }
        val ask = buildString {
            append("작품 제목: $title\n")
            if (previous.isNotEmpty()) append("앞 대사(참고만, 답에 넣지 말 것):\n" + previous.takeLast(20).joinToString("\n") { "${it.first} → ${it.second}" } + "\n")
            append("번역할 대사:\n" + JsonArray(texts.mapIndexed { i, t -> JsonObject(mapOf("n" to JsonPrimitive(i + 1), "text" to JsonPrimitive(t))) }))
        }
        fun obj(vararg p: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf(*p))
        fun text(s: String) = obj("parts" to JsonArray(listOf(obj("text" to JsonPrimitive(s)))))
        return obj(
            "systemInstruction" to text(rules),
            "contents" to JsonArray(listOf(text(ask))),
            "generationConfig" to obj("responseMimeType" to JsonPrimitive("application/json")),
        ).toString()
    }

    /** 대사별 번역 (""= 뜻을 모르겠다고 한 것, null = 답에서 빠진 것). 답이 없거나 막혔으면 null. 번호로 맞추므로 하나가 빠져도 뒤가 밀리지 않음 */
    fun parseGemini(body: String, count: Int): List<String?>? = runCatching {
        val text = Json.parseToJsonElement(body).jsonObject.getValue("candidates").jsonArray.first().jsonObject
            .getValue("content").jsonObject.getValue("parts").jsonArray.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }.joinToString("")
        val a = Json.parseToJsonElement(text.substring(text.indexOf('['), text.lastIndexOf(']') + 1)).jsonArray
        if (a.all { it is JsonPrimitive }) return@runCatching a.map { clean(it.jsonPrimitive.content) }.takeIf { it.size == count }
        val out = MutableList<String?>(count) { null }
        for (e in a) {
            val o = e.jsonObject
            val n = o["n"]?.jsonPrimitive?.content?.toIntOrNull() ?: continue
            if (n in 1..count) out[n - 1] = clean(o["ko"]?.jsonPrimitive?.content.orEmpty())
        }
        out
    }.getOrNull()?.takeIf { l -> l.any { it != null } }

    /**
     * 번역 결과가 못 쓸 것인지: 한국어가 아님, 원문 글자가 그대로 남음, 원문보다 터무니없이 긺, 같은 말을 끝없이 되풀이.
     * 이런 글을 그려 넣느니 원본 그대로 두는 편이 나음.
     */
    fun unusable(source: String, ko: String, from: Source): Boolean {
        if (ko.isBlank()) return true
        val letters = ko.count(Char::isLetter)
        val hangul = ko.count(Script.KOREAN::owns)
        val src = source.count(Char::isLetter)
        if (letters == 0) return src > 2
        // 「OK」「TV」처럼 짧은 로마자는 그대로 둘 수 있음
        if (hangul == 0) return !(letters <= 4 && ko.all { !it.isLetter() || Script.LATIN.owns(it) })
        val left = ko.count { it.isLetter() && !Script.KOREAN.owns(it) && !Script.LATIN.owns(it) }
        if (left > letters * 0.25f) return true
        if (Script.LATIN != from.script && ko.count(Script.LATIN::owns) > letters * 0.6f) return true
        val size = if (from.spaced) src else src * 3
        if (letters > 24 && letters > size * 2.5f) return true
        return Regex("(.{1,6}?)\\1{7,}").containsMatchIn(ko.filter { it.isLetter() }) && !Regex("(.{1,6}?)\\1{4,}").containsMatchIn(source.filter { it.isLetter() })
    }

    fun clean(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
