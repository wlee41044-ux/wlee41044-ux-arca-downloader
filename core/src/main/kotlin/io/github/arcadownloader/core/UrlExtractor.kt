package io.github.arcadownloader.core

/** 공유받은 텍스트에서 아카라이브 게시글 주소 뽑기. */
object UrlExtractor {
    private val URL = Regex("""https?://[^\s<>"'()\[\]{}]+""", RegexOption.IGNORE_CASE)

    fun extractArcaUrls(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return URL.findAll(text)
            .map { it.value.trimEnd('.', ',', '!', '?', ';', ':') }
            .map { it.substringBefore('#') }
            .filter { isArcaPost(it) }
            .distinct()
            .toList()
    }

    fun isArcaPost(url: String): Boolean {
        val m = Regex("""^https?://([a-z0-9.-]+)(/.*)?$""", RegexOption.IGNORE_CASE).find(url) ?: return false
        val host = m.groupValues[1].lowercase()
        val path = m.groupValues[2]
        val hostOk = host == "arca.live" || host.endsWith(".arca.live")
        return hostOk && Regex("""^/b/[^/]+/\d+""").containsMatchIn(path)
    }
}
