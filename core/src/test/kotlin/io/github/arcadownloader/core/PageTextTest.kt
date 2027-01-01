package io.github.arcadownloader.core

import io.github.arcadownloader.core.AutoTypeset.Box
import io.github.arcadownloader.core.MachineTranslate.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTextTest {
    @Test fun `모든 문자의 글자표가 있음`() {
        for (s in Script.entries) assertTrue("$s ${s.vocab.size}", s.vocab.size > 90)
        assertTrue(Script.THAI.vocab.any { it.any(Script.THAI::owns) } && Script.CJK.vocab.containsAll(listOf("あ", "你", "ッ")))
    }

    @Test fun `긴 웹툰은 빈틈없이 나눠 봄`() {
        assertEquals(1, PageText.areas(1200, 1700).size)
        assertEquals(1, PageText.areas(2400, 1700).size)
        for ((w, h) in listOf(800 to 15000, 690 to 1800, 9000 to 1000)) {
            val a = PageText.areas(w, h)
            for (y in 0 until h step 53) for (x in 0 until w step 53) assertTrue("$w $h $x $y", a.any { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h })
            assertTrue(a.all { it.x + it.w <= w && it.y + it.h <= h })
        }
    }

    @Test fun `세로줄은 오른쪽부터, 가로줄은 위부터`() {
        val a = Box(200f, 10f, 230f, 300f); val b = Box(160f, 12f, 190f, 250f); val c = Box(120f, 11f, 150f, 280f)
        assertEquals(listOf(a, b, c), PageText.sort(listOf(c, a, b)))
        val d = Box(10f, 10f, 300f, 40f); val e = Box(20f, 50f, 280f, 80f); val f = Box(300f, 51f, 400f, 81f)
        assertEquals(listOf(d, e, f), PageText.sort(listOf(f, e, d)))
        assertEquals(listOf(d, f, e), PageText.sort(listOf(f, e, d), rtl = true))
    }

    @Test fun `후리가나는 본문 줄에 딸림`() {
        val body = Box(100f, 10f, 140f, 300f); val small = Box(142f, 40f, 156f, 110f); val next = Box(50f, 10f, 90f, 300f)
        assertEquals(mapOf(small to body), PageText.ruby(listOf(body, small, next)))
        // 대사에는 들어가지만(같이 지움) 줄 묶음은 하나
        val bubble = Box(20f, 0f, 190f, 330f, AutoTypeset.BUBBLE)
        val item = PageText.group(listOf(bubble), listOf(body, small, next)).single()
        assertEquals(3, item.lines.size)
    }

    @Test fun `다른 말풍선의 줄은 안 섞음`() {
        val one = Box(0f, 0f, 200f, 200f, AutoTypeset.BUBBLE); val two = Box(205f, 0f, 400f, 200f, AutoTypeset.BUBBLE)
        val items = PageText.group(listOf(one, two), listOf(Box(150f, 20f, 180f, 180f), Box(110f, 20f, 140f, 180f), Box(220f, 20f, 250f, 180f)))
        assertEquals(setOf(2, 1), items.map { it.lines.size }.toSet())
        assertTrue(items.all { it.bubble != null })
    }

    @Test fun `줄 잇기와 문장 모양`() {
        assertEquals("冒険者って気まぐれな奴", PageText.join(listOf("冒険者って", "気まぐれな奴"), Source.JA))
        assertEquals("I don't know what I want.", PageText.join(listOf("I DON'T KNOW", "WHAT I WANT."), Source.EN))
        assertEquals("Привет, дорогой", PageText.join(listOf("ПРИВЕТ, ДОРО-", "ГОЙ"), Source.RU))
        assertEquals("สวัสดีครับ", PageText.join(listOf("สวัสดี", "ครับ"), Source.TH))
        assertEquals("За работу", PageText.join(listOf("3A РАБОТУ"), Source.RU))
    }

    @Test fun `효과음과 대사 가르기`() {
        for (s in listOf("ドン", "グイ", "ゴゴゴゴ", "ざわざわ", "どきどきっ")) assertFalse(s, PageText.aside(s, Source.JA))
        for (s in listOf("たのむよっ", "やれやれだ", "何なのよ")) assertTrue(s, PageText.aside(s, Source.JA))
        assertFalse(PageText.aside("CRASH", Source.EN))
        assertTrue(PageText.aside("what is going on", Source.EN))
        for (s in listOf("……！？", "ッ", "ー", "M", "www")) assertFalse(s, PageText.worthTranslating(s))
        for (s in listOf("え？", "だれ？", "OK", "На")) assertTrue(s, PageText.worthTranslating(s))
    }
}

