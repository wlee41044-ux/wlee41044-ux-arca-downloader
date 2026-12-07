package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteLinksTest {
    @Test
    fun findsFirstUrl() {
        assertEquals("https://example.com/file/123", SiteLinks.first("여기 https://example.com/file/123. 받아줘"))
        assertEquals("http://a.example.org/x?y=1", SiteLinks.first("(http://a.example.org/x?y=1)"))
        assertNull(SiteLinks.first("링크 없음"))
    }

    @Test
    fun labels() {
        assertTrue(SiteLinks.isDownloadLabel("다운로드"))
        assertTrue(SiteLinks.isDownloadLabel("DOWNLOAD"))
        assertTrue(SiteLinks.isDownloadLabel("Free Download"))
        assertFalse(SiteLinks.isDownloadLabel("업로드"))
        assertTrue(SiteLinks.rank("Download") < SiteLinks.rank("Download (12MB)"))
        assertTrue(SiteLinks.rank("다운로드 (12MB)") < SiteLinks.rank("고속 다운로드"))
    }

    @Test
    fun allLinks() {
        assertEquals(
            listOf("https://a.example.com/x", "http://b.example.org/y?z=1"),
            SiteLinks.all("하나 https://a.example.com/x, 둘 http://b.example.org/y?z=1 또 https://a.example.com/x."),
        )
        assertEquals(emptyList<String>(), SiteLinks.all("주소 없음"))
    }
}
