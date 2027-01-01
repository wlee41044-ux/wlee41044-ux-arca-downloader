package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Source

/**
 * 말투 지시를 못 받는 번역기(Azure·폰 안 번역)는 「나는 당신을 기다렸습니다」처럼 딱딱하게 옮김 → 원문이 공손하지 않으면 말끝·호칭을 반말로, 공손하면 반말로 나온 말끝을 존댓말로.
 * 말끝은 활용 규칙대로 바꿈(듣습니다 → 들어, 부릅니다 → 불러). 모르는 꼴은 손대지 않음 (틀리게 바꾸느니 그대로).
 */
object Tone {
    fun polite(source: String, from: Source) = from.polite?.containsMatchIn(source) == true
    fun apply(source: String, ko: String, from: Source) = if (polite(source, from)) courteous(ko) else casual(ko)

    // ---- 글자 쪼개기 ----

    private fun ok(c: Char) = c in '가'..'힣'
    private fun tail(c: Char) = if (ok(c)) (c - '가') % 28 else 0
    private fun vowel(c: Char) = if (ok(c)) (c - '가') / 28 % 21 else -1
    private fun lead(c: Char) = (c - '가') / 588
    private fun make(l: Int, v: Int, t: Int = 0) = '가' + (l * 588 + v * 28 + t)
    private fun String.shape(v: Int? = null, t: Int? = null): String = dropLast(1) + make(lead(last()), v ?: vowel(last()), t ?: tail(last()))
    private fun words(s: String) = s.split(' ').toSet()
    private fun String.endsIn(set: Set<String>) = set.any { endsWith(it) }

    private const val L = 8; private const val B = 17; private const val SS = 20

    /** ㅂ·ㄷ·ㅅ 이 안 바뀌는 말과 바뀌는 말 (적은 쪽만 적음) */
    private val KEEP_B = words("잡 입 씹 뽑 집 접 좁 업 꼽 수줍 붙잡 사로잡 뒤집 꼬집 헤집 비집 굽히")
    private val SOFT_D = words("듣 걷 묻 깨닫 싣 긷 엿듣")
    private val SOFT_S = words("짓 낫 잇 붓 긋 젓 퍼붓")
    private val REO = words("푸르 이르 누르")
    private val PLAIN_REU = words("따르 치르 들르 다다르 잠그 담그")

    private val LIKE_SO = words("그러 이러 저러 어쩌")
    /** 「-시-」 가 높임이 아니라 원래 말인 것 */
    private val OWN_SI = words("마시 눈부시 모시 쑤시 적시")

    /** 어간 + 아/어 (듣 → 들어, 부르 → 불러, 그렇 → 그래) */
    fun fuse(stem: String): String {
        val c = stem.lastOrNull()?.takeIf(::ok) ?: return stem + "어"
        val prev = stem.getOrNull(stem.length - 2)?.takeIf(::ok)
        val v = vowel(c)
        val t = tail(c)
        val bright = v == 0 || v == 2 || v == 8
        if (t == 0) return when {
            c == '하' -> stem.dropLast(1) + "해"
            stem.endsIn(LIKE_SO) -> stem.shape(v = 1)
            stem.endsWith("도우") -> stem.dropLast(1) + "와"
            c == '르' && !stem.endsIn(PLAIN_REU) && prev != null ->
                if (stem in REO && stem != "누르") stem + "러"
                else if (tail(prev) != 0) stem.shape(v = 4)
                else stem.dropLast(1).shape(t = L) + if (vowel(prev) == 0 || vowel(prev) == 8) "라" else "러"
            v == 18 -> stem.shape(v = if (prev != null && (vowel(prev) == 0 || vowel(prev) == 8)) 0 else 4)
            v == 8 -> stem.shape(v = 9)
            v == 13 -> stem.shape(v = 14)
            v == 20 -> stem.shape(v = 6)
            v == 11 -> stem.shape(v = 10)
            v == 16 || v == 19 -> stem + "어"
            else -> stem // 가·서·보내·세·펴
        }
        return when {
            t == SS -> stem + "어"
            c == '놓' -> stem.dropLast(1) + "놔"
            t == B && !stem.endsIn(KEEP_B) -> stem.shape(t = 0) + if (stem == "돕" || stem == "곱") "와" else "워"
            t == 7 && stem.endsIn(SOFT_D) -> stem.shape(t = L) + if (bright) "아" else "어"
            t == 19 && (stem in SOFT_S || stem.endsWith("퍼붓")) -> stem.shape(t = 0) + if (bright) "아" else "어"
            t == 27 && c !in "좋놓넣낳쌓닿찧" -> if (c == '얗') stem.shape(v = 3, t = 0) else stem.shape(v = 1, t = 0)
            else -> stem + if (bright) "아" else "어"
        }
    }

