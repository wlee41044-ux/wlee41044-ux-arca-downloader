package io.github.arcadownloader.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** 테라박스 공유 목록의 항목 */
data class TeraEntry(
    val name: String,
    val path: String?,
    val isDir: Boolean,
    val size: Long,
    /** 받기 주소 (로그인 안 하면 비어 있을 수 있음) */
    val dlink: String?,
)

data class TeraPage(val errno: Int, val entries: List<TeraEntry>, val title: String? = null)

/** 공유 페이지에서 뽑은 API 용 값 */
data class TeraTokens(val jsToken: String?, val logId: String?)

/**
 * 테라박스 공유 링크 (https://terabox.com/s/1xxxx 등).
 * 공유 페이지 → jsToken/logid → /share/list 로 파일 목록과 받기 주소(dlink)를 얻는다.
 * 받기 주소는 대부분 로그인 쿠키(ndus)가 있어야 나온다.
 */
object TeraBox {
    const val BASE = "https://www.terabox.com"
    const val APP_ID = "250528"

    private val HOST = Regex(
        """^(?:www\.|m\.)?(terabox|1024terabox|teraboxapp|terabox\.app|teraboxlink|terasharelink|freeterabox|""" +
            """4funbox|mirrobox|nephobox|momerybox|tibibox|1024tera|teraboxshare|terafileshare|gibibox|terasharefile)""",
    )
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun isTeraBoxHost(host: String): Boolean = HOST.containsMatchIn(host.lowercase())

    /** 공유 코드(surl, 앞의 "1" 을 뺀 것). 테라박스 공유 링크가 아니면 null */
    fun surl(url: String): String? {
        val uri = try { URI(url) } catch (_: Exception) { return null }
        val host = uri.host ?: return null
        if (!isTeraBoxHost(host)) return null
        val path = uri.rawPath.orEmpty()
        Regex("""/s/([A-Za-z0-9_-]+)""").find(path)?.let { return it.groupValues[1].removePrefix("1").ifBlank { null } }
        val q = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return q["surl"]?.let { URLDecoder.decode(it, "UTF-8") }?.ifBlank { null }
    }

    fun sharePageUrl(surl: String) = "$BASE/sharing/link?surl=$surl"

    /** 공유 안의 폴더 하나를 가리키는 주소 (대기열 항목 하나 = 폴더 하나) */
    fun shareUrl(surl: String, dir: String? = null): String =
        "$BASE/s/1$surl" + (dir?.let { "?dir=" + URLEncoder.encode(it, "UTF-8") } ?: "")

    /** 주소에 붙은 폴더 경로 (?dir=...), 없으면 공유의 맨 위 */
    fun dir(url: String): String? {
        val q = try { URI(url).rawQuery } catch (_: Exception) { null } ?: return null
        return q.split('&').firstOrNull { it.startsWith("dir=") }?.substringAfter('=')
            ?.let { URLDecoder.decode(it, "UTF-8") }?.ifBlank { null }
    }

    /** 폴더 경로의 마지막 이름 */
    fun folderName(dir: String): String = dir.trimEnd('/').substringAfterLast('/').ifBlank { dir }

    /** 공유 페이지 HTML 에서 jsToken, dp-logid 뽑기 */
    fun parseTokens(html: String): TeraTokens {
        val js = Regex("""fn%28%22([0-9A-Za-z]+)%22%29""").find(html)?.groupValues?.get(1)
            ?: Regex("""jsToken["']?\s*[:=]\s*["']([0-9A-Za-z]+)["']""").find(html)?.groupValues?.get(1)
        val log = Regex("""dp-logid=([0-9A-Za-z]+)""").find(html)?.groupValues?.get(1)
        return TeraTokens(js, log)
    }

    /** 파일 목록 API 주소. dir 이 null 이면 공유의 맨 위 */
    fun listUrl(surl: String, tokens: TeraTokens, dir: String? = null, page: Int = 1, num: Int = 100): String {
        val sb = StringBuilder("$BASE/share/list?app_id=$APP_ID&web=1&channel=dubox&clienttype=0")
        tokens.jsToken?.let { sb.append("&jsToken=").append(it) }
        tokens.logId?.let { sb.append("&dp-logid=").append(it) }
        sb.append("&page=").append(page).append("&num=").append(num)
        sb.append("&by=name&order=asc&site_referer=&shorturl=").append(surl)
        if (dir == null) sb.append("&root=1") else sb.append("&dir=").append(URLEncoder.encode(dir, "UTF-8"))
        return sb.toString()
    }

    fun parseList(body: String): TeraPage {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return TeraPage(-1, emptyList())
        val errno = (root["errno"] as? JsonPrimitive)?.intOrNull ?: 0
        val list = (root["list"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().mapNotNull { o ->
            val name = o.str("server_filename") ?: return@mapNotNull null
            TeraEntry(
                name = name,
                path = o.str("path"),
                isDir = o.str("isdir") == "1",
                size = (o["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
                dlink = o.str("dlink")?.ifBlank { null },
            )
        }
        return TeraPage(errno, list, root.str("title"))
    }

    /** 오류 번호를 사람이 읽을 문장으로 */
    fun errorMessage(errno: Int, loggedIn: Boolean): String = when (errno) {
        -9, 9 -> "공유 링크가 없거나 비밀번호가 걸려 있어요"
        105, 2 -> "공유 링크가 만료됐거나 잘못됐어요"
        -6, 4000020, 9019, 4000023 -> if (loggedIn) "테라박스 로그인이 만료됐어요. 설정에서 다시 로그인해 주세요" else "테라박스 로그인이 필요해요 (설정 → 테라박스 로그인)"
        else -> "테라박스 오류 (errno $errno)" + if (!loggedIn) " · 설정에서 테라박스에 로그인하면 될 수도 있어요" else ""
    }

    /** 앨범 이름: 폴더 하나면 폴더 이름, 파일 하나면 파일 이름, 아니면 "첫 이름 외 N개" */
    fun title(top: List<TeraEntry>, surl: String): String = when {
        top.isEmpty() -> "테라박스 $surl"
        top.size == 1 -> if (top[0].isDir) top[0].name else top[0].name.substringBeforeLast('.').ifBlank { top[0].name }
        else -> "${top[0].name.substringBeforeLast('.')} 외 ${top.size - 1}개"
    }

    /** 폴더 안 파일 이름이 겹치면 " (2)" 붙이기 */
    fun uniqueNames(names: List<String>): List<String> {
        val seen = mutableMapOf<String, Int>()
        return names.map { raw ->
            val n = FileNames.sanitize(raw, 120) ?: "file"
            val c = (seen[n.lowercase()] ?: 0) + 1
            seen[n.lowercase()] = c
            if (c == 1) n else {
                val dot = n.lastIndexOf('.')
                if (dot > 0) "${n.substring(0, dot)} ($c)${n.substring(dot)}" else "$n ($c)"
            }
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
