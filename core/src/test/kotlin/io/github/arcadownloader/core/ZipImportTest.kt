package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZipImportTest {
    @Test
    fun keepsOnlyMedia() {
        assertTrue(ZipImport.keep("a/01.jpg", false))
        assertTrue(ZipImport.keep("clip.MP4", false))
        assertFalse(ZipImport.keep("a/", true))
        assertFalse(ZipImport.keep("__MACOSX/a/._01.jpg", false))
        assertFalse(ZipImport.keep("a/.DS_Store", false))
        assertFalse(ZipImport.keep("readme.txt", false))
        assertFalse(ZipImport.keep("inner.zip", false))
    }

    @Test
    fun naturalOrder() {
        val sorted = listOf("10.jpg", "2.jpg", "1.jpg", "b/1.jpg", "a/10.png", "a/9.png", "001.jpg").sortedWith(ZipImport.order)
        assertEquals(listOf("001.jpg", "1.jpg", "2.jpg", "10.jpg", "a/9.png", "a/10.png", "b/1.jpg"), sorted)
    }

    @Test
    fun detectsZip() {
        assertTrue(ZipImport.isZip("만화.ZIP", null))
        assertTrue(ZipImport.isZip(null, "application/zip"))
        assertFalse(ZipImport.isZip("a.jpg", "image/jpeg"))
        assertEquals("03.jpg", ZipImport.baseName("폴더\\03.jpg"))
    }
}
