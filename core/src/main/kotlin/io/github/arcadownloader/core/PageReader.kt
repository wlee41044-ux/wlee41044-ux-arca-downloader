package io.github.arcadownloader.core

import io.github.arcadownloader.core.AutoTypeset.Box
import io.github.arcadownloader.core.AutoTypeset.Item
import io.github.arcadownloader.core.MachineTranslate.Source
import io.github.arcadownloader.core.PageText.Area
import io.github.arcadownloader.core.PageText.Read

/**
 * 책 한 권의 글자 읽기: 쪽마다 말풍선·글자 줄 찾기 → 언어 알아보기 → 줄마다 읽기 → 대사로 묶기.
 * 언어는 같은 줄을 문자별 모델로 읽어 **확신도**로 정함 (맞는 문자면 0.8~1.0, 아니면 0.3~0.6 으로 뚜렷이 갈림 — 실제 쪽 34장으로 확인).
 * [fixed] = 사용자가 고른 언어 (null = 쪽마다 알아봄)
 */
class PageReader(private val engine: Engine, private val fixed: Source?, private val check: () -> Unit = {}) {
    /** 모델 돌리기 (앱: 안드로이드, 시험: PC) */
    interface Engine {
        /** 말풍선 찾기: 말풍선과 글자로 보이는 자리 */
        fun boxes(p: Picture): List<Box>
        /** 글자 줄 찾기: 점마다 글자일 확률 */
        fun lines(x: PageText.Input): FloatArray
        /** 줄 읽기: 칸마다 글자별 확률 */
        fun read(script: Script, x: PageText.Input): FloatArray
    }

    /** 대사 하나. [text] 가 비면 자리는 찾았는데 못 읽은 것 */
    data class Speech(val item: Item, val text: String, val from: Source, val conf: Float)

    /** [korean] = 이미 한국어인 쪽, [source] = 이 쪽의 언어 (글자가 없어 모르면 null) */
    data class Page(val speeches: List<Speech>, val source: Source?, val korean: Boolean = false)

    /** 가장 최근에 알아본 언어 */
    var source: Source? = fixed
        private set
    /** 이 책에서 나온 문자들 (최근 것 먼저) */
    private val known = mutableListOf<Script>()
    /** 로마자 언어를 정할 때 쓰는, 지금까지 읽은 글 */
    private var latin = ""
    /** 어느 문자인지 끝내 몰랐던 쪽 수 (모델을 자꾸 더 받지 않게) */
    private var lost = 0

    private inner class Reads(val p: Picture) {
        private val done = HashMap<Pair<Box, Script>, Read>()
        fun of(b: Box, s: Script): Read = done.getOrPut(b to s) {
            check()
            fun go(turn: Boolean) = PageText.decode(engine.read(s, PageText.lineInput(p, b, turn, if (s == Script.CJK) 0 else 320)), s)
            when {
                s != Script.CJK -> if (b.h > b.w * 3f && b.tilt == null) Read("", 0f) else go(false)
                PageText.vertical(b) -> go(true)
                PageText.flat(b) -> go(false)
                // 한두 글자: 바로 놓고도 눕혀서도 읽어 더 확실한 쪽
                else -> listOf(go(false), go(true)).maxByOrNull { it.conf + (if (it.text.any(Char::isLetter)) 0.1f else 0f) }!!
            }
        }
        fun all(l: List<Box>, s: Script) = l.map { of(it, s) }
    }

    private fun lines(p: Picture, a: Area, long: Int): List<Box> {
        check()
        val x = PageText.linesInput(p, a, long)
        return PageText.lines(engine.lines(x), x.w, x.h, a, p.w, p.h)
    }