    /** 어간 + 았/었 (하 → 했, 먹 → 먹었) */
    private fun past(stem: String) = fuse(stem).shape(t = SS)

    /** 이름말 + 이야/야 */
    private fun being(noun: String) = when {
        noun.isEmpty() -> "이야"
        noun.endsWith("것") -> noun.dropLast(1) + "거야"
        noun.endsWith("저") && (noun == "저") -> "나야"
        !ok(noun.last()) -> noun + "야"
        else -> noun + if (tail(noun.last()) == 0) "야" else "이야"
    }

    /** 「-입니다」가 이름말이 아니라 움직임말인 것 (보입니다 → 보여) */
    private val I_VERBS = words("보이 움직이 죽이 먹이 높이 쌓이 속이 줄이 들이 붙이 기울이 반짝이 망설이 끄덕이 쓰이 모이 섞이 놓이 꺾이 덮이 녹이 숙이 벌이 끓이 조이 꼬이 헐떡이 중얼이 깜빡이 지껄이 트이 들썩이 절이 끊이 짜이 깎이 묶이 낚이 엮이")
    /** 「-ㅂ니다·-세요·-나요」 앞에서 ㄹ 이 빠진 말: 통째로 이 말일 때만 / 이 말로 끝나면 */
    private val LOST_L = mapOf("아" to "알", "우" to "울", "노" to "놀", "여" to "열", "사" to "살", "파" to "팔", "머" to "멀", "기" to "길", "떠" to "떨", "도" to "돌", "푸" to "풀", "무" to "물", "미" to "밀", "비" to "빌", "부" to "불", "트" to "틀", "느" to "늘", "다" to "달", "거" to "걸", "터" to "털", "머무" to "머물", "이끄" to "이끌", "저무" to "저물", "베푸" to "베풀", "시드" to "시들", "거치" to "거칠", "둥그" to "둥글", "버" to "벌")
    private fun whole(stem: String) = LOST_L[stem] ?: if (stem.endsWith("드")) stem.dropLast(1) + "들" else if (stem.endsWith("잡아다")) stem.dropLast(1) + "달" else stem

    /** 「가세요·앉으세요」에서 「세요」를 뗀 것 → 반말 */
    private fun please(x: String): String = when {
        x.isEmpty() -> "해"
        x.endsWith("안녕하") -> x.dropLast(1)
        x == "누구" || x == "어디" || x == "뭐" -> x + "야"
        x == "드" || x == "잡수" -> "먹어"
        x == "계" -> "있어"
        x == "마" || x == "말으" -> "마"
        x.endsWith("주무") -> x.dropLast(2) + "자"
        x == "모으" -> "모아"
        x == "사" -> "사"
        // 짓·붓·잇 처럼 ㅅ 이 빠진 것 (지으세요 → 지어)
        x in setOf("지으", "부으", "이으", "그으", "저으") -> x.dropLast(1) + "어"
        x == "나으" -> "나아"
        x.endsWith("으") && x.length > 1 -> fuse(x.dropLast(1))
        x.endsWith("이") && !x.endsIn(I_VERBS) && x.length > 1 -> being(x.dropLast(1))
        else -> fuse(whole(x))
    }

