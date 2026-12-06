package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveQuotaTest {
    private val gb = 1024 * DriveQuota.MB

    @Test
    fun needsPostSizePlusMargin() {
        // 15GB 중 14.4GB 사용 → 남은 600MB. 이번 글 50MB + 여유 500MB = 550MB → 가능
        val usage = 15 * gb - 600 * DriveQuota.MB
        assertTrue(DriveQuota.hasRoom(usage, 15 * gb, 50 * DriveQuota.MB, 500 * DriveQuota.MB))
        // 이번 글 150MB → 650MB 필요 → 다음 계정으로
        assertFalse(DriveQuota.hasRoom(usage, 15 * gb, 150 * DriveQuota.MB, 500 * DriveQuota.MB))
    }

    @Test
    fun unlimitedAlwaysHasRoom() {
        assertTrue(DriveQuota.hasRoom(100 * gb, null, 10 * gb, 500 * DriveQuota.MB))
    }

    @Test
    fun formats() {
        assertEquals("1.5GB", DriveQuota.formatBytes(gb + gb / 2))
        assertEquals("500.0MB", DriveQuota.formatBytes(500 * DriveQuota.MB))
        assertEquals("2KB", DriveQuota.formatBytes(2048))
    }
}
