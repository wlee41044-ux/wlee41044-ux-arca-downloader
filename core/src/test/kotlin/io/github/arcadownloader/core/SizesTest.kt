package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SizesTest {
    @Test
    fun formats() {
        assertEquals("0B", Sizes.human(0))
        assertEquals("0B", Sizes.human(-5))
        assertEquals("1023B", Sizes.human(1023))
        assertEquals("2KB", Sizes.human(2048))
        assertEquals("1.5MB", Sizes.human(1024L * 1024 * 3 / 2))
        assertEquals("2.25GB", Sizes.human(1024L * 1024 * 1024 * 9 / 4))
        assertEquals("1.00TB", Sizes.human(1024L * 1024 * 1024 * 1024))
    }
}
