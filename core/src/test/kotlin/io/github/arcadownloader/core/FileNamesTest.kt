package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class FileNamesTest {
    @Test
    /** 금지 문자는 밑줄로 */
    fun forbiddenCharsBecomeUnderscore() {
        assertEquals("a_b_c_d_e_f_g_h_i_j", FileNames.sanitize("a/b\\c:d*e?f\"g<h>i|j"))
    }

    @Test
    /** 80자로 자른다 (이모지도 안 깨지게) */
    fun truncatesTo80CodePoints() {
        val long = "가".repeat(79) + "😀😀😀"
        val s = FileNames.sanitize(long)!!
        assertEquals(80, s.codePointCount(0, s.length))
        assertEquals("가".repeat(79) + "😀", s)
    }

    @Test
    /** 빈 제목이면 날짜_시간 */
    fun blankTitleUsesTimestamp() {
        assertNull(FileNames.sanitize("   "))
        val cal = Calendar.getInstance().apply { set(2024, Calendar.DECEMBER, 1, 9, 5, 7) }
        assertEquals("20241201_090507", FileNames.albumName(null, cal.time))
        assertEquals("20241201_090507", FileNames.albumName(" .. ", cal.time))
    }

    @Test
    /** 파일 이름은 순서번호와 원래 확장자 */
    fun fileNameIsIndexAndOriginalExtension() {
        assertEquals("001.jpg", FileNames.fileName(1, 37, "https://ac.namu.la/x/a.jpeg?type=orig"))
        assertEquals("012.png", FileNames.fileName(12, 37, "https://ac.namu.la/x/a.PNG?type=orig"))
        assertEquals("013.mp4", FileNames.fileName(13, 37, "https://ac.namu.la/x/a.mp4?k=1&type=orig"))
        assertEquals("014.jpg", FileNames.fileName(14, 37, "https://ac.namu.la/x/noext?type=orig"))
        assertEquals("0007.gif", FileNames.fileName(7, 1200, "https://ac.namu.la/x/a.gif"))
    }

    @Test
    /** 공유 텍스트에서 게시글 주소 추출 */
    fun extractsPostUrlFromSharedText() {
        val text = "이거 봐 https://arca.live/b/genshin/123456789?p=1#c_1 그리고 https://google.com 그리고 https://arca.live/b/genshin/123456789?p=1."
        assertEquals(listOf("https://arca.live/b/genshin/123456789?p=1"), UrlExtractor.extractArcaUrls(text))
        assertEquals(emptyList<String>(), UrlExtractor.extractArcaUrls("https://arca.live/b/genshin"))
    }

    @Test
    fun `갤러리로 보내는 이름`() {
        assertEquals("나의 책", FileNames.exportAlbum("나의 책", translated = false))
        assertEquals("나의 책_ 1화 (번역)", FileNames.exportAlbum("나의 책: 1화", translated = true))
        assertEquals("003.jpg", FileNames.asJpg("003.png"))
        assertEquals("003.JPG", FileNames.asJpg("003.JPG"))
        assertEquals("표지.v2.jpg", FileNames.asJpg("표지.v2.webp"))
        assertEquals("표지.jpg", FileNames.asJpg("표지"))
    }
}
