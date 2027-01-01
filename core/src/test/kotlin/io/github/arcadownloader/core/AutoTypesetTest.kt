package io.github.arcadownloader.core

import io.github.arcadownloader.core.AutoTypeset.Box
import io.github.arcadownloader.core.AutoTypeset.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTypesetTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    /** 회색 바탕 위 타원 말풍선(검은 테두리) + 가운데 글자 획 2개 */
    private fun page(gap: Boolean = false): AutoTypeset.Pixels {
        val w = 200
        val h = 240
        val d = IntArray(w * h) { 0xFF909090.toInt() }
        for (y in 0 until h) for (x in 0 until w) {
            val e = Math.hypot((x - 100) / 80.0, (y - 120) / 100.0)
            if (e < 1) d[y * w + x] = if (e > 0.96 && !(gap && y in 118..121 && x > 100)) black else white
        }
        for (y in 90..150) { for (x in 90..94) d[y * w + x] = black; for (x in 106..110) d[y * w + x] = black }
        return AutoTypeset.Pixels(w, h, d)
    }

    private val text = Box(86f, 86f, 114f, 154f)

    @Test fun `말풍선 글자만 지우고 테두리는 남김`() {
        for (gap in listOf(false, true)) {
            val p = page(gap)
            val border = p.d.copyOf()
            val e = AutoTypeset.erase(p, text, dialogue = true, shared = false, pageWidth = 800, artText = false)
            assertNotNull("gap=$gap", e)
            for (y in 86..154) for (x in 86..114) assertTrue((p.d[y * 200 + x] and 255) > 240)
            // 테두리·바깥은 그대로
            assertEquals(border[22 * 200 + 100], p.d[22 * 200 + 100])
            assertEquals(0xFF909090.toInt(), p.d[5 * 200 + 5])
            // 앉힐 자리: 가운데, 원래 글자보다 넓고 말풍선 안
            val l = e!!.layout
            assertEquals(100f, l.cx, 3f)
            assertEquals(120f, l.cy, 3f)
            assertTrue("w=${l.w}", l.w > 70 && l.w < 160)
            assertFalse(e.darkBackground)
        }
    }

    @Test fun `그림 위 글자는 원할 때만 지움`() {
        val p = AutoTypeset.Pixels(100, 100, IntArray(10000) { if ((it % 100 / 6 + it / 100 / 6) % 2 == 0) white else black })
        val t = Box(30f, 30f, 70f, 70f)
        assertNull(AutoTypeset.erase(p, t, dialogue = false, shared = false, pageWidth = 800, artText = false))
        assertTrue(AutoTypeset.erase(p, t, dialogue = false, shared = false, pageWidth = 800, artText = true)!!.outline)
    }

    @Test fun `겹친 상자 정리와 조각 좌표`() {
        // 448 입력에서 (224,224) 가운데 100x50 글자
        val out = FloatArray(16)
        floatArrayOf(224f, 224f, 100f, 50f, 0.9f, 0.1f, 0.9f, 0.1f).copyInto(out)
        val tile = AutoTypeset.Tile(0, 300, 896)
        val b = AutoTypeset.decode(out, tile, 2f, 896, 1300).single()
        assertEquals(AutoTypeset.TEXT_IN_BUBBLE, b.cls)
        assertEquals(348f, b.l, 0.1f)
        assertEquals(698f, b.t, 0.1f)
        assertEquals(1, AutoTypeset.merge(listOf(b, b.copy(l = b.l + 5, score = 0.5f))).size)
    }

    @Test fun `여러 배율로 쪽 전체를 빈틈 없이 훑음`() {
        for ((w, h) in listOf(800 to 15000, 1200 to 1700, 2400 to 1700, 1000 to 1000)) {
            val t = AutoTypeset.tiles(w, h)
            for (size in t.map { it.size }.distinct()) for (y in 0 until h step 97) for (x in 0 until w step 97) {
                assertTrue("$w $h $size $x $y", t.any { it.size == size && x >= it.x && x < it.x + size && y >= it.y && y < it.y + size })
            }
        }
    }

    @Test fun `글자 상자 일부만 남지 않게 합치고 다른 말풍선끼리는 안 합침`() {
        val bubble = Box(0f, 0f, 200f, 200f, AutoTypeset.BUBBLE, 0.9f)
        val other = Box(300f, 0f, 500f, 200f, AutoTypeset.BUBBLE, 0.9f)
        val column = Box(100f, 40f, 130f, 160f, score = 0.9f)
        val whole = Box(50f, 40f, 130f, 160f, score = 0.5f)
        val second = Box(350f, 40f, 450f, 160f, score = 0.8f)
        val huge = Box(50f, 40f, 450f, 160f, score = 0.3f)
        val texts = AutoTypeset.merge(listOf(bubble, other, column, whole, second, huge)).filter { it.cls != AutoTypeset.BUBBLE }
        assertEquals(setOf(50f, 350f), texts.map { it.l }.toSet())
        assertEquals(listOf(other), AutoTypeset.emptyBubbles(listOf(bubble, other, column)))
    }

    @Test fun `못 찾은 말풍선 안의 먹 자리`() {
        val ink = AutoTypeset.ink(page(), Box(20f, 20f, 180f, 220f), 800)!!
        assertEquals(90f, ink.l, 2f)
        assertEquals(111f, ink.r, 2f)
        assertEquals(90f, ink.t, 2f)
    }

    @Test fun `대사는 말풍선을 못 찾아도 꼭 넣음`() {
        val p = AutoTypeset.Pixels(100, 100, IntArray(10000) { if ((it % 100 / 6 + it / 100 / 6) % 2 == 0) white else black })
        assertNotNull(AutoTypeset.erase(p, Box(30f, 30f, 70f, 70f), dialogue = true, shared = false, pageWidth = 800, artText = false))
    }

    @Test fun `읽는 순서는 오른쪽 위부터`() {
        fun item(x: Float, y: Float) = Item(Box(x, y, x + 50, y + 80), null)
        val a = item(300f, 10f)
        val b = item(50f, 30f)
        val c = item(310f, 400f)
        val d = item(40f, 420f)
        assertEquals(listOf(a, b, c, d), AutoTypeset.order(listOf(d, b, c, a), rtl = true))
        assertEquals(listOf(b, a, d, c), AutoTypeset.order(listOf(d, b, c, a), rtl = false))
    }

    @Test fun `줄바꿈은 낱말 단위, 크기는 상자에 맞춤`() {
        val f = AutoTypeset.fit("거기 누구야 대답해", 60f, 100f, 40f) { it.length.toFloat() }
        assertEquals("거기 누구야 대답해", f.lines.joinToString(" "))
        assertTrue(f.lines.all { it.length * f.size <= 60.01f })
        assertTrue(f.lines.size * f.size * AutoTypeset.LINE <= 100.01f)
        // 한 낱말이 아주 길면 쪼갬
        assertTrue(AutoTypeset.fit("가".repeat(40), 60f, 100f, 40f) { it.length.toFloat() }.lines.size > 1)
    }

    @Test fun `글자 읽기 되풀이 막기와 글자 만들기`() {
        val logits = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 9f, 5f)
        assertEquals(6L, AutoTypeset.nextToken(logits, 0, 8, listOf(2)))
        assertEquals(7L, AutoTypeset.nextToken(logits, 0, 8, listOf(2, 5, 5, 6, 5, 5)))
        val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "[MASK]", "だ", "れ", "##？")
        assertEquals("だれ？", AutoTypeset.detokenize(listOf(2, 5, 6, 7, 3), vocab))
        assertFalse(AutoTypeset.worthTranslating("……！？ー"))
        assertTrue(AutoTypeset.worthTranslating("だれ？"))
    }

    @Test fun `번역기 요청과 응답`() {
        val body = MachineTranslate.deeplBody(listOf("誰\"だ"), "앞", MachineTranslate.Source.JA)
        assertTrue(body.contains("\"context\":\"앞\"") && body.contains("誰\\\"だ") && body.contains("\"target_lang\":\"KO\""))
        assertEquals(listOf("누구야?"), MachineTranslate.parseDeepl("""{"translations":[{"detected_source_language":"JA","text":"누구야?"}]}"""))
        assertEquals(listOf("응", "그래"), MachineTranslate.parseAzure("""[{"translations":[{"text":"응","to":"ko"}]},{"translations":[{"text":"그래","to":"ko"}]}]"""))
        assertEquals(12L to 1000000L, MachineTranslate.parseDeeplUsage("""{"character_count":12,"character_limit":1000000}"""))
        assertEquals(MachineTranslate.Problem.QUOTA, MachineTranslate.problem(456))
        assertEquals("https://api-free.deepl.com", MachineTranslate.deeplHosts("abc:fx").single())
    }

    @Test fun `Gemini 응답은 개수가 맞을 때만`() {
        val ok = """{"candidates":[{"content":{"parts":[{"text":"[\"응\",\"그래\"]"}]}}]}"""
        assertEquals(listOf("응", "그래"), MachineTranslate.parseGemini(ok, 2))
        assertNull(MachineTranslate.parseGemini(ok, 3))
        assertNull(MachineTranslate.parseGemini("""{"promptFeedback":{"blockReason":"OTHER"}}""", 2))
        assertTrue(MachineTranslate.geminiBody(listOf("うん"), listOf("ね" to "저기"), "제목", MachineTranslate.Source.JA).contains("저기"))
    }

    @Test fun `언어 알아보기`() {
        assertEquals(MachineTranslate.Source.JA, MachineTranslate.detect(listOf("そこにいるのは", "誰だ？")))
        assertEquals(MachineTranslate.Source.ZH, MachineTranslate.detect(listOf("你是谁？为什么在这里", "快走ト")))
        assertEquals(MachineTranslate.Source.EN, MachineTranslate.detect(listOf("WHO ARE YOU?")))
        assertNull(MachineTranslate.detect(listOf("……", "！？")))
        assertFalse(MachineTranslate.azureUrl(MachineTranslate.Source.ZH).contains("from="))
    }

    @Test fun `세로쓰기를 가로로 늘어놓음`() {
        // 글자 20x20, 두 줄(오른쪽 3글자, 왼쪽 2글자). 줄 사이 20, 글자 사이 4
        val w = 100
        val d = IntArray(w * 100) { white }
        fun glyph(x: Int, y: Int) { for (yy in 0 until 20) for (xx in 0 until 20) d[(y + yy) * w + x + xx] = black }
        for (i in 0..2) glyph(60, 10 + i * 24)
        for (i in 0..1) glyph(20, 10 + i * 24)
        val h = AutoTypeset.horizontal(AutoTypeset.Pixels(w, 100, d))!!
        assertTrue("${h.w}x${h.h}", h.w in 65..90 && h.h in 45..65)
        assertEquals(5 * 400, h.d.count { it and 255 == 0 })
        // 가로쓰기는 그대로 둠
        val r = IntArray(w * 100) { white }
        for (row in 0..1) for (i in 0..2) for (yy in 0 until 20) for (xx in 0 until 20) r[(10 + row * 40 + yy) * w + 10 + i * 24 + xx] = black
        assertNull(AutoTypeset.horizontal(AutoTypeset.Pixels(w, 100, r)))
    }

    @Test fun `DeepL 말투 지시와 줄 나누기`() {
        val ins = MachineTranslate.instructions("유이: 여고생, 반말\n" + "가".repeat(3000))
        assertTrue(ins.size <= 10 && ins.all { it.length <= 300 } && ins.any { it.contains("유이") })
        assertTrue(MachineTranslate.deeplBody(listOf("a"), "", MachineTranslate.Source.JA, ins).contains("custom_instructions"))
        assertFalse(MachineTranslate.deeplBody(listOf("a"), "", MachineTranslate.Source.JA).contains("custom_instructions"))
        assertEquals(listOf("응", "그래"), MachineTranslate.splitLines("응\n\n 그래 ", 2))
        assertNull(MachineTranslate.splitLines("응 그래", 2))
    }

    @Test fun `깨져 읽힌 일본어를 중국어나 영어로 보지 않음`() {
        val ja = listOf("これでお母さん帰ってきても安心だよね？", "ありがとう")
        assertEquals(MachineTranslate.Source.JA, MachineTranslate.decide(ja, listOf("5「去1《", "安心母帰"), listOf("y|<y></y>", "s")))
        assertEquals(MachineTranslate.Source.JA, MachineTranslate.decide(listOf("大丈夫"), listOf("大丈夫"), listOf("")))
        assertEquals(MachineTranslate.Source.ZH, MachineTranslate.decide(listOf("体悲会在反里", "我知道子"), listOf("你怎么会在这里？", "我知道了，走吧"), listOf("")))
        assertEquals(MachineTranslate.Source.EN, MachineTranslate.decide(listOf("ＷＨ０"), listOf("WHO ARE YOU"), listOf("WHO ARE YOU?", "THANKS FOR EVERYTHING")))
    }

    @Test fun `같은 글을 겹쳐 잡은 상자는 하나로`() {
        val bubble = Box(0f, 0f, 260f, 400f, AutoTypeset.BUBBLE, 0.9f)
        val left = Box(20f, 150f, 120f, 380f, score = 0.9f)
        val right = Box(125f, 40f, 240f, 300f, score = 0.9f)
        val whole = Box(70f, 90f, 200f, 330f, score = 0.6f)
        val texts = AutoTypeset.merge(listOf(bubble, left, right, whole)).filter { it.cls != AutoTypeset.BUBBLE }
        for (a in texts) for (b in texts) if (a !== b) assertTrue(a.inter(b) <= minOf(a.area, b.area) * 0.2f)
        assertTrue(AutoTypeset.together(Item(left, bubble), Item(right, bubble)))
        assertFalse(AutoTypeset.together(Item(left, bubble), Item(Box(20f, 0f, 120f, 100f), bubble)))
    }

    @Test fun `앉힐 자리가 겹치면 나눔`() {
        val r = AutoTypeset.separate(listOf(Box(0f, 0f, 120f, 200f), Box(80f, 50f, 220f, 260f), Box(0f, 180f, 100f, 300f)))
        for (i in r.indices) { assertTrue(r[i].w > 20 && r[i].h > 20); for (j in i + 1 until r.size) assertEquals(0f, r[i].inter(r[j]), 0.01f) }
    }
}
