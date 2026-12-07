package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadNameTest {
    @Test
    fun keepsOrderAndName() {
        assertEquals("001_IMG_0001.jpg", FileNames.uploadName(1, 3, "IMG_0001.jpg", "jpg"))
        assertEquals("012_clip.mp4", FileNames.uploadName(12, 40, "clip.mp4", null))
        assertEquals("0005_a.png", FileNames.uploadName(5, 1200, "a.png", "png"))
    }

    @Test
    fun addsExtensionAndCleans() {
        assertEquals("002_photo.webp", FileNames.uploadName(2, 2, "photo", "webp"))
        assertEquals("003.jpg", FileNames.uploadName(3, 3, null, "jpg"))
        assertEquals("001_a_b.jpg", FileNames.uploadName(1, 1, "a/b.jpg", "jpg"))
        // 이름 순으로 정렬하면 고른 순서
        val names = (1..12).map { FileNames.uploadName(it, 12, "z$it.jpg", "jpg") }
        assertTrue(names == names.sorted())
    }

    @Test
    fun uploadUrl() {
        assertTrue(UrlExtractor.isUpload("upload:123"))
        assertEquals("직접 올림", UrlExtractor.channelOf("upload:123"))
        assertTrue(UrlExtractor.isUpload("upload:site:abc"))
        assertEquals("사이트", UrlExtractor.channelOf("upload:site:abc"))
        assertEquals("제목\n(1/2)", Telegram.caption("제목", "upload:1", 1, 2))
    }
}