    /** 말풍선·대사 덩어리 찾기 */
    fun find(p: Picture): List<Item> {
        val boxes = engine.boxes(p)
        val areas = PageText.areas(p.w, p.h)
        // 겹치게 나눠 본 그림에서만 두 번 찾은 줄을 정리 (통째로 봤으면 상자가 겹쳐도 비스듬한 다른 줄)
        val found = areas.flatMap { lines(p, it, 1600) }.let { if (areas.size > 1) PageText.distinct(it) else it }.toMutableList()
        // 말풍선은 있는데 글자 줄이 없는 곳은 크게 확대해서 한 번 더
        for (b in boxes) if (b.cls == AutoTypeset.BUBBLE && b.score >= 0.5f && found.none { it.inter(b) > it.area * 0.5f }) {
            val x = b.l.toInt().coerceIn(0, p.w - 1)
            val y = b.t.toInt().coerceIn(0, p.h - 1)
            val a = Area(x, y, b.w.toInt().coerceIn(1, p.w - x), b.h.toInt().coerceIn(1, p.h - y))
            if (minOf(a.w, a.h) >= 16) found += lines(p, a, 640).filter { it.area < b.area * 0.8f }.map { it.copy(cut = false) }
        }
        return PageText.group(boxes, found)
    }

    fun read(p: Picture): Page {
        val items = find(p)
        if (items.isEmpty()) return Page(emptyList(), null)
        val reads = Reads(p)
        val script = fixed?.script ?: scriptOf(items, reads)
        if (script == Script.KOREAN) { remember(script); return Page(emptyList(), null, korean = true) }
        // 어느 문자인지 모르겠으면(글자가 거의 없거나 너무 꾸민 글자) 이 책에서 나온 문자로 읽어 보고, 확실한 것만 씀
        val main = script ?: known.firstOrNull { it != Script.KOREAN } ?: Script.CJK
        if (script != null) remember(script)
        val first = items.associateWith { item -> speech(item, main, reads) }
        val page = first.values.filter { it.second >= GOOD }.joinToString("\n") { it.first }
        val from = fixed ?: language(page, main)
        if (fixed == null && from != null && (script != null || page.count(main::owns) >= 8)) source = from
        val lang = from ?: source?.takeIf { it.script == main } ?: Source.entries.first { it.script == main }
        val read = lang.reader
        val sure = items.map { first.getValue(it) }.filter { it.first.count(Char::isLetter) >= 3 }.map { it.second }.sorted().let { if (it.isEmpty()) 0f else it[it.size / 2] }
        val out = items.mapNotNull { item ->
            val dialogue = item.bubble != null || item.text.cls == AutoTypeset.TEXT_IN_BUBBLE
            val (raw, conf) = first.getValue(item)
            var text = finish(item, read, lang, reads)
            var l = lang
            var c = conf
            val own = raw.count { main.owns(it) || Script.LATIN.owns(it) }
            val low = conf < (if (main == Script.CYRILLIC) 0.5f else 0.6f) || (own == 0 && raw.any(Char::isLetter))
            // 이 쪽 언어로는 안 읽히거나 이 쪽의 다른 대사보다 확신이 뚝 떨어짐 → 다른 언어가 섞였을 수 있음 (영어판에 남은 일본어 등)
            val other = if (!low && conf > sure - 0.08f) null else
                (listOf(Script.CJK, Script.LATIN) + known).distinct().filter { it != main && it != Script.KOREAN && !(main == Script.CJK && it == Script.LATIN) }
                    .map { s -> s to speech(item, s, reads) }.filter { (s, r) -> r.second >= 0.88f && r.first.count(s::owns) >= 2 && PageText.evidence(s, listOf(Read(r.first, r.second))).share > 0.7f }
                    .maxByOrNull { it.second.second }?.takeIf { low || it.second.second > conf + 0.1f }
            if (low && other == null) {
                // 대사면 자리만 남겨 사용자가 적을 수 있게, 그림 위 글자면 없던 것으로 (엉터리 대사를 만들지 않게)
                return@mapNotNull if (dialogue && PageText.wordy(raw, conf)) Speech(item, "", lang, conf) else null
            }
            if (other != null) {
                l = MachineTranslate.languageOf(other.second.first, other.first) ?: if (other.first == Script.CJK) Source.JA else Source.EN
                c = other.second.second
                text = finish(item, other.first, l, reads)
            } else if (main == Script.CJK && lang == Source.ZH && raw.count(Script::isKana) >= 2 && raw.count(Script::isKana) >= raw.count(main::owns) * 0.3f) {
                l = Source.JA // 중국어판에 남은 일본어 효과음
                text = finish(item, main, l, reads)
            } else if (main == Script.CJK && raw.count(Script.LATIN::owns) > raw.count(main::owns) * 2) {
                l = MachineTranslate.latinLanguage(text) ?: Source.EN
                text = finish(item, main, l, reads)
            }
            if (!PageText.worthTranslating(text)) return@mapNotNull null
            // 짧고 확신이 낮은 것은 그림을 글자로 잘못 본 것 (얼굴 위에 엉뚱한 글이 들어가지 않게)
            val n = text.count(Char::isLetter)
            if ((n <= 1 && item.bubble == null) || c < (if (dialogue) (if (n <= 1) 0.8f else 0f) else if (n <= 3) 0.9f else if (n <= 6) 0.75f else 0f)) null else Speech(item, text, l, c)
        }
        val order = order(p, out, lang)
        return Page(order, if (out.any { it.text.isNotEmpty() }) lang else null)
    }

