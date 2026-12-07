package io.github.arcadownloader.download

import android.util.Log
import io.github.arcadownloader.core.MediaCandidate
import io.github.arcadownloader.core.Source
import io.github.arcadownloader.core.TeraBox
import io.github.arcadownloader.core.TeraEntry
import io.github.arcadownloader.core.TweetMedia
import io.github.arcadownloader.core.Twitter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class TweetNotFoundException : Exception("트윗에서 사진/동영상을 찾지 못함 (삭제·비공개 트윗이거나 미디어가 없음)")
class TeraBoxException(message: String) : Exception(message)

/** 아카라이브 외 사이트 분석 (트위터, 테라박스) */
object SiteFetchers {
    private const val TAG = "SiteFetchers"
    private val RETRY_DELAYS = listOf(30, 60, 120)

    /** GET 해서 (상태 코드, 본문). 429 면 30 → 60 → 120초 기다렸다가 다시 */
    private suspend fun get(
        client: OkHttpClient,
        request: Request,
        wait: suspend (seconds: Int, attempt: Int) -> Unit,
    ): Pair<Int, String> {
        for (attempt in 0..RETRY_DELAYS.size) {
            val (code, body) = withContext(Dispatchers.IO) {
                client.newCall(request).await().use { it.code to it.body?.string().orEmpty() }
            }
            if (code != 429 || attempt == RETRY_DELAYS.size) return code to body
            wait(RETRY_DELAYS[attempt], attempt)
        }
        throw PageRateLimitedException()
    }

    // ---------------- 트위터 ----------------

    suspend fun tweet(client: OkHttpClient, url: String, wait: suspend (Int, Int) -> Unit): PostInfo {
        val id = Twitter.tweetId(url) ?: throw IOException("트윗 주소가 아니에요")
        val media = trySource("syndication") {
            val (code, body) = get(client, Http.browserRequest(Twitter.syndicationUrl(id), "https://platform.twitter.com/"), wait)
            if (code == 200) Twitter.parseSyndication(body) else null
        } ?: trySource("fxtwitter") {
            val (code, body) = get(client, Http.browserRequest(Twitter.fxUrl(id)), wait)
            if (code == 200) Twitter.parseFx(body) else null
        } ?: throw TweetNotFoundException()
        return media.toPostInfo()
    }

    private fun TweetMedia.toPostInfo() = PostInfo(
        title = title,
        channel = Source.TWITTER.label,
        files = files,
        referer = "https://x.com/",
        fromApi = true,
        headers = mapOf("User-Agent" to Http.USER_AGENT),
    )

    private suspend fun <T> trySource(name: String, block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: PageRateLimitedException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "$name 실패: ${e.message}")
        null
    }

    // ---------------- 테라박스 ----------------

    /**
     * 공유 페이지에서 토큰을 얻고 /share/list 로 파일 목록을 받는다. 폴더는 안쪽까지(최대 5단계).
     * 받기 주소(dlink)는 대부분 로그인해야 나온다.
     */
    suspend fun teraBox(client: OkHttpClient, url: String, loggedIn: Boolean, wait: suspend (Int, Int) -> Unit): PostInfo {
        val surl = TeraBox.surl(url) ?: throw IOException("테라박스 공유 주소가 아니에요")
        val referer = TeraBox.sharePageUrl(surl)
        val (pageCode, html) = get(client, Http.browserRequest(referer, accept = "text/html,application/xhtml+xml,*/*;q=0.8"), wait)
        if (pageCode !in 200..299) throw TeraBoxException("테라박스 공유 페이지를 열 수 없음 (HTTP $pageCode)")
        val tokens = TeraBox.parseTokens(html)

        suspend fun list(dir: String?): List<TeraEntry> {
            val out = mutableListOf<TeraEntry>()
            var page = 1
            while (page <= 50) {
                val (code, body) = get(client, Http.browserRequest(TeraBox.listUrl(surl, tokens, dir, page), referer), wait)
                if (code !in 200..299) throw TeraBoxException("테라박스 목록을 열 수 없음 (HTTP $code)")
                val p = TeraBox.parseList(body)
                if (p.errno != 0) throw TeraBoxException(TeraBox.errorMessage(p.errno, loggedIn))
                out += p.entries
                if (p.entries.size < 100) break
                page++
            }
            return out
        }

        val top = list(null)
        val files = mutableListOf<TeraEntry>()
        fun walk(entries: List<TeraEntry>) = entries.filter { !it.isDir }.also { files += it }
        walk(top)
        var dirs = top.filter { it.isDir }
        var depth = 0
        while (dirs.isNotEmpty() && depth < 5) {
            val next = mutableListOf<TeraEntry>()
            for (d in dirs) {
                val inner = list(d.path ?: continue)
                walk(inner)
                next += inner.filter { it.isDir }
            }
            dirs = next
            depth++
        }
        if (files.isEmpty()) throw TeraBoxException("테라박스 공유에 파일이 없어요")
        if (files.all { it.dlink == null }) {
            throw TeraBoxException(
                if (loggedIn) "테라박스가 받기 주소를 주지 않았어요. 설정에서 다시 로그인해 보세요"
                else "테라박스 로그인이 필요해요 (설정 → 테라박스 로그인)",
            )
        }
        val usable = files.filter { it.dlink != null }
        val names = TeraBox.uniqueNames(usable.map { it.name })
        return PostInfo(
            title = TeraBox.title(top, surl),
            channel = Source.TERABOX.label,
            files = usable.mapIndexed { i, f -> MediaCandidate(f.dlink!!, fileName = names[i]) },
            referer = "${TeraBox.BASE}/",
            fromApi = true,
            headers = mapOf("User-Agent" to Http.USER_AGENT, "Accept" to "*/*"),
            mediaClient = client,
        )
    }
}
