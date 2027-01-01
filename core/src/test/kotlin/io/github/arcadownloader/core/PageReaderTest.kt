package io.github.arcadownloader.core

import io.github.arcadownloader.core.AutoTypeset.Box
import io.github.arcadownloader.core.MachineTranslate.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** 가짜 모델로 쪽 읽기 전체를 돌려 봄 (진짜 모델 시험은 저장소 밖에서 실제 쪽으로) */
class PageReaderTest {
    /** 줄 하나: 자리, 문자별로 읽히는 글과 확신 (안 적은 문자는 엉터리로 읽힘) */
    private class Strip(val box: Box, val read: Map<Script, Pair<String, Float>>)

    private class Fake(val strips: List<Strip>, val bubbles: List<Box>) : PageReader.Engine {
        val used = mutableSetOf<Script>()
        // 줄 번호를 밝기로 적어 둠
        val page = Picture(800, 1100) { x, y, w, h ->
            IntArray(w * h) { i ->
                val k = strips.indexOfFirst { s -> (x + i % w) + 0.5f in s.box.l..s.box.r && (y + i / w) + 0.5f in s.box.t..s.box.b }
                val v = if (k < 0) 255 else 10 + k * 12
                (255 shl 24) or (v * 0x10101)
            }
        }
        override fun boxes(p: Picture) = bubbles
        override fun lines(x: PageText.Input): FloatArray {
            val out = FloatArray(x.w * x.h)
            val kx = x.w / 800f; val ky = x.h / 1100f
            for (s in strips) {
                // 모델처럼 실제보다 가늘게
                val d = minOf(s.box.w, s.box.h) * 0.2f
                for (y in ((s.box.t + d) * ky).toInt() until ((s.box.b - d) * ky).toInt()) for (xx in ((s.box.l + d) * kx).toInt() until ((s.box.r - d) * kx).toInt()) out[y * x.w + xx] = 0.9f
            }
            return out
        }
        override fun read(script: Script, x: PageText.Input): FloatArray {
            used += script
            // 가운데 점의 밝기 → 줄 번호
            val line = x.data.take(x.w * x.h).map { ((it * 0.5f + 0.5f) * 255).roundToInt() }.filter { v -> v < 250 && (v - 10) % 12 == 0 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let { (it - 10) / 12 }
            val (text, conf) = strips.getOrNull(line ?: -1)?.read?.get(script) ?: ("" to 0f)
            val v = script.vocab
            val ids = text.flatMap { c -> listOf(v.indexOf(c.toString()).also { check(it > 0) { "$script 글자표에 $c 없음" } }, 0) }
            return FloatArray(maxOf(1, ids.size) * v.size).also { o -> if (ids.isEmpty()) o[0] = 1f; ids.forEachIndexed { t, i -> o[t * v.size + i] = if (i == 0) 1f else conf } }
        }
    }

    private fun bubble(l: Float, t: Float, r: Float, b: Float) = Box(l, t, r, b, AutoTypeset.BUBBLE, 0.9f)
    private fun rows(x: Float, y: Float, vararg read: Map<Script, Pair<String, Float>>) = read.mapIndexed { i, m -> Strip(Box(x, y + i * 40, x + 260, y + i * 40 + 30), m) }

    private val thai = listOf("สมกับเป็นเอซ", "มันแน่อยู่แล้ว", "ไปกันเถอะ", "รอฉันด้วย").map { mapOf(Script.THAI to (it to 0.95f), Script.CJK to ("41agh" to 0.4f), Script.LATIN to ("auhulu" to 0.45f), Script.CYRILLIC to ("лини" to 0.4f)) }

    @Test fun `태국어 쪽`() {
        val f = Fake(rows(60f, 100f, thai[0], thai[1]) + rows(420f, 500f, thai[2], thai[3]), listOf(bubble(40f, 80f, 340f, 200f), bubble(400f, 480f, 700f, 600f)))
        val page = PageReader(f, null).read(f.page)
        assertEquals(Source.TH, page.source)
        assertEquals(listOf("สมกับเป็นเอซมันแน่อยู่แล้ว", "ไปกันเถอะรอฉันด้วย"), page.speeches.map { it.text })
    }

