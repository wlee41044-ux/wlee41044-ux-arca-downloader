package io.github.arcadownloader.core

import java.util.Locale

/** 용량 글씨 (1024 단위). 보관함 총 저장 용량 표시 등 */
object Sizes {
    fun human(bytes: Long): String {
        val b = bytes.coerceAtLeast(0)
        val kb = 1024.0
        return when {
            b < 1024 -> "${b}B"
            b < 1024 * 1024 -> String.format(Locale.US, "%.0fKB", b / kb)
            b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1fMB", b / kb / kb)
            b < 1024L * 1024 * 1024 * 1024 -> String.format(Locale.US, "%.2fGB", b / kb / kb / kb)
            else -> String.format(Locale.US, "%.2fTB", b / kb / kb / kb / kb)
        }
    }
}
