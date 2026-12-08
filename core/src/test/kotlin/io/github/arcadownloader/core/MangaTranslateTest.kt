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
        assertTrue(MangaTranslate.PROMPT_OBJECT.contains("items"))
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
}