    @Test fun `일본어 표지 뒤의 태국어 쪽도 쪽마다 알아봄`() {
        fun ja(s: String) = mapOf(Script.CJK to (s to 0.97f), Script.THAI to ("กก" to 0.3f))
        val cover = Fake(rows(60f, 100f, ja("これは表紙のことば"), ja("ほんとうに大丈夫かな"), ja("きっと大丈夫だよ")), listOf(bubble(40f, 80f, 340f, 240f)))
        val body = Fake(rows(60f, 100f, *thai.toTypedArray()), listOf(bubble(40f, 80f, 340f, 280f)))
        val both = object : PageReader.Engine {
            var now: Fake = cover
            override fun boxes(p: Picture) = now.boxes(p)
            override fun lines(x: PageText.Input) = now.lines(x)
            override fun read(script: Script, x: PageText.Input) = now.read(script, x)
        }
        val reader = PageReader(both, null)
        assertEquals(Source.JA, reader.read(cover.page).source)
        both.now = body
        assertEquals(Source.TH, reader.read(body.page).source)
    }

    @Test fun `러시아어를 로마자로 보지 않음`() {
        fun ru(s: String, fake: String) = mapOf(Script.CYRILLIC to (s to 0.9f), Script.CJK to (fake to 0.8f), Script.LATIN to (fake to 0.82f))
        val f = Fake(rows(60f, 100f, ru("ВСЕМ СПАСИБО", "BCEM CHACH5O"), ru("ЗА РАБОТУ", "3A PA5OTY"), ru("ДО ЗАВТРА", "DO 3ABTPA")), listOf(bubble(40f, 80f, 340f, 240f)))
        val page = PageReader(f, null).read(f.page)
        assertEquals(Source.RU, page.source)
        assertEquals("Всем спасибо за работу до завтра", page.speeches.single().text)
    }

    @Test fun `한국어 쪽은 번역하지 않음`() {
        fun ko(s: String) = mapOf(Script.KOREAN to (s to 0.96f), Script.CJK to ("人丁口出41" to 0.4f))
        val f = Fake(rows(60f, 100f, ko("여기서 뭐 하는 거야"), ko("나도 잘 모르겠어"), ko("빨리 돌아가자")), listOf(bubble(40f, 80f, 340f, 240f)))
        val page = PageReader(f, null).read(f.page)
        assertTrue(page.korean && page.speeches.isEmpty())
        assertNull(page.source)
    }

    @Test fun `일본어만 있는 책은 다른 모델을 받지 않음`() {
        fun ja(s: String) = mapOf(Script.CJK to (s to 0.97f))
        val f = Fake(rows(60f, 100f, ja("これは本当のことば"), ja("ほんとうに大丈夫かな")), listOf(bubble(40f, 80f, 340f, 200f)))
        PageReader(f, null).read(f.page)
        assertEquals(setOf(Script.CJK), f.used)
    }

    @Test fun `못 읽은 대사는 엉뚱한 글 대신 빈 자리로, 빈 쪽은 아무것도 안 만듦`() {
        fun ja(s: String, c: Float) = mapOf(Script.CJK to (s to c))
        val f = Fake(rows(60f, 100f, ja("これは本当のことば", 0.97f), ja("ほんとうに大丈夫かな", 0.97f)) + rows(420f, 500f, ja("困宮去口", 0.4f)), listOf(bubble(40f, 80f, 340f, 200f), bubble(400f, 480f, 700f, 560f)))
        val page = PageReader(f, null).read(f.page)
        assertEquals(setOf("これは本当のことばほんとうに大丈夫かな", ""), page.speeches.map { it.text }.toSet())
        val empty = Fake(emptyList(), emptyList())
        assertTrue(PageReader(empty, null).read(empty.page).speeches.isEmpty())
    }
}
