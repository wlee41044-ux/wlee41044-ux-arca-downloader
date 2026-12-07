package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerBookTest {
    @Test
    fun pagesAlwaysLeaveRoomForNext() {
        assertEquals(1, StickerBook.pages(0))
        assertEquals(1, StickerBook.pages(11))
        assertEquals(2, StickerBook.pages(12))
        assertEquals(2, StickerBook.pages(23))
        assertEquals(3, StickerBook.pages(24))
        assertEquals(0, StickerBook.pageOf(11))
        assertEquals(1, StickerBook.pageOf(12))
    }

    @Test
    fun namesSortInOrder() {
        val a = StickerBook.fileName(1_700_000_000_000, 2, "PNG")
        val b = StickerBook.fileName(1_700_000_000_000, 10, "gif")
        val c = StickerBook.fileName(1_700_000_000_001, 0, null)
        assertEquals("1700000000000_002.png", a)
        assertEquals("1700000000001_000.jpg", c)
        assertEquals(listOf(a, b, c), listOf(c, b, a).sorted())
    }

    @Test
    fun tiltIsSmall() {
        for (n in listOf("a", "b", "1700000000000_002.png", "")) {
            val t = StickerBook.tilt(n)
            assertTrue(t in -4f..4f)
            assertEquals(t, StickerBook.tilt(n))
        }
    }
}