class LanguageTest {
    @Test fun `언어마다 알아봄`() {
        val samples = mapOf(
            Source.JA to "そこにいるのは誰だ", Source.ZH to "你到底是什么人？为什么在这里", Source.EN to "What are you doing here? I told you not to come", Source.RU to "Привет, как твои дела?",
            Source.TH to "สวัสดีครับ เป็นยังไงบ้าง", Source.ES to "¿Qué estás haciendo aquí? No lo sé", Source.PT to "O que você está fazendo aqui? Não sei", Source.FR to "Qu'est-ce que tu fais ici ? Je ne sais pas",
            Source.DE to "Was machst du hier? Ich weiß es nicht", Source.IT to "Che cosa fai qui? Non lo so, ma sono stanco", Source.NL to "Wat doe je hier? Ik weet het niet", Source.PL to "Co tu robisz? Nie wiem, ale się boję",
            Source.TR to "Burada ne yapıyorsun? Ben bir şey bilmiyorum", Source.VI to "Cậu đang làm gì ở đây vậy? Tôi không biết", Source.ID to "Apa yang kamu lakukan di sini? Aku tidak tahu", Source.UK to "Що ти тут робиш? Я не знаю, їй-богу",
            Source.EL to "Τι κάνεις εδώ; Δεν ξέρω", Source.AR to "ماذا تفعل هنا؟ لا أعرف", Source.FA to "اینجا چه کار می‌کنی؟ نمی‌دانم چی بگویم", Source.HI to "तुम यहाँ क्या कर रहे हो", Source.TA to "நீ இங்கே என்ன செய்கிறாய்", Source.TE to "నువ్వు ఇక్కడ ఏమి చేస్తున్నావు",
        )
        assertEquals(Source.entries.toSet(), samples.keys)
        for ((from, text) in samples) assertEquals(text, from, MachineTranslate.detect(listOf(text)))
    }

    @Test fun `못 쓸 번역 거르기`() {
        fun bad(src: String, ko: String, from: Source) = assertTrue("$src → $ko", MachineTranslate.unusable(src, ko, from))
        fun ok(src: String, ko: String, from: Source) = assertFalse("$src → $ko", MachineTranslate.unusable(src, ko, from))
        bad("Привет, как дела?", "Hello, how are you?", Source.RU)
        bad("สวัสดีครับ", "สวัสดีครับ", Source.TH)
        bad("สมกับเป็นเอซ", "さすがエースだね", Source.TH)
        bad("你在哪里", "", Source.ZH)
        bad("Что?", "그 사람이 말하기를 옛날 옛적에 아주 먼 나라에 살던 왕자가 있었다고 합니다", Source.RU)
        bad("うん", "응응응응응응응응응응응응", Source.JA)
        ok("Привет, как дела?", "안녕, 잘 지냈어?", Source.RU)
        ok("OK!", "OK!", Source.EN)
        ok("TVを見た", "TV 봤어", Source.JA)
        ok("ああああああああ", "아아아아아아아아아", Source.JA)
        ok("！？何", "!?", Source.JA)
    }

    @Test fun `폰 안 번역은 말투만 반말로`() {
        assertEquals("난 널 기다렸어", Tone.apply("待ってたよ", "나는 당신을 기다렸습니다.", Source.JA))
        assertEquals("그건 안 돼!", Tone.apply("それはだめだ", "그것은 안 됩니다!", Source.JA))
        // 원문이 공손하면 그대로
        assertEquals("기다렸습니다", Tone.apply("待っていました", "기다렸습니다", Source.JA))
        // 이미 반말이거나 모르는 꼴은 안 건드림
        assertEquals("가자, 빨리!", Tone.casual("가자, 빨리!"))
    }

    @Test fun `Gemini 오류 구분`() {
        assertEquals(MachineTranslate.Problem.QUOTA to 0L, MachineTranslate.geminiProblem(429, "GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        assertEquals(MachineTranslate.Problem.BUSY to 31000L, MachineTranslate.geminiProblem(429, """{"quotaId":"PerMinute","retryDelay": "31s"}"""))
        assertEquals(MachineTranslate.Problem.KEY, MachineTranslate.geminiProblem(400, "API_KEY_INVALID").first)
        assertEquals(MachineTranslate.Problem.BUSY, MachineTranslate.geminiProblem(503, "").first)
        assertEquals(MachineTranslate.Problem.GONE, MachineTranslate.geminiProblem(404, "").first)
    }

    @Test fun `Gemini 는 번호로 맞추고, 모르겠다는 것과 빠진 것을 구분`() {
        val body = """{"candidates":[{"content":{"parts":[{"text":"[{\"n\":1,\"ko\":\"응\"},{\"n\":3,\"ko\":\"\"}]"}]}}]}"""
        assertEquals(listOf("응", null, ""), MachineTranslate.parseGemini(body, 3))
        assertNull(MachineTranslate.parseGemini("""{"candidates":[{"finishReason":"SAFETY"}]}""", 3))
    }
}
