package io.github.arcadownloader.core

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/** 게시글 분석 결과. */
data class ParsedPost(
    /** 게시글 제목. 못 찾으면 null. */
    val title: String?,
    /** 원본 화질(type=orig) 이미지/영상 주소, 게시글 순서대로, 중복 제거됨. */
    val images: List<String>,
)

/**
 * 아카라이브 게시글 HTML 파서.
 *
 * 사이트 구조가 바뀌어도 최대한 버티도록 셀렉터를 여러 개 두고 순서대로 시도한다.
 */
object ArcaParser {

    /** 제목 셀렉터 (og:title 다음에 순서대로 시도). */
    val TITLE_SELECTORS = listOf(
        ".article-head .title",
        ".article-wrapper .title",
        ".article-title",
        "h1.title",
    )

    /** 본문 영역 셀렉터 (순서대로 시도, 이미지를 찾은 첫 셀렉터 사용). */
    val BODY_SELECTORS = listOf(
        ".article-body",
        ".fr-view",
        ".article-content",
    )

    /** 아카라이브 이모티콘(아카콘)은 게시글 이미지가 아니므로 제외. */
    private const val EMOTICON_SELECTOR = ".arca-emoticon, .emoticon, .emoticon-wrapper *"

    /** 원본 주소가 들어있을 수 있는 속성들 (앞쪽 우선). */
    private val SRC_ATTRS = listOf("src", "data-src", "data-original")

    /** 채널 이름 접미사: "제목 - 원신 채널" → "제목" */
    private val CHANNEL_SUFFIX = Regex("""\s+-\s+[^-]{1,40}\s채널$""")

    fun parse(html: String, pageUrl: String = "https://arca.live/"): ParsedPost {
        val doc = Jsoup.parse(html, pageUrl)
        return ParsedPost(title = parseTitle(doc), images = parseImages(doc))
    }

    fun parseTitle(doc: Document): String? {
        val og = doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?.let { cleanTitle(it) }
            ?.replace(CHANNEL_SUFFIX, "")
            ?.trim()
        if (!og.isNullOrBlank()) return og

        for (selector in TITLE_SELECTORS) {
            val el = doc.selectFirst(selector) ?: continue
            val copy = el.clone()
            // 말머리 배지 등은 제목이 아님
            copy.select(".badge, .category-badge, .badges, .title-badge").remove()
            val text = cleanTitle(copy.text())
            if (text.isNotBlank()) return text
        }
        return null
    }

    fun parseImages(doc: Document): List<String> {
        for (selector in BODY_SELECTORS) {
            val bodies = doc.select(selector)
            if (bodies.isEmpty()) continue
            val urls = collectFrom(bodies)
            if (urls.isNotEmpty()) return urls
        }
        return emptyList()
    }

    private fun collectFrom(bodies: List<Element>): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (body in bodies) {
            val emoticons = body.select(EMOTICON_SELECTOR).toSet()
            for (el in body.select("img, video, video > source")) {
                if (el in emoticons) continue
                if (el.tagName() == "source" && el.parent() in emoticons) continue
                for (attr in SRC_ATTRS) {
                    val raw = el.attr(attr)
                    if (raw.isBlank()) continue
                    val url = normalizeMediaUrl(raw) ?: continue
                    val key = dedupeKey(url)
                    if (key !in seen) seen[key] = url
                    break
                }
            }
        }
        return seen.values.toList()
    }

    private fun cleanTitle(s: String): String =
        s.replace(' ', ' ').replace(Regex("\\s+"), " ").trim()

    /**
     * 이미지 서버 주소로 정규화한다.
     * - "//" 로 시작하면 https: 를 붙인다
     * - arca.live / namu.la 이미지 서버가 아니면 null
     * - type=orig 를 붙여 원본 화질로 요청한다
     */
    fun normalizeMediaUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty() || s.startsWith("data:")) return null
        if (s.startsWith("//")) s = "https:$s"
        val uri = try { URI(s.replace(" ", "%20")) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase() ?: return null
        if (!isImageHost(host)) return null
        val path = uri.rawPath ?: return null
        if (path.isEmpty() || path == "/" || path.startsWith("/static/")) return null
        return withOrigType("https://$host$path", uri.rawQuery)
    }

    private fun isImageHost(host: String): Boolean =
        host == "namu.la" || host.endsWith(".namu.la") ||
            host == "arca.live" || host.endsWith(".arca.live")

    private fun withOrigType(base: String, rawQuery: String?): String {
        val params = rawQuery?.split('&')?.filter { it.isNotEmpty() }.orEmpty()
        if (params.any { it == "type=orig" }) return "$base?${params.joinToString("&")}"
        val kept = params.filterNot { it.startsWith("type=") }
        return "$base?" + (kept + "type=orig").joinToString("&")
    }

    /** 중복 판정 키: 쿼리스트링을 뺀 경로 (서버 호스트가 달라도 같은 파일이면 같은 키). */
    fun dedupeKey(url: String): String =
        try { URI(url).rawPath ?: url } catch (_: Exception) { url.substringBefore('?') }
}
