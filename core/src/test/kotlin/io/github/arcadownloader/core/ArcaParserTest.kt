package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcaParserTest {
    private fun res(name: String): String =
        javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    /** og 제목에서 채널 이름을 떼어낸다 */
    fun ogTitleStripsChannelSuffix() {
        val post = ArcaParser.parse(res("article_basic.html"), "https://arca.live/b/photo/123")
        assertEquals("오늘 찍은 사진 모음", post.title)
    }

    @Test
    /** 본문 이미지와 영상을 순서대로 원본 화질로 모으고 중복과 이모티콘을 뺀다 */
    fun collectsBodyMediaInOrderAsOriginalWithoutDuplicatesOrEmoticons() {
        val post = ArcaParser.parse(res("article_basic.html"), "https://arca.live/b/photo/123")
        assertEquals(
            listOf(
                "https://ac-p1.namu.la/20241201sac/aaaa1111.jpg?expires=1733100000&key=K1&type=orig",
                "https://ac-p1.namu.la/20241201sac/bbbb2222.png?expires=1733100000&key=K2&type=orig",
                "https://ac-p1.namu.la/20241201sac/cccc3333.mp4?expires=1733100000&key=K3&type=orig",
                "https://ac.namu.la/20241201sac/dddd4444.webp?type=orig",
            ),
            post.images,
        )
    }

    @Test
    /** og 제목이 없으면 article-head 제목을 쓰고 배지는 뺀다 */
    fun fallsBackToArticleHeadTitleWithoutBadge() {
        val post = ArcaParser.parse(res("article_no_og.html"))
        assertEquals("제목에 금지문자: / \\ * ? \" < > |", post.title)
        assertEquals("제목에 금지문자_ _ _ _ _ _ _ _ _", FileNames.sanitize(post.title))
    }

    @Test
    /** article-content 셀렉터와 data-src, video source 도 인식한다 */
    fun supportsArticleContentDataSrcAndVideoSource() {
        val post = ArcaParser.parse(res("article_no_og.html"))
        assertEquals(
            listOf(
                "https://ac-p1.namu.la/20241202sac/eeee5555.jpeg?expires=1&key=X&type=orig",
                "https://ac-p1.namu.la/20241202sac/ffff6666.mp4?expires=1&key=Y&type=orig",
            ),
            post.images,
        )
    }

    @Test
    /** 이미지가 없으면 빈 목록 */
    fun noImagesGivesEmptyList() {
        val post = ArcaParser.parse(res("article_no_images.html"))
        assertEquals("글만 있는 게시글", post.title)
        assertTrue(post.images.isEmpty())
    }

    @Test
    /** 제목을 못 찾으면 null */
    fun missingTitleIsNull() {
        val post = ArcaParser.parse("<html><body><div class='fr-view'></div></body></html>")
        assertNull(post.title)
    }

    @Test
    /** type=orig 처리 */
    fun addsTypeOrig() {
        assertEquals("https://ac.namu.la/a/b.png?type=orig", ArcaParser.normalizeMediaUrl("//ac.namu.la/a/b.png"))
        assertEquals("https://ac.namu.la/a/b.png?type=orig", ArcaParser.normalizeMediaUrl("https://ac.namu.la/a/b.png?type=orig"))
        assertEquals("https://ac.namu.la/a/b.png?x=1&type=orig", ArcaParser.normalizeMediaUrl("https://ac.namu.la/a/b.png?x=1&type=list"))
        assertNull(ArcaParser.normalizeMediaUrl("https://evil.example/a.png"))
        assertNull(ArcaParser.normalizeMediaUrl("https://namu.la.evil.example/a.png"))
    }

    @Test
    /** 클라우드플레어 확인 페이지 감지 */
    fun detectsCloudflareChallenge() {
        assertTrue(CloudflareDetector.isChallenge(403, null, res("cloudflare.html")))
        assertTrue(CloudflareDetector.isChallenge(200, "challenge", ""))
        assertFalse(CloudflareDetector.isChallenge(200, null, res("article_basic.html")))
        assertFalse(CloudflareDetector.isChallenge(404, null, "not found"))
    }
}
