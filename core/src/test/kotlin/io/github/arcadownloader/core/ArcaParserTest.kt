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
    /** 웹 글 페이지도 앱 API 처럼: 원본 확장자(data-orig) 먼저, 바깥 사진·이모티콘·중복 제외 */
    fun pageFilesLikeApi() {
        val (title, files) = ArcaParser.parseFiles(res("article_basic.html"), "https://arca.live/b/photo/123")
        assertEquals("오늘 찍은 사진 모음", title)
        assertEquals(
            listOf("aaaa1111.jpg", "bbbb2222.png", "cccc3333.gif", "dddd4444.webp"),
            files.map { it.url.substringBefore('?').substringAfterLast('/') },
        )
        assertEquals("https://ac-p1.namu.la/20241201sac/aaaa1111.jpg?type=orig&expires=1733100000&key=K1", files[0].url)
        assertTrue(files[2].fallbacks.single().contains("cccc3333.mp4"))
        // video 안의 source 처럼 API 방식으로 덜 찾는 모양이면 예전 방식으로
        assertEquals(2, ArcaParser.parseFiles(res("article_no_og.html")).second.size)
    }

    @Test
    /** 나라 때문에 막힌 글 알아보기 (본문에 같은 말이 있는 평범한 글은 아님) */
    fun regionBlocked() {
        assertTrue(ArcaParser.isRegionBlocked(451, ""))
        assertTrue(ArcaParser.isRegionBlocked(403, "{\"message\":\"이 콘텐츠는 해당 국가에서 이용할 수 없습니다.\"}"))
        assertTrue(ArcaParser.isRegionBlocked(200, "<body><p>이 콘텐츠는 해당 국가에서 이용할 수 없습니다</p></body>"))
        assertFalse(ArcaParser.isRegionBlocked(200, "<div class=\"fr-view article-content\">이 콘텐츠는 해당 국가에서 이용할 수 없습니다 뜨는 사람?</div>"))
        assertFalse(ArcaParser.isRegionBlocked(404, "없는 글"))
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