    private val FIXED = mapOf(
        "감사합니다" to "고마워", "감사해요" to "고마워", "감사드립니다" to "고마워", "죄송합니다" to "미안해", "죄송해요" to "미안해", "안녕하세요" to "안녕", "안녕하십니까" to "안녕", "실례합니다" to "실례할게",
        "아니요" to "아니", "아뇨" to "아니", "저요" to "나", "뭡니까" to "뭐야", "누굽니까" to "누구야", "어딥니까" to "어디야", "접니다" to "나야", "겁니까" to "거야", "겁니다" to "거야", "하겠습니다" to "할게", "가겠습니다" to "갈게", "주시겠습니까" to "줄래", "주시겠어요" to "줄래", "하시겠습니까" to "할래", "하시겠어요" to "할래", "계십니까" to "있어", "계십니다" to "있어",
    )
    /** 「-요」로 끝나지만 말끝이 아닌 것 */
    private val NOUN_YO = words("필요 중요 주요 동요 민요 소요 수요 강요 월요 화요 목요 금요 토요 일요 고요 요요")
    /** 「-나요」가 물음이 아니라 「나다」 꼴인 것 */
    private val NA = words("일어나 만나 끝나 화나 떠나 생각나 빛나 신나 혼나 지나 나타나 태어나 벗어나 깨어나 늘어나 달아나 겁나 소문나 물러나 드러나 어긋나 티나 불나 고장나 난리나 뛰어나 쫓겨나 엄청나")

    /** 말끝 하나를 반말로 (문장부호 앞) */
    private fun down(w: String): String {
        FIXED[w]?.let { return it }
        for (k in listOf("하겠습니다", "주시겠습니까", "주시겠어요", "하시겠습니까", "하시겠어요", "감사합니다", "죄송합니다", "겁니다", "겁니까", "뭡니까")) if (w.endsWith(k)) return w.dropLast(k.length) + FIXED.getValue(k)
        for (q in listOf("니다만", "니다", "니까")) if (w.endsWith(q) && w.length > q.length && tail(w[w.length - q.length - 1]) == B) {
            val body = w.dropLast(q.length)
            val but = q == "니다만"
            if (body.endsWith("습")) {
                val stem = body.dropLast(1)
                if (stem.isEmpty()) return w
                return if (but) honor(stem) + "지만" else if (stem.last() == '셨') honor(stem) + "어" else fuse(stem)
            }
            val stem = body.shape(t = 0)
            if (but) return if (stem.endsWith("이") && !stem.endsIn(I_VERBS)) stem + "지만" else whole(stem) + "지만"
            return when {
                stem.endsWith("아니") -> stem + "야"
                stem.endsWith("시") && stem.length > 1 && !stem.endsIn(OWN_SI) -> please(stem.dropLast(1))
                // 좋아한답니다 → 좋아한대, 학생이랍니다 → 학생이래
                stem.endsWith("다") && stem.length > 2 && tail(stem[stem.length - 2]) in listOf(4, SS) -> stem.dropLast(1) + "대"
                stem.endsWith("라") && stem.length > 1 && stem[stem.length - 2] in "이아" -> stem.dropLast(1) + "래"
                stem.endsWith("이") && !stem.endsIn(I_VERBS) -> being(stem.dropLast(1))
                stem.endsIn(words("나이")) -> w
                else -> fuse(whole(stem))
            }
        }
        for (q in listOf("십시오", "십시요", "세요", "셔요")) if (w.endsWith(q) && w != q && !(q == "셔요" && (w.dropLast(2) + "시").endsIn(OWN_SI))) return please(w.dropLast(q.length))
        if (w.endsWith("읍시다")) return w.dropLast(3) + "자"
        if (w.endsWith("시다") && w.length > 2 && tail(w[w.length - 3]) == B) return w.dropLast(2).shape(t = 0) + "자"
        for (q in listOf("으시죠", "시죠", "으시지요", "시지요")) if (w.endsWith(q) && w.length > q.length && OWN_SI.none { w.endsWith(it + "죠") || w.endsWith(it + "지요") }) return w.dropLast(q.length) + "자"
        if (w.endsWith("이에요") || w.endsWith("이예요")) return being(w.dropLast(3))
        if (w.endsWith("아니에요") || w.endsWith("아니예요")) return w.dropLast(2) + "야"
        if (w.endsWith("예요") || w.endsWith("에요")) return being(w.dropLast(2))
        if (w.endsWith("죠")) return w.dropLast(1) + "지"
        if (w.endsWith("군요")) return w.dropLast(1)
        if (w.endsWith("나요") && w.length > 2) { val x = w.dropLast(2); return if ((x + "나").endsIn(NA)) x + "나" else fuse(honor(whole(x))) }
        if (w.endsWith("요") && w.length > 1 && !w.endsIn(NOUN_YO)) return honor(w.dropLast(1))
        return w
    }

