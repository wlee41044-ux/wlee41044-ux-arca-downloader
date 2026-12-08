package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaTranslateTest {
    private val response = """
        {"candidates":[{"content":{"parts":[{"text":"```json\n[{\"box_2d\":[100,200,300,400],\"text\":\"こんにちは\",\"ko\":\"안녕\"},{\"box_2d\":[500,500,400,600],\"text\":\"bad\",\"ko\":\"x\"},{\"box_2d\":[0,0,1000],\"ko\":\"y\"},{\"box_2d\":[600,100,700,1200],\"text\":\"Hi\",\"ko\":\"  \"},{\"box_2d\":[600,100,700,1200],\"text\":\"Yo\",\"ko\":\"야\"}]\n```"}]}}]}
    """.trimIndent()

    @Test
    fun parsesBubblesAndDropsBadOnes() {
        val list = MangaTranslate.parse(response)
        assertEquals(2, list.size)
        assertEquals(Bubble(0.1f, 0.2f, 0.3f, 0.4f, "こんにちは", "안녕"), list[0])
        assertEquals(1f, list[1].right) // 1000 넘으면 끝으로
        assertEquals("야", list[1].translated)
    }

    @Test
    fun emptyAndBroken() {
        assertEquals(emptyList<Bubble>(), MangaTranslate.parse("""{"candidates":[{"content":{"parts":[{"text":"[]"}]}}]}"""))
        assertEquals(emptyList<Bubble>(), MangaTranslate.parse("""{"promptFeedback":{}}"""))
        assertEquals(emptyList<Bubble>(), MangaTranslate.parseItems("not json"))
    }

    @Test
    fun cacheRoundTrip() {
        val b = listOf(Bubble(0.1f, 0.2f, 0.3f, 0.4f, "a", "가"))
        val (w, h, items) = MangaTranslate.fromCache(MangaTranslate.toCache(800, 1200, b))!!
        assertEquals(800, w); assertEquals(1200, h)
        assertEquals(1, items.size)
        assertEquals(0.4f, items[0].right, 0.0001f)
        assertNull(MangaTranslate.fromCache("{}"))
    }

    @Test
    fun requestHasImageAndJsonMode() {
        val body = MangaTranslate.requestBody("QUJD", "image/jpeg")
        assertTrue(body.contains("\"inline_data\""))
        assertTrue(body.contains("\"QUJD\""))
        assertTrue(body.contains("application/json"))
        assertTrue(body.contains("\"thinkingLevel\":\"low\""))
        assertTrue(!MangaTranslate.requestBody("QUJD", "image/jpeg", thinking = false).contains("thinking"))
        assertTrue(MangaTranslate.url(" ").endsWith("/gemini-flash-latest:generateContent"))
    }

    @Test
    fun errorsAreFriendly() {
        assertTrue(MangaTranslate.errorMessage(429, null).contains("사용량"))
        assertTrue(MangaTranslate.errorMessage(400, """{"error":{"message":"API key not valid."}}""").contains("키"))
    }

    @Test
    fun fitText() {
        val small = MangaTranslate.fitTextPx(100f, 100f, 50, 8f, 40f)
        val big = MangaTranslate.fitTextPx(100f, 100f, 2, 8f, 40f)
        assertTrue(small < big)
        assertEquals(40f, big)
    }

    @Test
    fun picksModel() {
        fun m(n: String, gen: Boolean = true) = """{"name":"models/$n","supportedGenerationMethods":[${if (gen) "\"generateContent\"" else "\"embedContent\""}]}"""
        val withAlias = """{"models":[${m("gemini-3.7-flash")},${m("gemini-flash-latest")},${m("text-embedding-004", false)}]}"""
        assertEquals("gemini-flash-latest", MangaTranslate.pickModel(withAlias))
        val noAlias = """{"models":[${m("gemini-3.5-flash")},${m("gemini-3.7-flash")},${m("gemini-3.7-flash-lite")},${m("gemini-3.8-flash-preview-09-2026")},${m("gemini-3.7-pro")}]}"""
        assertEquals("gemini-3.7-flash", MangaTranslate.pickModel(noAlias))
        val onlyPreview = """{"models":[${m("gemini-4.0-flash-preview")}]}"""
        assertEquals("gemini-4.0-flash-preview", MangaTranslate.pickModel(onlyPreview))
        assertEquals(null, MangaTranslate.pickModel("""{"models":[]}"""))
        assertEquals(null, MangaTranslate.pickModel("oops"))
    }

    @Test
    fun openAiStyle() {
        val body = MangaTranslate.openAiBody("m", "QUJD", "image/jpeg")
        assertTrue(body.contains("data:image/jpeg;base64,QUJD"))
        assertTrue(body.contains("json_object"))
        assertTrue(MangaTranslate.PROMPT.contains("items"))
        val res = """{"choices":[{"message":{"content":"{\"items\":[{\"box_2d\":[100,200,300,400],\"text\":\"a\",\"ko\":\"가\"}]}"}}]}"""
        assertEquals(listOf(Bubble(0.1f, 0.2f, 0.3f, 0.4f, "a", "가")), MangaTranslate.parseOpenAi(res))
        assertEquals(emptyList<Bubble>(), MangaTranslate.parseOpenAi("""{"choices":[{"message":{"content":"{\"items\":[]}"}}]}"""))
        assertTrue(MangaTranslate.openAiError("Mistral", 429, null).contains("사용량"))
    }

    @Test
    fun picksOpenRouterFreeVision() {
        val list = """{"data":[
          {"id":"some/text-only:free","pricing":{"prompt":"0","completion":"0"},"architecture":{"input_modalities":["text"]}},
          {"id":"meta-llama/llama-4-scout:free","pricing":{"prompt":"0","completion":"0"},"architecture":{"input_modalities":["text","image"]}},
          {"id":"google/gemini-x-flash:free","pricing":{"prompt":"0","completion":"0"},"architecture":{"input_modalities":["image","text"]}},
          {"id":"openai/paid","pricing":{"prompt":"0.001","completion":"0.002"},"architecture":{"input_modalities":["image","text"]}}
        ]}"""
        assertEquals("google/gemini-x-flash:free", MangaTranslate.pickOpenRouterModel(list))
        assertEquals(null, MangaTranslate.pickOpenRouterModel("""{"data":[]}"""))
    }

    @Test
    fun localUrls() {
        assertEquals("http://192.168.0.10:11434/v1/chat/completions", MangaTranslate.localUrl("192.168.0.10"))
        assertEquals("http://192.168.0.10:1234/v1/chat/completions", MangaTranslate.localUrl("192.168.0.10:1234/"))
        assertEquals("http://pc.local:11434/v1/chat/completions", MangaTranslate.localUrl("http://pc.local:11434/v1"))
        assertEquals("https://x.ts.net:443/v1/chat/completions", MangaTranslate.localUrl("https://x.ts.net:443/v1/chat/completions"))
        assertEquals(null, MangaTranslate.localUrl("  "))
    }

    @Test
    fun objectResultWithBubbleAndNames() {
        val (items, names) = MangaTranslate.parseResult(
            """```json
            {"items":[{"box_2d":[200,300,300,400],"bubble_2d":[150,250,350,450],"text":"ナルト","ko":"나루토"},{"box_2d":[1,2,3,4],"ko":""}],"names":{"ナルト":"나루토"}}
            ```""",
        )
        assertEquals(1, items.size)
        assertEquals(0.15f, items[0].bTop, 1e-4f)
        assertEquals(0.45f, items[0].bRight, 1e-4f)
        assertEquals(mapOf("ナルト" to "나루토"), names)
        // 배열만 와도 됨, 말풍선 자리는 글자 자리와 같음
        val (arr, n2) = MangaTranslate.parseResult("""[{"box_2d":[100,200,300,400],"text":"a","ko":"가"}]""")
        assertEquals(listOf(Bubble(0.1f, 0.2f, 0.3f, 0.4f, "a", "가")), arr)
        assertTrue(n2.isEmpty())
        // 말풍선이 글자를 못 품으면 합침
        val (m, _) = MangaTranslate.parseResult("""{"items":[{"box_2d":[100,100,500,500],"bubble_2d":[200,200,300,300],"ko":"가"}]}""")
        assertEquals(0.1f, m[0].bTop, 1e-4f)
        assertEquals(0.5f, m[0].bRight, 1e-4f)
    }

    @Test
    fun cacheVersion() {
        val b = listOf(Bubble(0.1f, 0.2f, 0.3f, 0.4f, "a", "가", 0.05f, 0.15f, 0.35f, 0.45f))
        assertEquals(b, MangaTranslate.fromCache(MangaTranslate.toCache(10, 20, b))!!.third)
        // 예전(v 없음) 결과는 다시 역식
        assertNull(MangaTranslate.fromCache("""{"w":1,"h":1,"items":[]}"""))
    }

    @Test
    fun promptContext() {
        val p = MangaTranslate.prompt(TrContext("제목", mapOf("Taro" to "타로"), listOf(Bubble(0f, 0f, 1f, 1f, "hi", "안녕")), 1, 3))
        assertTrue(p.contains("Taro = 타로"))
        assertTrue(p.contains("hi => 안녕"))
        assertTrue(p.contains("part 2 of 3"))
        assertEquals(MangaTranslate.PROMPT, MangaTranslate.prompt())
    }

    @Test
    fun tallWebtoonTiles() {
        assertEquals(listOf(Tile(0, 1500, 0, 1500)), MangaTranslate.tiles(1000, 1500))
        val t = MangaTranslate.tiles(800, 10000)
        assertTrue(t.size > 1)
        assertEquals(0, t.first().start)
        assertEquals(10000, t.last().end)
        // 맡은 자리가 빈틈·겹침 없이 이어짐
        for (i in 1 until t.size) assertEquals(t[i - 1].ownEnd, t[i].ownStart)
        assertEquals(0, t.first().ownStart)
        assertEquals(10000, t.last().ownEnd)
        for (x in t) assertTrue(x.end - x.start <= 1280 && x.ownStart >= x.start && x.ownEnd <= x.end)
        // 조각 → 전체 좌표
        val tile = Tile(1000, 2000, 1100, 1900)
        val b = MangaTranslate.fromTile(Bubble(0.4f, 0.1f, 0.6f, 0.2f, "a", "가"), tile, 4000)!!
        assertEquals(0.35f, b.top, 1e-4f)
        assertEquals(0.4f, b.bottom, 1e-4f)
        assertNull(MangaTranslate.fromTile(Bubble(0.0f, 0.1f, 0.05f, 0.2f, "a", "가"), tile, 4000))
    }
}
