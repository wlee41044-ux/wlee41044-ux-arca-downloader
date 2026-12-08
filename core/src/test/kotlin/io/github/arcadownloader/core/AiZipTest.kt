package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiZipTest {
    @Test
    fun names() {
        assertEquals("p001.jpg", AiZip.pageName(1, "abc.JPG"))
        assertEquals("p012.webp", AiZip.pageName(12, "x.webp"))
        assertEquals("p003.jpg", AiZip.pageName(3, "noext"))
        assertEquals(12, AiZip.pageNo("p012.png"))
        assertEquals(12, AiZip.pageNo("out/p012_ko.jpg"))
        assertEquals(7, AiZip.pageNo("translated_p7.webp"))
        assertEquals(5, AiZip.pageNo("5.png"))
        assertNull(AiZip.pageNo("cover.png"))
        assertTrue(AiZip.isImage("a/b.PNG"))
        assertFalse(AiZip.isImage("translation.txt"))
    }

    @Test
    fun chunks() {
        assertEquals(listOf(0 until 26), AiZip.chunks(26, 0))
        assertEquals(listOf(0 until 10, 10 until 20, 20 until 26), AiZip.chunks(26, 10))
        assertEquals(listOf(0 until 5), AiZip.chunks(5, 10))
        assertTrue(AiZip.chunks(0, 10).isEmpty())
    }

    @Test
    fun manifestRoundTrip() {
        val m = AiZip.parseManifest(AiZip.manifest(42, "제목", mapOf("p001.jpg" to 7L, "p002.png" to 9L)))!!
        assertEquals(42, m.archiveId)
        assertEquals("제목", m.title)
        assertEquals(mapOf(1 to 7L, 2 to 9L), m.pages)
        assertNull(AiZip.parseManifest("nope"))
    }

    @Test
    fun promptAndZipName() {
        val p = AiZip.prompt("책", 10, 11, 20, 2, 3)
        assertTrue(p.contains("p011 ~ p020"))
        assertTrue(p.contains("2번째"))
        assertTrue(p.contains("효과음"))
        assertFalse(p.contains("%03d"))
        assertEquals("a b_번역용_2of3.zip", AiZip.zipName("a/b", 2, 3))
        assertEquals("book_번역용.zip", AiZip.zipName("  ", 1, 1))
    }
}
