package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoThumbTest {
    @Test
    fun picksAThirdIn() {
        assertEquals(listOf(30_000L, 50_000L, 15_000L, 0L), VideoThumb.candidates(100_000))
        assertEquals(listOf(750L, 0L), VideoThumb.candidates(1_500))
        assertEquals(listOf(0L), VideoThumb.candidates(0))
        // 3초짜리: 1초 아래로는 안 내려감, 끝 0.5초 피함
        assertEquals(listOf(1_000L, 1_500L, 0L), VideoThumb.candidates(3_000))
    }

    @Test
    fun blank() {
        assertTrue(VideoThumb.isBlank(3.0))
        assertTrue(VideoThumb.isBlank(250.0))
        assertFalse(VideoThumb.isBlank(90.0))
    }
}
