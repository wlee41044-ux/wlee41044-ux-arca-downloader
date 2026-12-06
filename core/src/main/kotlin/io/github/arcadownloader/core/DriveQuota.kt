package io.github.arcadownloader.core

/** 드라이브 용량 판단 */
object DriveQuota {
    const val MB = 1024L * 1024L

    /** 남은 공간이 이번 글 크기 + 여유분 이상인가 (전체 용량이 없으면 무제한) */
    fun hasRoom(usage: Long, limit: Long?, needBytes: Long, marginBytes: Long): Boolean =
        limit == null || limit - usage >= needBytes + marginBytes

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * MB -> String.format(java.util.Locale.US, "%.1fGB", bytes / 1024.0 / MB)
        bytes >= MB -> String.format(java.util.Locale.US, "%.1fMB", bytes.toDouble() / MB)
        else -> "${bytes / 1024}KB"
    }
}
