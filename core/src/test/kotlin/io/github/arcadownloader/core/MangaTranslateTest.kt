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
        assertTrue(MangaTranslate.url(" ").endsWith("/gemini-2.5-flash:generateContent"))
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
}