    /** 높임 「-셨-」 을 뺌 (오셨 → 왔, 하셨어 → 했어) */
    private fun honor(w: String): String {
        val i = w.lastIndexOf('셨')
        if (i < 1 || w.length - i > 3 || (w.take(i) + "시").endsIn(OWN_SI)) return w
        val x = w.take(i)
        val stem = when { x == "계" -> "있"; x == "드" -> "먹"; x.endsWith("돌아가") && x.length == 3 -> return w; x == "모으" -> x
            x in setOf("지으", "부으", "이으", "나으") -> return x.dropLast(1) + (if (x == "나으") "았" else "었") + w.drop(i + 1)
            x.endsWith("으") -> x.dropLast(1); x == "사" -> x; else -> x }
        return (if (x.endsWith("이") && !x.endsIn(I_VERBS)) x.dropLast(1) + "이었" else past(if (x == "사") x else whole(stem))) + w.drop(i + 1)
    }

    private fun word(from: String, to: String) = Regex("(?<![가-힣])$from(?![가-힣])") to to
    /** 말투와 상관없이 글말 → 입말 */
    private val SPOKEN = listOf(
        word("그것은", "그건"), word("그것이", "그게"), word("그것을", "그걸"), word("이것은", "이건"), word("이것이", "이게"), word("이것을", "이걸"), word("저것은", "저건"), word("저것이", "저게"), word("저것을", "저걸"),
        word("무엇을", "뭘"), word("무엇이", "뭐가"), word("무엇", "뭐"), word("무엇인가", "뭔가"), word("것은", "건"), word("것이(?! 아니)", "게"), word("것을", "걸"), word("정말로", "정말"),
        Regex("([가-힣]+)지 않으면 안 (?=돼|되|됩)") to "",
        Regex("([가-힣]*해)서는 안 (?=돼|되|됩)") to "",
    )
    private val CASUAL = listOf(
        word("당신은", "넌"), word("당신이", "네가"), word("당신을", "널"), word("당신의", "네"), word("당신에게", "너한테"), word("당신과", "너랑"), word("당신도", "너도"), word("당신", "너"), word("당신들은?", "너희"), word("당신에 대해", "너에 대해"), word("여러분", "너희"),
        word("저는", "난"), word("나는", "난"), word("너는", "넌"), word("제가", "내가"), word("저를", "날"), word("나를", "날"), word("너를", "널"), word("저의", "내"), word("나의", "내"), word("너의", "네"), word("제(?= [가-힣])", "내"), word("저도", "나도"), word("저만", "나만"),
        word("저에게", "나한테"), word("저한테", "나한테"), word("나에게", "나한테"), word("너에게", "너한테"), word("저와", "나랑"), word("나와 함께", "나랑 같이"), word("저희가", "우리가"), word("저희는", "우린"), word("저희", "우리"), word("매우", "엄청"),
    )
    private val SHE = listOf(word("그녀는", "걘"), word("그녀가", "걔가"), word("그녀를", "걔를"), word("그녀의", "걔"), word("그녀에게", "걔한테"), word("그녀", "걔"))

