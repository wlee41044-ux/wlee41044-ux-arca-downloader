package io.github.arcadownloader.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * 웹 페이지 주소를 공유받았을 때 그 페이지의 사진 주소들 (짤 스티커북에서 여러 장 골라 붙이기용).
 * 아카라이브 글이면 본문 사진(원본 화질, 아카콘 제외), 아니면 og:image + 본문 <img>.
 */
object PageImages {
    private val SRC_ATTRS = listOf("data-original", "data-src", "data-lazy-src", "src")
    private val SKIP_NAME = Regex("""(?i)(logo|icon|sprite|avatar|profile|emoji|emoticon|favicon|badge|banner|button|blank|spacer|loading|pixel)""")
    private val VIDEO_EXT = setOf("mp4", "webm", "mov", "m4v", "mkv")

    fun extract(html: String, pageUrl: String): List<String> {
        val doc = Jsoup.parse(html, pageUrl)
        val host = runCatching { java.net.URI(pageUrl).host?.lowercase() }.getOrNull().orEmpty()
        if (host == "arca.live" || host.endsWith(".arca.live")) {
            val arca = ArcaParser.parseImages(doc).filterNot { isVideo(it) }
            if (arca.isNotEmpty()) return arca
        }
        val out = LinkedHashMap<String, String>()
        fun add(raw: String?) {
            val u = raw?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return
            val path = u.substringBefore('?').substringBefore('#')
            val name = path.substringAfterLast('/')
            if (name.endsWith(".svg", true) || isVideo(u) || SKIP_NAME.containsMatchIn(name)) return
            out.putIfAbsent(path, u)
        }
        for (m in doc.select("meta[property=og:image], meta[name=twitter:image]")) add(m.absUrl("content"))
        for (img in doc.select("img")) {
            if (tooSmall(img)) continue
            if (img.closest("header, nav, footer") != null) continue
            val srcset = img.attr("srcset").ifBlank { img.attr("data-srcset") }
            val best = srcset.split(',').map { it.trim().substringBefore(' ') }.lastOrNull { it.isNotBlank() }
            val raw = SRC_ATTRS.firstNotNullOfOrNull { a -> img.attr(a).takeIf { it.isNotBlank() && !it.startsWith("data:") }?.let { a } }
            val url = best?.let { resolve(img, it) } ?: raw?.let { img.absUrl(it) }
            add(url)
        }
        return out.values.toList()
    }

    private fun resolve(el: Element, rel: String): String = runCatching { java.net.URI(el.baseUri()).resolve(rel.replace(" ", "%20")).toString() }.getOrDefault(rel)

    private fun tooSmall(img: Element): Boolean {
        val w = img.attr("width").toIntOrNull()
        val h = img.attr("height").toIntOrNull()
        return (w != null && w < 80) || (h != null && h < 80)
    }

    private fun isVideo(url: String) = url.substringBefore('?').substringAfterLast('.', "").lowercase() in VIDEO_EXT
}
