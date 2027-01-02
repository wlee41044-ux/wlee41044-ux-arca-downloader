package io.github.arcadownloader.core

import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FileNames {
    const val MAX_TITLE_LENGTH = 80
    private val FORBIDDEN = Regex("""[/\\:*?"<>|]""")
    private val CONTROL = Regex("""[\u0000-\u001F\u007F]""")
    private val KNOWN_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "mp4", "webm", "mov")

    /**
     * 폴더 이름으로 쓸 수 있게 정리: 금지 문자 / \ : * ? " < > | 는 _ 로, 80자로 자르기.
     * 쓸 수 있는 글자가 없으면 null.
     */
    fun sanitize(name: String?, maxLength: Int = MAX_TITLE_LENGTH): String? {
        if (name == null) return null
        var s = name.replace(FORBIDDEN, "_").replace(CONTROL, " ")
        s = s.replace(Regex("\\s+"), " ").trim()
        s = truncateCodePoints(s, maxLength)
        // 앞뒤 공백, 끝의 마침표는 일부 파일 시스템에서 문제가 됨
        s = s.trim().trimEnd('.').trim().trimStart('.')
        return s.ifBlank { null }
    }

    /** 제목으로 앨범(폴더) 이름 만들기. 제목이 없으면 날짜_시간. */
    fun albumName(title: String?, now: Date = Date()): String =
        sanitize(title) ?: timestampName(now)

    fun timestampName(now: Date = Date()): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)

    /** 보관함 책을 갤러리로 보낼 때의 앨범. 번역본은 원본 앨범과 섞이거나 덮어쓰지 않게 따로 */
    fun exportAlbum(title: String?, translated: Boolean, now: Date = Date()): String =
        albumName(title, now).let { if (translated) "$it (번역)" else it }

    /** 번역본·워터마크를 지운 그림은 늘 JPG 라 이름도 맞춤: 003.png → 003.jpg */
    fun asJpg(name: String): String = when {
        name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg") -> name
        name.contains('.') -> name.substringBeforeLast('.') + ".jpg"
        else -> "$name.jpg"
    }

    /** 게시글 순서대로 001.jpg, 002.png ... (전체가 1000장 이상이면 자릿수 늘림). */
    fun fileName(index: Int, total: Int, url: String): String {
        val width = maxOf(3, total.toString().length)
        return index.toString().padStart(width, '0') + "." + extension(url)
    }

    /**
     * 직접 올리기로 고른 파일 이름: 고른 순서가 지켜지게 "001_원래이름.확장자".
     * 원래 이름에 확장자가 없으면 [mimeExt](예: "jpg") 를 붙임.
     */
    fun uploadName(index: Int, total: Int, displayName: String?, mimeExt: String?): String {
        val width = maxOf(3, total.toString().length)
        val prefix = index.toString().padStart(width, '0')
        val clean = sanitize(displayName, 100)
        val hasExt = clean != null && clean.contains('.') && clean.substringAfterLast('.').length in 1..5
        val ext = mimeExt?.lowercase()?.takeIf { it.isNotBlank() }
        return when {
            clean == null -> prefix + (ext?.let { ".$it" } ?: "")
            hasExt || ext == null -> "${prefix}_$clean"
            else -> "${prefix}_$clean.$ext"
        }
    }

    /** 원래 주소의 확장자 (모르면 jpg). */
    fun extension(url: String): String {
        val path = try { URI(url).path } catch (_: Exception) { url.substringBefore('?') } ?: return "jpg"
        val last = path.substringAfterLast('/')
        if (!last.contains('.')) return "jpg"
        val ext = last.substringAfterLast('.').lowercase()
        return if (ext in KNOWN_EXT) (if (ext == "jpeg") "jpg" else ext) else "jpg"
    }

    fun mimeType(fileName: String): String = when (fileName.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "avif" -> "image/avif"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "m4v" -> "video/x-m4v"
        "avi" -> "video/x-msvideo"
        "ts" -> "video/mp2t"
        "3gp" -> "video/3gpp"
        "jpg", "jpeg" -> "image/jpeg"
        "heic" -> "image/heic"
        else -> if (fileName.contains('.')) "application/octet-stream" else "image/jpeg"
    }

    fun isImage(fileName: String): Boolean = mimeType(fileName).startsWith("image/")

    fun isVideo(fileName: String): Boolean = mimeType(fileName).startsWith("video/")

    private fun truncateCodePoints(s: String, max: Int): String {
        if (s.codePointCount(0, s.length) <= max) return s
        val end = s.offsetByCodePoints(0, max)
        return s.substring(0, end)
    }
}