    private fun order(p: Picture, l: List<Speech>, lang: Source): List<Speech> {
        // 일본 만화는 오른쪽부터. 중국어는 세로쓰기가 많으면 오른쪽부터, 가로면 왼쪽부터. 웹툰은 위에서 아래로
        val rtl = p.h < p.w * 3 && (lang.rtl || (lang == Source.ZH && l.count { PageText.upright(it.item.lines) } * 2 > l.size))
        val by = l.associateBy { it.item }
        return AutoTypeset.order(l.map { it.item }, rtl).map(by::getValue)
    }

    private fun remember(s: Script) { known.remove(s); known.add(0, s) }

    /** 한 덩어리를 [s] 모델로 읽은 글(줄마다 줄바꿈)과 평균 확신 */
    private fun speech(item: Item, s: Script, reads: Reads): Pair<String, Float> {
        val l = kept(item, s, reads)
        val n = l.sumOf { it.text.count(Char::isLetterOrDigit).coerceAtLeast(1) }
        return l.joinToString("\n") { it.text } to if (n == 0) 0f else l.sumOf { (it.conf * it.text.count(Char::isLetterOrDigit).coerceAtLeast(1)).toDouble() }.toFloat() / n
    }

    /** 읽는 차례의 줄들. 후리가나와, 글자가 아닌 것을 잘못 찾은 줄(확신이 아주 낮음)은 뺌 */
    private fun kept(item: Item, s: Script, reads: Reads): List<Read> {
        val lines = if (s == Script.ARABIC) PageText.sort(item.lines, rtl = true) else item.lines
        val ruby = if (s == Script.CJK) PageText.ruby(lines).keys.filter { b -> reads.of(b, s).text.let { t -> t.isEmpty() || t.count(Script::isKana) >= t.count(Char::isLetter) * 0.7f } }.toSet() else emptySet()
        val all = lines.filter { it !in ruby }.map { reads.of(it, s) }
        // 다른 줄들이 잘 읽힌 대사라면 짧은 줄(「На」)도 덜 까다롭게
        val good = all.count { it.conf >= 0.7f && it.text.count(Char::isLetter) >= 3 } >= 2
        return all.filter { r -> r.text.isNotBlank() && r.conf >= if (r.text.count(Char::isLetter) <= 2 && !good) 0.55f else 0.35f }
    }

    private fun finish(item: Item, s: Script, from: Source, reads: Reads) = PageText.join(kept(item, s, reads).map { it.text }, from)

