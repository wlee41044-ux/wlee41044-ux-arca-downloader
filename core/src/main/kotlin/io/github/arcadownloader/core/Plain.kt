package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Source
import io.github.arcadownloader.core.TranslateFlow.Line

/**
 * 문맥도 말투도 못 받는 번역기(Azure·폰 안 번역)의 앞뒤를 챙김:
 * 흔한 한마디는 [Phrasebook] 으로, 말풍선에 걸쳐 나뉜 문장은 이어서 묻고 도로 나누고, 더듬는 말·꾸밈 부호·거친 말투는 떼거나 고쳐 묻고, 이름은 메모대로, 말끝은 [Tone] 으로.
 */
class Plain(memo: String = "", /** 번역하지 않을 말을 표시할 수 있는 번역기인지 (Azure: HTML notranslate) */ private val markup: Boolean = false) {
    private val names: List<Pair<String, String>> = if (markup) names(memo) else emptyList()

    /** [ask] = 글들을 번역기에 묻기. (글, 언어, HTML 인지) → 같은 수의 번역 */
    suspend fun translate(lines: List<Line>, /** 대사마다 따로 */ alone: Boolean, ask: suspend (List<String>, Source, Boolean) -> List<String>): List<String> {
        val parts = lines.map { cut(it.text, it.from) }
        val out = arrayOfNulls<String>(lines.size)
        for (i in lines.indices) Phrasebook.find(parts[i].body, lines[i].from)?.let { out[i] = finish(it, parts[i], lines[i].from) }
        // 남은 것을 문장으로 묶음
        val units = mutableListOf<MutableList<Int>>()
        for (i in lines.indices) {
            if (out[i] != null) continue
            val last = units.lastOrNull()
            if (!alone && last != null && last.last() == i - 1 && last.size < 3 && last.sumOf { parts[it].body.length } < 90 && goesOn(lines[i - 1], parts[i - 1], lines[i], parts[i])) last += i else units += mutableListOf(i)
        }
        val broken = mutableListOf<Int>()
        run(units, lines, parts, ask) { unit, ko ->
            val split = if (unit.size == 1) listOf(ko) else split(ko, unit.map { parts[it].body.length })
            if (split == null) broken += unit else unit.forEachIndexed { k, i -> out[i] = finish(split[k], parts[i], lines[i].from) }
        }
        // 나눌 수 없게 짧게 온 것은 말풍선 하나씩 다시
        run(broken.map { listOf(it) }, lines, parts, ask) { unit, ko -> out[unit[0]] = finish(ko, parts[unit[0]], lines[unit[0]].from) }
        return out.map { it.orEmpty() }
    }

    private suspend fun run(units: List<List<Int>>, lines: List<Line>, parts: List<Cut>, ask: suspend (List<String>, Source, Boolean) -> List<String>, got: (List<Int>, String) -> Unit) {
        for ((from, same) in units.groupBy { lines[it[0]].from }) {
            val texts = same.map { u -> u.joinToString(if (from.spaced && from != Source.TH) " " else "") { parts[it].body } + parts[u.last()].ask }
            val html = names.any { (n, _) -> texts.any { n in it } }
            val answers = ask(if (html) texts.map(::mark) else texts, from, html)
            if (answers.size != texts.size) throw TranslateFlow.Failed(MachineTranslate.Problem.OTHER, "개수가 안 맞음")
            for ((u, a) in same.zip(answers)) {
                val ko = (if (html) unmark(a) else a).trim()
                got(u, if (ko.isEmpty()) "" else Tone.apply(u.joinToString(" ") { lines[it].text }, ko, from))
            }
        }
    }

    // ---- 이름 ----

    private fun mark(s: String): String {
        var t = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        for ((i, n) in names.withIndex()) t = t.replace(n.first, "\u0001$i\u0002")
        return Regex("\u0001(\\d+)\u0002").replace(t) { "<span class=\"notranslate\">${names[it.groupValues[1].toInt()].second}</span>" }
    }

    private fun unmark(s: String): String {
        var t = s.replace(Regex("<span[^>]*>\\s*"), "").replace(Regex("\\s*</span>"), "").replace(Regex("<[^>]+>"), "")
        for ((a, b) in listOf("&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&amp;" to "&")) t = t.replace(a, b)
        for (n in names.map { it.second }.distinct()) t = josa(t, n)
        return t
    }

