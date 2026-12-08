package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PageImagesTest {
    @Test
    fun generic() {
        val html = """<html><head><meta property="og:image" content="https://x.com/og.jpg"></head><body>
            <header><img src="/top.png"></header>
            <img src="/a.jpg"><img data-src="b.webp?w=1" src="data:image/gif;base64,AA">
            <img src="/site-logo.png"><img src="/c.gif" width="20">
            <img srcset="/d-small.jpg 300w, /d-big.jpg 1200w" src="/d-small.jpg">
            <img src="/a.jpg?again=1"><img src="/v.mp4"><img src="/i.svg"></body></html>"""
        assertEquals(
            listOf("https://x.com/og.jpg", "https://x.com/a.jpg", "https://x.com/p/b.webp?w=1", "https://x.com/d-big.jpg"),
            PageImages.extract(html, "https://x.com/p/page.html"),
        )
    }

    @Test
    fun arca() {
        val html = """<div class="article-body"><img src="//ac.namu.la/20240101/abc.png?type=orig"><img class="arca-emoticon" src="//ac.namu.la/e.png"></div>"""
        assertEquals(listOf("https://ac.namu.la/20240101/abc.png?type=orig"), PageImages.extract(html, "https://arca.live/b/x/1"))
    }
}
