package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeraBoxTest {
    @Test
    fun surlFromLinks() {
        assertEquals("AbC_d-1", TeraBox.surl("https://terabox.com/s/1AbC_d-1"))
        assertEquals("AbC", TeraBox.surl("https://www.1024terabox.com/s/1AbC"))
        assertEquals("AbC", TeraBox.surl("https://teraboxapp.com/sharing/link?surl=AbC"))
        assertEquals("AbC", TeraBox.surl("https://www.terabox.app/wap/share/filelist?surl=AbC"))
        assertEquals("AbC", TeraBox.surl("https://terasharelink.com/s/1AbC"))
        assertNull(TeraBox.surl("https://example.com/s/1AbC"))
        assertNull(TeraBox.surl("https://terabox.com/main"))
    }

    @Test
    fun folderUrls() {
        val u = TeraBox.shareUrl("AbC", "/사진 들/하위")
        assertEquals("AbC", TeraBox.surl(u))
        assertEquals("/사진 들/하위", TeraBox.dir(u))
        assertEquals("하위", TeraBox.folderName("/사진 들/하위"))
        assertNull(TeraBox.dir(TeraBox.shareUrl("AbC")))
        assertEquals(u, UrlExtractor.normalize(u))
        assertEquals("https://www.terabox.com/s/1AbC", UrlExtractor.normalize("https://1024terabox.com/sharing/link?surl=AbC&from=x"))
    }

    @Test
    fun tokensFromSharePage() {
        val html = """<script>var templateData = {"jsToken":"x"};eval(decodeURIComponent(`%28function%28%29%7Bwindow.jsToken%20%3D%20a%7D%3Bfn%28%22ABCDEF0123%22%29`));</script>
            <a href="/x?dp-logid=98765abc&foo=1">"""
        val t = TeraBox.parseTokens(html)
        assertEquals("ABCDEF0123", t.jsToken)
        assertEquals("98765abc", t.logId)
    }

    @Test
    fun listUrlRootAndDir() {
        val t = TeraTokens("JS", "LOG")
        val root = TeraBox.listUrl("AbC", t)
        assertTrue(root.startsWith("https://www.terabox.com/share/list?app_id=250528"))
        assertTrue(root.contains("&jsToken=JS&dp-logid=LOG&") && root.endsWith("&shorturl=AbC&root=1"))
        assertTrue(TeraBox.listUrl("AbC", t, dir = "/사진 들").endsWith("&shorturl=AbC&dir=%2F%EC%82%AC%EC%A7%84+%EB%93%A4"))
    }

    @Test
    fun parseListEntries() {
        val body = javaClass.classLoader!!.getResource("terabox_list.json")!!.readText()
        val page = TeraBox.parseList(body)
        assertEquals(0, page.errno)
        assertEquals(2, page.entries.size)
        assertEquals(TeraEntry("영상.mp4", "/영상.mp4", false, 123456, "https://d.terabox.com/file/abc?fid=111"), page.entries[0])
        assertTrue(page.entries[1].isDir)
        assertNull(page.entries[1].dlink)
        assertEquals(9019, TeraBox.parseList("""{"errno":9019}""").errno)
    }

    @Test
    fun titlesAndNames() {
        val f = TeraEntry("영상.mp4", null, false, 1, null)
        val d = TeraEntry("폴더", null, true, 0, null)
        assertEquals("영상", TeraBox.title(listOf(f), "x"))
        assertEquals("폴더", TeraBox.title(listOf(d), "x"))
        assertEquals("영상 외 1개", TeraBox.title(listOf(f, d), "x"))
        assertEquals(listOf("a.mp4", "b.mp4", "a (2).mp4", "A (3).mp4"), TeraBox.uniqueNames(listOf("a.mp4", "b.mp4", "a.mp4", "A.mp4")))
    }

    @Test
    fun sourceDetectionAndNormalize() {
        val text = "트윗 https://twitter.com/u/status/55?s=20 테라 https://1024terabox.com/s/1Zz 아카 https://arca.live/b/ch/77 기타 https://naver.com"
        assertEquals(
            listOf("https://x.com/i/status/55", "https://www.terabox.com/s/1Zz", "https://arca.live/b/ch/77"),
            UrlExtractor.extractUrls(text),
        )
        assertEquals("트위터", UrlExtractor.channelOf("https://x.com/i/status/55"))
        assertEquals("ch", UrlExtractor.channelOf("https://arca.live/b/ch/77"))
        assertEquals(Source.TERABOX, UrlExtractor.sourceOf("https://www.terabox.com/s/1Zz"))
    }
}
