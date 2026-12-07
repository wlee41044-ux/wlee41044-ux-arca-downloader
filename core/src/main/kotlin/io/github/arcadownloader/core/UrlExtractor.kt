package io.github.arcadownloader.core

/** 받을 수 있는 사이트 */
enum class Source(val label: String) {
    ARCA("아카라이브"),
    TWITTER("트위터"),
    TERABOX("테라박스"),
}

/** 공유받은 텍스트에서 받을 수 있는 주소(아카라이브 글, 트윗, 테라박스 공유) 뽑기. */
object UrlExtractor {
    private val URL = Regex("""https?://[^\s<>"'()\[\]{}]+""", RegexOption.IGNORE_CASE)

    /** 지원하는 모든 사이트 주소 */
    fun extractUrls(text: String?): List<String> = candidates(text).filter { sourceOf(it) != null }.map(::normalize).distinct()

    fun extractArcaUrls(text: String?): List<String> = candidates(text).filter { isArcaPost(it) }.distinct()

    private fun candidates(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        return URL.findAll(text)
            .map { it.value.trimEnd('.', ',', '!', '?', ';', ':') }
            .map { it.substringBefore('#') }
            .toList()
    }

    fun sourceOf(url: String): Source? = when {
        isArcaPost(url) -> Source.ARCA
        Twitter.tweetId(url) != null -> Source.TWITTER
        TeraBox.surl(url) != null -> Source.TERABOX
        else -> null
    }

    /** 같은 글을 여러 번 넣지 않게 주소 정리 (트윗은 x.com/i/status/<번호>, 테라박스는 공유 코드 기준) */
    fun normalize(url: String): String = when (sourceOf(url)) {
        Source.TWITTER -> "https://x.com/i/status/${Twitter.tweetId(url)}"
        Source.TERABOX -> TeraBox.shareUrl(TeraBox.surl(url)!!, TeraBox.dir(url))
        else -> url
    }

    /** 보관함 "채널" 칸: 아카라이브는 채널 이름, 다른 사이트는 사이트 이름 */
    /** 폰에서 직접 골라 올린 글의 주소 (원본 글이 없음): "upload:<시각>" */
    const val UPLOAD_PREFIX = "upload:"
    const val UPLOAD_CHANNEL = "직접 올림"
    fun isUpload(url: String) = url.startsWith(UPLOAD_PREFIX)

    /** 다른 사이트에서 [다운로드] 를 눌러 받은 글: "upload:site:<토큰>" (직접 올리기처럼 원본에서 다시 받을 수 없음) */
    const val SITE_PREFIX = "upload:site:"
    const val SITE_CHANNEL = "사이트"
    fun isSite(url: String) = url.startsWith(SITE_PREFIX)

    fun channelOf(url: String): String? = if (isSite(url)) SITE_CHANNEL else if (isUpload(url)) UPLOAD_CHANNEL else when (sourceOf(url)) {
        Source.ARCA -> ArcaApi.parsePostUrl(url)?.channel
        Source.TWITTER -> Source.TWITTER.label
        Source.TERABOX -> Source.TERABOX.label
        null -> null
    }

    fun isArcaPost(url: String): Boolean {
        val m = Regex("""^https?://([a-z0-9.-]+)(/.*)?$""", RegexOption.IGNORE_CASE).find(url) ?: return false
        val host = m.groupValues[1].lowercase()
        val path = m.groupValues[2]
        val hostOk = host == "arca.live" || host.endsWith(".arca.live")
        return hostOk && Regex("""^/b/[^/]+/\d+""").containsMatchIn(path)
    }
}
