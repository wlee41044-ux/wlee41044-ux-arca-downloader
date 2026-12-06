package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcaApiTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    fun parsesPostUrl() {
        assertEquals(PostRef("genshin", "123"), ArcaApi.parsePostUrl("https://arca.live/b/genshin/123?p=1"))
        assertNull(ArcaApi.parsePostUrl("https://arca.live/b/genshin"))
        assertEquals("https://arca.live/b/genshin/123?p=1", ArcaApi.referer("genshin", "123"))
        assertEquals("https://arca.live/api/app/view/article/breaking/123", ArcaApi.articleApiUrl("123"))
    }

    @Test
    fun parsesArticleJson() {
        val a = ArcaApi.parseArticle(res("api_article.json"))
        assertEquals("오늘 찍은 사진 모음", a.title)
        assertEquals("photo", a.boardSlug)
        assertEquals("123456789", a.id)
        assertTrue(a.content.startsWith("<p>"))
    }

    @Test
    fun extractsFilesLikeGalleryDl() {
        val files = ArcaApi.extractFiles(ArcaApi.parseArticle(res("api_article.json")).content)
        val o = "https://ac-o.namu.la/20241201sac"
        assertEquals(
            listOf(
                // ac-p → ac-o, ?type=orig& + 원래 쿼리, 엔티티 해제
                MediaCandidate("$o/aaaa1111.jpg?type=orig&expires=1733100000&key=K1"),
                // data-originalurl 우선
                MediaCandidate("$o/bbbb2222.png?type=orig&expires=1&key=K2"),
                // video → gif 를 HEAD 로 확인
                MediaCandidate(
                    "$o/cccc3333.mp4?type=orig&expires=1&key=K3",
                    gifCheckUrl = "$o/cccc3333.gif?type=orig&expires=1&key=K3",
                ),
                // data-orig 확장자가 다르면 그 확장자 먼저, 원래 주소는 예비
                MediaCandidate(
                    "$o/dddd4444.png?type=orig&expires=1&key=K4",
                    fallbacks = listOf("$o/dddd4444.webp?type=orig&expires=1&key=K4"),
                ),
                // data-orig 가 같으면 그대로 (gif 확인도 안 함)
                MediaCandidate("$o/eeee5555.mp4?type=orig&k=5"),
                // 이모티콘 제외, 같은 경로 중복 제외, data-src 는 src 로 안 봄, 사이트 /static/ 이미지 제외
            ),
            files,
        )
    }

    @Test
    fun attemptsOrder() {
        val c = MediaCandidate("u.mp4", fallbacks = listOf("f"), gifCheckUrl = "u.gif")
        assertEquals(listOf("u.gif", "u.mp4", "f"), c.attempts(gifExists = true))
        assertEquals(listOf("u.mp4", "f"), c.attempts(gifExists = false))
    }

    @Test
    fun deviceTokenIs64Hex() {
        val t = ArcaApi.newDeviceToken()
        assertEquals(64, t.length)
        assertTrue(t.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun errorMessage() {
        assertEquals("없는 글", ArcaApi.errorMessage("""{"message":"없는 글"}"""))
        assertNull(ArcaApi.errorMessage("<html>"))
    }
}