    companion object {
        /** 메모의 「悠真 = 유마」 줄들 (긴 이름 먼저) */
        fun names(memo: String): List<Pair<String, String>> = memo.lines().mapNotNull { l ->
            Regex("^\\s*([^=→:]{1,20}?)\\s*(?:=|→|->|:)\\s*([가-힣][가-힣 ]{0,11}?)\\s*$").find(l)?.let { it.groupValues[1] to it.groupValues[2] }
        }.filter { (a, _) -> a.any(Char::isLetter) && a.none { it in '가'..'힣' } }.sortedByDescending { it.first.length }

        private val JOSA = listOf("은" to "는", "이" to "가", "을" to "를", "과" to "와", "아" to "야", "이랑" to "랑", "이라고" to "라고", "이라는" to "라는", "이에요" to "예요", "이야" to "야", "이었어" to "였어")

        /** 바꿔 넣은 이름 뒤 조사를 받침에 맞춤 (유마은 → 유마는). 이름과 조사가 떨어져 있으면 붙임 */
        fun josa(text: String, name: String): String {
            val t = (name.last() - '가') % 28
            val all = (JOSA.flatMap { listOf(it.first, it.second) } + listOf("으로", "로", "의", "도", "만", "에게", "한테")).sortedByDescending { it.length }
            return Regex(Regex.escape(name) + "\\s?(" + all.joinToString("|") + ")(?![가-힣])").replace(text) { m ->
                val j = m.groupValues[1]
                name + if (j == "으로" || j == "로") (if (t == 0 || t == 8) "로" else "으로")
                else JOSA.firstOrNull { it.first == j || it.second == j }?.let { if (j == "이야" || j == "야") (if (t == 0) "야" else if (j == "야") "아" else j) else if (t == 0) it.second else it.first } ?: j
            }
        }

        // ---- 묻기 전에 ----

        /** 대사를 나눈 것: 앞 부호 + 더듬기 + 몸통 + 뒤 부호. [ask] = 번역기에 몸통 뒤에 붙여 보낼 부호 */
        data class Cut(val head: String, val stutter: Boolean, val body: String, val tail: String, val ask: String)

        private const val MARKS = "!?！？‼⁇⁈⁉。.．…‥・･·、,，~〜～ー―—–\\-♡♥❤♪♫♬☆★※❗❓｡､"
        private val HEAD = Regex("^[っッ]?[\\s.…・·‥、，,ー―—–\\-♪♫☆★!?！？]+")
        private val TAIL = Regex("[\\s$MARKS]+$")

        fun cut(text: String, from: Source): Cut {
            var s = MachineTranslate.clean(text)
            val quote = s.firstOrNull()?.takeIf { it in "「『“\"" } != null && s.lastOrNull()?.let { it in "」』”\"" } == true
            if (quote) s = s.drop(1).dropLast(1)
            val head = HEAD.find(s)?.value.orEmpty()
            s = s.drop(head.length)
            val tail = TAIL.find(s)?.value.orEmpty()
            s = s.dropLast(tail.length).trim()
            val (stutter, body) = stutter(s, from)
            val b = if (from == Source.JA) japanese(body) else body
            val cjk = !from.spaced
            val q = tail.any { it in "?？⁇⁈⁉❓" }
            val x = tail.any { it in "!！‼⁈⁉❗" }
            val dots = tail.contains("…") || Regex("[.．・·‥]{2,}").containsMatchIn(tail) || tail.trim().let { it.length > 1 && it.all { c -> c in "ー―—–-" } }
            val ask = when { q -> if (cjk) "？" else "?"; x -> if (cjk) "！" else "!"; dots -> "…"; tail.any { it in "。.．" } -> if (cjk) "。" else "."; tail.any { it in "、,，" } -> ","; else -> "" }
            return Cut((if (quote) "「" else "") + (if (head.any { it in "…‥" } || Regex("[.・·]{2,}").containsMatchIn(head)) "…" else ""), stutter, b, (marks(tail, q, x, dots)) + if (quote) "」" else "", ask)
        }

        /** 뒤 부호를 한국 만화식으로: 「ーー!?」 → 「…?!」, 하트·음표는 그대로 */
        private fun marks(tail: String, q: Boolean, x: Boolean, dots: Boolean): String {
            val n = tail.sumOf { c -> (if (c in "!！❗") 1 else if (c in "‼") 2 else 0).toInt() }.coerceAtMost(3)
            val m = tail.count { it in "?？❓" }.coerceAtMost(3)
            val wave = tail.any { it in "~〜～" }
            return (if (dots) "…" else "") + (if (wave) "~" else "") + (if (q && x) "?!" else if (q) "?".repeat(m.coerceAtLeast(1)) else if (x) "!".repeat(n.coerceAtLeast(1)) else "") +
                tail.filter { it in "♡♥❤♪♫♬☆★" }.take(3) + if (tail.trim().let { it == "、" || it == "," || it == "，" }) "," else ""
        }

        /** 「お、お前」「ひっひどい」「w-what」 처럼 첫소리를 더듬는 것을 뗌 (번역 뒤 한국어로 다시 더듬게) */
        private fun stutter(s: String, from: Source): Pair<Boolean, String> {
            if (from == Source.TH) return false to s
            val p = if (from.spaced) Regex("^(\\p{L}{1,2})(?:\\s?[-–,.…]+\\s?\\1)*\\s?[-–,.…]+\\s?(?=\\1)", RegexOption.IGNORE_CASE) else Regex("^(?!たった|さっさ|とっと|かっか|はっは|ほっほ|くっく|ちっち|つっつ|ぽっぽ)(\\p{L})[っッ、，,.…ー]+(?=\\1)")
            p.find(s)?.let { return true to s.drop(it.value.length) }
            // 「す、好き」: 한자 앞에서 첫소리만
            if (from == Source.JA) Regex("^[かきくけこさしすせそたちつてとはひふへほまみむめもやゆよらりるれわがぎぐげござじずぜぞだでどばびぶべぼ]、(?=[一-龯])").find(s)?.let { return true to s.drop(it.value.length) }
            return false to s
        }

        private val ROUGH = listOf(
            "すげ[ぇえー]+" to "すごい", "うるせ[ぇえー]+" to "うるさい", "やべ[ぇえー]+" to "やばい", "ひで[ぇえー]+" to "ひどい", "でけ[ぇえー]+" to "でかい", "(?:こえ|怖)[ぇえー]+(?![らり])" to "怖い", "(?:つえ|強)[ぇえ]+" to "強い", "(?:はえ|早)[ぇえ]+" to "早い", "(?:痛|い)て[ぇえー]+" to "痛い", "あぶね[ぇえー]+|危ね[ぇえー]+" to "危ない", "ちげ[ぇえー]+" to "違う", "(?:わり|悪)[ぃいー]+(?=[なけが]|$)" to "悪い",
            "て[めメ][ぇえー]+" to "お前", "お[めメ][ぇえー]+" to "お前", "みて[ぇえー]+(?=[なに])" to "みたい", "(?<=[いきぎしちにびみりえけげせてねべめれ])て[ぇえー]+(?=[なのよかんぞ]|$)" to "たい",
            // 「死ねぇ」(죽어)·「ですかねぇ」「とはねぇ」(말끝의 ね) 는 아님
            "(?<=じゃ|[一-龯][かわ]|いか|わから|分から|[^か]ら|[^と]は|[がさばましちきびみりえけげせてべめれも]|し[かい])(?<!なんて|だって|かし)ね[ぇえー]+(?=[よなかんだぞわのしけっ]|$)" to "ない",
            "ー{2,}" to "ー", "(?<=[ぁ-ん])ー+(?=[ぁ-んァ-ン一-龯])" to "",
            "てんの(?=$|か|よ)" to "てるの", "てんだ" to "てるんだ", "てんじゃ" to "てるんじゃ", "ちまう" to "てしまう", "ちまった" to "てしまった", "っす(?=$|か|よ|ね)" to "です", "^んな(?=わけ|こと|もの|の)" to "そんな", "なんも" to "何も", "っつってんだろ" to "って言ってるだろ", "って言ってんだろ" to "って言ってるだろ", "っつ[ーう]?か" to "というか", "とく(?=よ|ぞ|ね|わ|$)" to "ておく",
            "[っッ]+$" to "", "(?<=[ぁ-ん])[ー〜]+$" to "", "(?<=[あかさたなはまやらわがざだばぱゃ])ぁ+$|(?<=[いきしちにひみりぎじびぴ])ぃ+$|(?<=[うくすつぬふむゆるぐずぶぷゅ])ぅ+$|(?<=[えけせてねへめれげぜでべぺ])ぇ+$|(?<=[おこそとのほもよろをごぞどぼぽょ])ぉ+$" to "", "(?<=[ぁ-ん])[っッ](?=[、…\\s])" to "",
        ).map { (a, b) -> Regex(a) to b }

        /** 거친 입말·늘여 쓴 말을 번역기가 아는 꼴로 (知らねぇっ → 知らない) */
        fun japanese(s: String): String {
            var t = s.replace("?", "？").replace("!", "！")
            for ((r, to) in ROUGH) t = r.replace(t, to)
            return t.ifEmpty { s }
        }

        private val EN_OPEN = "the a an of to and in on for with that is are was were am my your his her our their its but or if because when while so than as at by from into who which this these those be been being will would can could should must not no very i you he she we they it's i'm".split(' ').toSet()
        private val RU_OPEN = "и а но в во на с со что чтобы не ни к ко по за для от до из у о об как если когда потому или же бы мой моя твой твоя его её их это этот эта я ты мы вы он она они".split(' ').toSet()

        /** 이 말풍선의 문장이 다음 말풍선으로 이어지는지. 확실한 것만 (다른 사람 말을 붙이면 둘 다 망가짐) */
        private fun goesOn(a: Line, pa: Cut, b: Line, pb: Cut): Boolean {
            if (a.from != b.from || a.page != b.page || pa.body.isEmpty() || pb.body.isEmpty() || pb.head.isNotEmpty() || pa.tail.trimEnd(',').isNotEmpty() || pa.ask in listOf(".", "。")) return false
            // 「よくも / よくも…」처럼 되풀이하는 말
            if (pb.body.startsWith(pa.body)) return false
            val s = pa.body
            val comma = pa.ask == ","
            return when (a.from) {
                Source.JA -> (comma && s.length >= 3) || Regex("(?:[はをがにへも]|[一-龯ァ-ヶ][のとでや]|という|ような|みたいな|ために|ように|[一-龯]な|によって|として|について|において)$").containsMatchIn(s) && s.length >= 2 && !Regex("(?:かも|でも|ども|のに|[るただいす]が|なに|お前では)$").containsMatchIn(s)
                Source.ZH -> comma || Regex("(?:把|被|和|跟|在|对|對|是|因为|因為|如果|虽然|雖然|所以|为了|為了|就像|让|讓|比)$").containsMatchIn(s)
                Source.TH -> Regex("(?:ที่|และ|ของ|ว่า|แต่|กับ|เพราะ|ถ้า|เพื่อ)$").containsMatchIn(s)
                else -> {
                    val last = s.substringAfterLast(' ').lowercase().trim('\'', '"')
                    val open = when (a.from) { Source.EN -> last in EN_OPEN; Source.RU, Source.UK -> last in RU_OPEN; else -> false }
                    // 통째로 대문자였던 글은 문장처럼 고친 것이라 첫 글자가 늘 대문자 → 쉼표나 이어지는 낱말로만 앎
                    s.contains(' ') && (comma || open || (pa.body.first().isUpperCase() && pb.body.first().isLowerCase() && Phrasebook.find(pb.body.substringBefore(' ').trimEnd(',', '.', '!', '?'), b.from) == null))
                }
            }
        }

        // ---- 번역한 뒤 ----

        private val PAUSE = Regex("(?:[,…]|는데|지만|니까|면서|고|서|며|면|은|는|이|가|을|를|에|에서|에게|한테|의|로|처럼|위해|때|도)$")

        /** 이어서 번역한 문장을 말풍선 길이([sizes])에 맞춰 띄어쓰기에서 나눔. 조각이 모자라면 null */
        fun split(ko: String, sizes: List<Int>): List<String>? {
            val w = ko.split(' ').filter { it.isNotEmpty() }
            if (w.size < sizes.size) return null
            val all = w.sumOf { it.length }.toFloat()
            val sum = sizes.sum().toFloat()
            val out = mutableListOf<String>()
            var at = 0
            var want = 0f
            for (k in 0 until sizes.size - 1) {
                want += sizes[k] / sum * all
                val best = (at + 1..w.size - (sizes.size - 1 - k)).minByOrNull { e ->
                    val len = w.take(e).sumOf { it.length }
                    kotlin.math.abs(len - want) - (if (PAUSE.containsMatchIn(w[e - 1])) all * 0.12f else 0f) + (if (w[e - 1].length == 1) 1.5f else 0f)
                }!!
                out += w.subList(at, best).joinToString(" ")
                at = best
            }
            return out + w.drop(at).joinToString(" ")
        }

        /** 원문의 부호·더듬기를 되살림 */
        fun finish(ko: String, c: Cut, from: Source): String {
            if (ko.isBlank()) return ""
            var s = ko.trim()
            // 원문에 물음표가 없어도 묻는 말이면 번역기가 붙인 물음표는 둠
            val asks = s.endsWith("?") && (from != Source.JA || Regex("(?:か|の|かな|かい|だい|だろう|でしょう)$").containsMatchIn(c.body)) && c.tail.none { it in "?!" }
            s = s.replace(Regex("^[…. ]+"), "").replace(Regex("[\\s.…!?~,♡♥♪]+$"), "").let { if (c.tail.endsWith("」")) it.trim('"', '“', '”', '「', '」', '\'') else it }
            if (s.isEmpty()) return ""
            if (c.stutter && s[0] in '가'..'힣' && !(s.length > 2 && s[1] == ',')) s = "${s[0]}, $s"
            return c.head + s + if (asks) (if (c.tail.startsWith("…")) "…?" + c.tail.drop(1) else "?" + c.tail) else c.tail
        }
    }
}
