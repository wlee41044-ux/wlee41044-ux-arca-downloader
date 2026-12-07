package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookPagesTest {
    @Test
    fun spreadShowsThePage() {
        for (i in 0 until 50) {
            val s = BookPages.spreadOf(i)
            assertTrue("$i → $s", BookPages.left(s) == i || BookPages.right(s) == i)
            assertTrue(s <= BookPages.lastSpread(50))
        }
        assertEquals(1, BookPages.spreadOf(0))
        assertEquals(2, BookPages.spreadOf(1))
        assertEquals(2, BookPages.spreadOf(2))
    }
}