    private fun spoken(ko: String): String {
        var s = ko
        for ((i, p) in SPOKEN.withIndex()) s = when (i) {
            SPOKEN.size - 2 -> p.first.replace(s) { fuse(it.groupValues[1]) + "야 " }
            SPOKEN.size - 1 -> p.first.replace(s) { it.groupValues[1].dropLast(1) + "하면 안 " }
            else -> p.first.replace(s, p.second)
        }
        // 「할거야」 → 「할 거야」
        return Regex("([가-힣])(거(?:야|예요|에요|지|다|라고|니까|잖아))(?![가-힣])").replace(s) { m -> if (tail(m.groupValues[1][0]) == L) m.groupValues[1] + " " + m.groupValues[2] else m.value }
    }

    /** 문장부호 앞(또는 맨 끝)의 말 */
    private val CLAUSE = Regex("[가-힣]+(?=\\s*([.!?…~,\"'”’」』)♡♥♪☆]|$))")
    /** 만화 대사는 문장 끝 마침표를 안 찍음 */
    private fun dotless(s: String) = s.replace(Regex("(?<![.…])\\.(?=$)"), "")

    fun casual(ko: String): String {
        if (Regex("잘 먹(겠|었)습니다").containsMatchIn(ko)) return dotless(ko)
        var s = CLAUSE.replace(spoken(ko)) { down(it.value) }
        for ((r, to) in CASUAL) s = r.replace(s, to)
        // 「-다」로 끝나는 글(나레이션)은 그대로
        if (!Regex("다[.!…]*$").containsMatchIn(s)) for ((r, to) in SHE) s = r.replace(s, to)
        s = s.replace(Regex("^(네|예)(?=[,.!?…~]|$)"), "응")
        return dotless(s)
    }

    /** 반말로 나온 말끝을 존댓말로 (뚜렷한 꼴만) */
    private fun up(w: String): String {
        if (w.length < 2) return if (w == "응") "네" else if (w in setOf("왜", "뭐")) w + "요" else w
        val a = w[w.length - 2]
        return when {
            w.endsWith("거야") -> w.dropLast(1) + "예요"
            w.endsWith("아니야") -> w.dropLast(1) + "에요"
            w.endsWith("이야") && w.length > 2 -> w.dropLast(1) + "에요"
            w.last() == '어' && (tail(a) == SS || a == '없' || a == '싶') -> w + "요"
            w in setOf("해", "돼", "가", "와", "봐", "줘", "알아", "몰라", "좋아", "싫어", "그래", "안돼", "괜찮아", "많아", "고마워", "미안해", "부탁해", "필요해") -> w + "요"
            w.endsWith("해") && w.length > 2 -> w + "요"
            w.endsWith("잖아") || w.endsWith("거든") || w.endsWith("는데") || w.endsWith("을게") || w.endsWith("을까") || w.endsWith("니까") && tail(a) != B && !w.endsWith("습니까") && !w.endsWith("ㅂ니까") && a == '니' && tail(w.getOrElse(w.length - 3) { '가' }) != B -> w + "요"
            (w.endsWith("게") || w.endsWith("까") || w.endsWith("래")) && tail(a) == L -> w + "요"
            w.endsWith("있지") || w.endsWith("없지") || w.endsWith("겠지") || w.endsWith("했지") || w.endsWith("하지") -> w.dropLast(1) + "죠"
            else -> w
        }
    }

    /** 공손한 원문: 딱딱한 「당신은」으로 시작하면 빼고, 반말로 나온 마지막 말끝만 높임 */
    fun courteous(ko: String): String {
        var s = spoken(ko).replace(Regex("^당신[은이] (?=\\S+ \\S)"), "")
        s = Regex("[가-힣]+(?=\\s*[.!?…~♡♥♪☆]*$)").replace(s) { up(it.value) }
        return dotless(s)
    }
}
