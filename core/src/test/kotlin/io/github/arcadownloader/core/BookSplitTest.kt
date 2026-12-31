package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookSplitTest {
    @Test fun ranges() {
        assertEquals(listOf(1..10, 11..23), BookSplit.ranges(23, listOf(11)))
        assertEquals(listOf(1..23), BookSplit.ranges(23, emptyList()))
        assertEquals(listOf(1..4, 5..9, 10..10), BookSplit.ranges(10, listOf(10, 5, 5, 1, 99)))
    }

    @Test fun every() {
        assertEquals(listOf(11, 21), BookSplit.every(23, 10))
        assertEquals(emptyList<Int>(), BookSplit.every(10, 10))
    }

    @Test fun parse() {
        assertEquals(listOf(11), BookSplit.parse("1~10, 11~23", 23))
        assertEquals(listOf(11), BookSplit.parse("1-10 11-23", 23))
        assertEquals(listOf(11, 24), BookSplit.parse("11, 24쪽", 30))
        assertNull(BookSplit.parse("1~40", 23))
        assertNull(BookSplit.parse("abc", 23))
        assertNull(BookSplit.parse("", 23))
    }

    @Test fun title() {
        assertEquals("고양이 (2)", BookSplit.title("고양이", 2))
        assertEquals("고양이 (3)", BookSplit.title("고양이 (1)", 3))
    }
}