    /** 이 쪽의 문자. 긴 줄 몇 개를 차례로 읽어 보고 확신 높은 문자로. 모르겠으면 null */
    private fun scriptOf(items: List<Item>, reads: Reads): Script? {
        fun length(b: Box) = maxOf(b.w, b.h) / minOf(b.w, b.h).coerceAtLeast(1f)
        // 말풍선 안 대사를 먼저 (태국어 쪽에 남은 일본어 효과음에 끌려가지 않게)
        val talk = items.filter { it.bubble != null }.flatMap { it.lines }
        val rest = items.filter { it.bubble == null }.flatMap { it.lines }
        val sample = (talk.sortedByDescending(::length).take(10) + rest.sortedByDescending(::length)).take(10)
        if (sample.isEmpty()) return null
        val seen = HashMap<Script, PageText.Evidence>()
        fun look(s: Script) = seen.getOrPut(s) { PageText.evidence(s, reads.all(sample, s)) }
        fun sure(s: Script, conf: Float = 0.8f) = look(s).sure(6, conf)
        // 앞 쪽들에서 나온 문자부터 (한글·로마자는 아래에서 다른 것과 견줌)
        known.firstOrNull { it != Script.LATIN && it != Script.CJK }?.let { if (sure(it, if (it == Script.CYRILLIC) 0.65f else 0.75f)) return it }
        if (sure(Script.CJK)) return Script.CJK
        val cjk = reads.all(sample, Script.CJK)
        val roman = PageText.evidence(Script.LATIN, cjk)
        if (roman.sure(6, 0.75f)) {
            // 일·중 모델은 로마자도 읽음. 아는 낱말이 보이면 로마자 언어, 아니면 모양이 닮은 키릴·그리스 문자인지 확인
            if (MachineTranslate.latinShare(cjk.joinToString("\n") { it.text }) >= 0.25f && Script.CYRILLIC !in known) return Script.LATIN
            if (sure(Script.CYRILLIC, 0.62f)) return Script.CYRILLIC
            if (look(Script.GREEK).let { it.sure(6, 0.8f) && it.score > roman.score * 0.9f }) return Script.GREEK
            return if (sure(Script.LATIN) || roman.conf >= 0.9f) Script.LATIN else null
        }
        // 일본어·중국어 책의 읽기 어려운 쪽(손글씨 등): 다른 언어 모델을 몽땅 받아 가며 찾지 않음
        if (Script.CJK in known && look(Script.CJK).sure(6, 0.65f)) return Script.CJK
        // 글자가 몇 개 없거나, 이 책에서 벌써 몇 번 헛걸음했으면 새 모델까지 받아 가며 찾지 않음
        val few = sample.count { length(it) >= 2.2f } < 3 || cjk.sumOf { it.text.length } < 8 || lost >= 3
        for (s in listOf(Script.LATIN, Script.CYRILLIC, Script.THAI, Script.KOREAN, Script.ARABIC, Script.DEVANAGARI, Script.GREEK, Script.TAMIL, Script.TELUGU)) {
            if (few && s !in known) continue
            if (sure(s)) return s
        }
        if (!few) lost++
        return seen.entries.filter { it.value.sure(4, 0.62f) }.maxByOrNull { it.value.score }?.key
    }

    private fun language(text: String, script: Script): Source? {
        if (script == Script.LATIN) {
            latin = (latin + "\n" + text).takeLast(3000)
            return MachineTranslate.latinLanguage(text) ?: MachineTranslate.latinLanguage(latin) ?: source?.takeIf { it.script == script }
        }
        // 한자만 몇 자 있는 쪽은 앞 쪽 언어를 따름
        if (script == Script.CJK && text.count(script::owns) < 12 && text.none(Script::isKana)) source?.takeIf { it.script == script }?.let { return it }
        return MachineTranslate.languageOf(text, script) ?: source?.takeIf { it.script == script }
    }

    private companion object { const val GOOD = 0.7f }
}
