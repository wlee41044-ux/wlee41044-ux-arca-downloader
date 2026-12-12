package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.parser.Parser
import java.net.URI
import java.security.SecureRandom

/** 게시글 주소에서 뽑은 채널과 글 번호 */
data class PostRef(val channel: String, val id: String)

/** 앱 API 의 게시글 응답 */
data class ApiArticle(val id: String?, val title: String?, val boardSlug: String?, val content: String)

/**
 * 받을 파일 하나.
 * - [gifCheckUrl] 이 있으면 HEAD 로 확인해서 있으면(400 미만) 그 주소를 먼저 받는다 (gif 가 mp4 로 변환된 영상)
 * - 그 다음 [url], 실패하면 [fallbacks] 를 순서대로 시도
 */
data class MediaCandidate(
    val url: String,
    val fallbacks: List<String> = emptyList(),
    val gifCheckUrl: String? = null,
    /** 정해진 파일 이름 (테라박스처럼 원래 이름을 쓸 때). null 이면 001.jpg 식 */
    val fileName: String? = null,
) {
    /** gif 확인 결과에 따라 시도할 주소 순서 */
    fun attempts(gifExists: Boolean): List<String> =
        (if (gifExists && gifCheckUrl != null) listOf(gifCheckUrl) else emptyList()) + url + fallbacks

    /** 나올 수 있는 모든 주소 (이미 받은 파일 확인용) */
    val allUrls: List<String> get() = listOfNotNull(gifCheckUrl) + url + fallbacks
}

/**
 * gallery-dl 의 arcalive 추출기와 같은 방식.
 * https://github.com/mikf/gallery-dl/blob/master/gallery_dl/extractor/arcalive.py
 */
object ArcaApi {
    const val ROOT = "https://arca.live"
    const val USER_AGENT = "net.umanle.arca.android.playstore/0.9.75"

    /** API 가 429 를 줄 때 기다리는 시간(초). 최대 5번 재시도 */
    val API_RETRY_DELAYS = listOf(30, 60, 120, 120, 120)

    private val json = Json { ignoreUnknownKeys = true }
    private val POST_PATH = Regex("""^/b/([^/?#]+)/(\d+)""")
    private val MEDIA_TAG = Regex("""<(?:img|vide(o)) ([^>]+)""")

    fun parsePostUrl(url: String): PostRef? {
        val path = try { URI(url.trim()).rawPath } catch (_: Exception) { null } ?: return null
        val m = POST_PATH.find(path) ?: return null
        return PostRef(m.groupValues[1], m.groupValues[2])
    }

    fun articleApiUrl(id: String) = "$ROOT/api/app/view/article/breaking/$id"

    fun referer(channel: String, id: String) = "$ROOT/b/$channel/$id?p=1"

    /** 앱 설치 시 한 번 만드는 X-Device-Token (16진수 64자) */
    fun newDeviceToken(random: java.util.Random = SecureRandom()): String {
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** API 응답 JSON 파싱. content 가 없으면 예외 */
    fun parseArticle(body: String): ApiArticle {
        val obj = json.parseToJsonElement(body).jsonObject
        val content = obj.str("content") ?: throw IllegalArgumentException("content 없음")
        return ApiArticle(
            id = obj.str("id"),
            title = obj.str("title")?.trim()?.takeIf { it.isNotEmpty() },
            boardSlug = obj.str("boardSlug"),
            content = content,
        )
    }

    /** API 오류 응답의 message (있으면) */
    fun errorMessage(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject.str("message")
    }.getOrNull()

    /** content HTML 에서 받을 파일 목록 (게시글 순서, 경로 기준 중복 제거) */
    fun extractFiles(content: String, includeEmoticons: Boolean = false): List<MediaCandidate> {
        val files = mutableListOf<MediaCandidate>()
        val seen = HashSet<String>()
        for (m in MEDIA_TAG.findAll(content)) {
            val isVideo = m.groupValues[1].isNotEmpty()
            val media = m.groupValues[2]
            if (!includeEmoticons && media.contains("class=\"arca-emoticon\"")) continue

            val raw = attr(media, "data-originalurl") ?: attr(media, "src") ?: continue
            val unescaped = Parser.unescapeEntities(raw, true)
            var src = unescaped.substringBefore('?')
            val query = if (unescaped.contains('?')) unescaped.substringAfter('?') else ""
            if (src.isEmpty()) continue

            var url = when {
                src.startsWith("//") -> "https:" + src.replaceFirst("//ac-p.namu", "//ac-o.namu")
                src.startsWith("/") -> ROOT + src
                else -> src
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            // 사이트 자체 아이콘/로딩 이미지는 게시글 이미지가 아님
            if (url.startsWith("$ROOT/static/")) continue
            val q = "?type=orig&$query"

            val key = ArcaParser.dedupeKey(url)
            if (!seen.add(key)) continue

            var fallbacks = emptyList<String>()
            var gifCheck: String? = null
            val orig = attr(media, "data-orig")
            val dot = url.lastIndexOf('.')
            val hasExt = dot > url.lastIndexOf('/')
            if (!orig.isNullOrEmpty()) {
                if (hasExt && url.substring(dot + 1) != orig) {
                    fallbacks = listOf(url + q)
                    url = url.substring(0, dot) + "." + orig
                }
            } else if (isVideo && hasExt) {
                gifCheck = url.substring(0, dot) + ".gif" + q
            }
            files += MediaCandidate(url = url + q, fallbacks = fallbacks, gifCheckUrl = gifCheck)
        }
        return files
    }

    /** 속성 값 (data-src 같은 다른 속성에 섞여 잘못 잡히지 않게 앞에 공백/시작을 요구) */
    private fun attr(media: String, name: String): String? =
        Regex("""(?:^|\s)${Regex.escape(name)}="([^"]*)"""").find(media)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    private fun JsonObject.str(key: String): String? =
        this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
}
