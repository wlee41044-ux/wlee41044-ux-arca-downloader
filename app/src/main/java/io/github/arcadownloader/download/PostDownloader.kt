package io.github.arcadownloader.download

import android.util.Log
import io.github.arcadownloader.core.ArcaApi
import io.github.arcadownloader.core.ArcaParser
import io.github.arcadownloader.core.CloudflareDetector
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.MediaCandidate
import io.github.arcadownloader.core.Outcome
import io.github.arcadownloader.core.RoundRunner
import io.github.arcadownloader.core.Source
import io.github.arcadownloader.core.UrlExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

class CloudflareBlockedException : Exception("Cloudflare 확인 페이지가 떴습니다. 브라우저로 게시글을 한 번 열어본 뒤 다시 시도하세요.")
/** 아카라이브가 접속한 나라(로그인했으면 계정의 국가 설정)를 보고 막은 글 (HTTP 451) */
class RegionBlockedException(loggedIn: Boolean) : Exception(
    if (loggedIn) "로그인한 계정으로도 막힌 글이에요 (451). 아카라이브 설정의 '국가 및 지역'을 확인해 주세요"
    else "한국 접속에서 막힌 글이에요 (451). 아카라이브에 로그인해 두면 계정으로 열어요",
)
class NoImagesException : Exception("이미지를 찾지 못함 (사이트 구조 변경 가능성)")
class PageRateLimitedException : Exception("요청이 너무 많아 게시글을 열 수 없음 (잠시 뒤 다시 시도하세요)")

/** 받은 파일을 쓰는 곳 (게시글 하나 단위) */
interface DownloadTarget {
    /** 같은 이름의 완성된 파일이 이미 있나 */
    suspend fun exists(name: String): Boolean

    /** 파일 쓰기. 실패/취소되면 쓰다 만 파일은 지운다 */
    suspend fun write(name: String, block: suspend (OutputStream) -> Unit)
}

/** 게시글 분석 결과 */
data class PostInfo(
    val title: String?,
    val channel: String?,
    val files: List<MediaCandidate>,
    /** 이미지 요청 Referer */
    val referer: String,
    /** 앱 API 로 가져왔나 (false 면 HTML 예비 파싱) */
    val fromApi: Boolean,
    /** 파일 요청에 덧붙일 헤더 (User-Agent 등 덮어씀) */
    val headers: Map<String, String> = emptyMap(),
    /** 파일 받을 때 쓸 클라이언트 (테라박스: 웹뷰 로그인 쿠키) */
    val mediaClient: OkHttpClient? = null,
)

/** 앱에 로그인해 둔 아카라이브 계정. 로그인 없이 안 열리는 글에만 씀 */
class ArcaAccount(
    /** 로그인 쿠키를 보내는 클라이언트 */
    val client: OkHttpClient,
    val userAgent: String,
    /** 로그인한 웹뷰로 글 열기 (Cloudflare 확인 등으로 [client] 로 안 될 때). 못 열면 null */
    val open: suspend (url: String) -> Page?,
) {
    class Page(val status: Int, val html: String)
}

data class PostResult(
    val title: String,
    val downloaded: Int,
    val total: Int,
    /** 받은(또는 이미 있던) 파일 이름들, 게시글 순서 */
    val names: List<String>,
)

private data class Item(val index: Int, val candidate: MediaCandidate, val total: Int) {
    /** 나올 수 있는 파일 이름들 (주소마다 확장자가 다를 수 있음) */
    val possibleNames: List<String> =
        candidate.fileName?.let { listOf(it) } ?: candidate.allUrls.map { FileNames.fileName(index, total, it) }.distinct()
}

class PostDownloader(
    private val client: OkHttpClient,
    private val deviceToken: String,
    /** 테라박스용 (웹뷰 로그인 쿠키를 쓰는 클라이언트) */
    private val teraClient: OkHttpClient = client,
    private val teraLoggedIn: Boolean = false,
    /** 테라박스 하위 폴더 주소들을 대기열에 따로 넣기 */
    private val onTeraSubfolders: suspend (List<String>) -> Unit = {},
    private val runner: RoundRunner = RoundRunner(maxRounds = 10, pauseMillis = 20_000),
    /** 이미 알고 있는 받을 것 (다른 사이트에서 [다운로드] 로 잡은 파일) — 있으면 분석 안 함 */
    private val preset: PostInfo? = null,
    /** 아카라이브 계정 (로그인 안 했으면 null) */
    private val arcaAccount: ArcaAccount? = null,
) {
    suspend fun download(
        postUrl: String,
        concurrency: Int,
        targetFor: suspend (title: String?) -> DownloadTarget,
        onMeta: suspend (title: String, total: Int) -> Unit,
        onCount: suspend (downloaded: Int) -> Unit,
    ): PostResult {
        ProgressTracker.update { it.copy(phase = Phase.ANALYZING, title = null, done = 0, total = 0, files = emptyList()) }
        val post = fetchPost(postUrl)
        if (post.files.isEmpty()) throw NoImagesException()

        val target = targetFor(post.title)
        val title = post.title ?: FileNames.albumName(null)
        val total = post.files.size
        val items = post.files.mapIndexed { i, c -> Item(i + 1, c, total) }
        onMeta(title, total)

        val done = AtomicInteger(0)
        val savedNames = java.util.concurrent.ConcurrentHashMap<Int, String>()
        ProgressTracker.update { it.copy(phase = Phase.DOWNLOADING, title = title, total = total, done = 0) }

        val result = runner.run(
            items = items,
            concurrency = concurrency,
            onRoundStart = { _, _ ->
                ProgressTracker.update { it.copy(phase = Phase.DOWNLOADING, cooldownSeconds = 0) }
            },
            onCooldown = { left, nextRound, limited ->
                ProgressTracker.update {
                    it.copy(phase = Phase.COOLDOWN, cooldownSeconds = left, nextRound = nextRound, rateLimited = limited)
                }
            },
        ) { item ->
            val existing = item.possibleNames.firstOrNull { target.exists(it) }
            val outcome = if (existing != null) {
                savedNames[item.index] = existing
                Outcome.Success
            } else {
                downloadOne(item, target, post) { savedNames[item.index] = it }
            }
            if (outcome == Outcome.Success) {
                val n = done.incrementAndGet()
                ProgressTracker.update { it.copy(done = n) }
                onCount(n)
            }
            outcome
        }

        val names = result.succeeded.mapNotNull { savedNames[it.index] }
        return PostResult(title, result.succeeded.size, total, names)
    }

    // ---------------- 게시글 분석 ----------------

    /** 사이트별 분석 */
    private suspend fun fetchPost(url: String): PostInfo = preset ?: when (UrlExtractor.sourceOf(url)) {
        Source.TWITTER -> SiteFetchers.tweet(client, url, ::waitBlocked)
        Source.TERABOX -> {
            if (!io.github.arcadownloader.source.Sources.TERABOX_ENABLED) throw IllegalStateException("테라박스는 꺼 두었어요")
            SiteFetchers.teraBox(teraClient, url, teraLoggedIn, ::waitBlocked, onTeraSubfolders)
        }
        else -> fetchArca(url)
    }

    /** 429 로 막혔을 때 기다리며 알림에 남은 초 표시 */
    private suspend fun waitBlocked(seconds: Int, attempt: Int) {
        for (s in seconds downTo 1) {
            ProgressTracker.update { it.copy(phase = Phase.API_BLOCKED, cooldownSeconds = s, nextRound = attempt + 2) }
            delay(1000)
        }
        ProgressTracker.update { it.copy(phase = Phase.ANALYZING, cooldownSeconds = 0) }
    }

    /** 아카라이브: 앱 API(gallery-dl 방식) 먼저, 실패하면 HTML 파싱(예비). 로그인해 뒀으면 예비는 계정으로 */
    private suspend fun fetchArca(url: String): PostInfo {
        val ref = ArcaApi.parsePostUrl(url)
        var blocked = false
        if (ref != null) {
            try {
                return fetchFromApi(ref.channel, ref.id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                blocked = e is RegionBlockedException
                Log.w(TAG, "API 실패, HTML 로 다시 시도: ${e.message}")
            }
        }
        ProgressTracker.update { it.copy(phase = Phase.ANALYZING, cooldownSeconds = 0) }
        val referer = ref?.let { ArcaApi.referer(it.channel, it.id) } ?: url
        if (arcaAccount != null) return fetchWithAccount(arcaAccount, url, referer)
        if (blocked) throw RegionBlockedException(loggedIn = false)
        return fetchFromHtml(url, referer)
    }

    /** 로그인해 둔 계정으로 글 페이지를 엶: 바로 받아 보고, 안 되면 웹뷰로 */
    private suspend fun fetchWithAccount(account: ArcaAccount, url: String, referer: String): PostInfo {
        val why = try {
            fetchFromHtml(url, referer, account).let { if (it.files.isNotEmpty()) return it }
            NoImagesException()
        } catch (e: CancellationException) {
            throw e
        } catch (e: PageRateLimitedException) {
            throw e
        } catch (e: Exception) {
            e
        }
        Log.w(TAG, "계정으로 바로 받기 실패, 웹뷰로: ${why.message}")
        val page = account.open(url) ?: throw why
        if (ArcaParser.isRegionBlocked(page.status, page.html)) throw RegionBlockedException(loggedIn = true)
        if (page.status != 200) throw why
        return htmlPost(page.html, url, referer)
    }

    private fun htmlPost(html: String, url: String, referer: String): PostInfo {
        val (title, files) = ArcaParser.parseFiles(html, url)
        return PostInfo(title = title, channel = ArcaApi.parsePostUrl(url)?.channel, files = files, referer = referer, fromApi = false)
    }

    /** API 가 429 를 주면 30 → 60 → 120초 간격으로 최대 5번 재시도 */
    private suspend fun fetchFromApi(channel: String, id: String): PostInfo {
        val delays = ArcaApi.API_RETRY_DELAYS
        for (attempt in 0..delays.size) {
            val (code, body) = withContext(Dispatchers.IO) {
                client.newCall(Http.apiRequest(ArcaApi.articleApiUrl(id), deviceToken)).await().use { r ->
                    r.code to r.body?.string().orEmpty()
                }
            }
            if (code == 429) {
                if (attempt == delays.size) throw PageRateLimitedException()
                for (s in delays[attempt] downTo 1) {
                    ProgressTracker.update { it.copy(phase = Phase.API_BLOCKED, cooldownSeconds = s, nextRound = attempt + 2) }
                    delay(1000)
                }
                ProgressTracker.update { it.copy(phase = Phase.ANALYZING, cooldownSeconds = 0) }
                continue
            }
            if (code != 200 && ArcaParser.isRegionBlocked(code, body)) throw RegionBlockedException(loggedIn = false)
            if (code != 200) throw IOException("API 실패 (HTTP $code) ${ArcaApi.errorMessage(body).orEmpty()}")
            val article = ArcaApi.parseArticle(body)
            val board = article.boardSlug ?: channel
            return PostInfo(
                title = article.title,
                channel = board,
                files = ArcaApi.extractFiles(article.content),
                referer = ArcaApi.referer(board, id),
                fromApi = true,
            )
        }
        throw PageRateLimitedException()
    }

    /** 예비용: 게시글 HTML 받아서 분석. 429 면 20초씩 쉬며 3번까지만 */
    private suspend fun fetchFromHtml(url: String, referer: String, account: ArcaAccount? = null): PostInfo {
        val request = Http.pageRequest(url).let { r -> if (account == null) r else r.newBuilder().header("User-Agent", account.userAgent).build() }
        repeat(3) { attempt ->
            val (code, cfHeader, body) = withContext(Dispatchers.IO) {
                (account?.client ?: client).newCall(request).await().use { r ->
                    Triple(r.code, r.header("cf-mitigated"), r.body?.string().orEmpty())
                }
            }
            if (ArcaParser.isRegionBlocked(code, body)) throw RegionBlockedException(loggedIn = account != null)
            if (CloudflareDetector.isChallenge(code, cfHeader, body)) throw CloudflareBlockedException()
            if (code == 429) {
                if (attempt == 2) throw PageRateLimitedException()
                for (s in 20 downTo 1) {
                    ProgressTracker.update { it.copy(phase = Phase.API_BLOCKED, cooldownSeconds = s, nextRound = attempt + 2) }
                    delay(1000)
                }
                ProgressTracker.update { it.copy(phase = Phase.ANALYZING) }
                return@repeat
            }
            if (code == 404) throw IOException("게시글이 없거나 삭제됨 (404)")
            if (code !in 200..299) throw IOException("게시글을 열 수 없음 (HTTP $code)")
            return htmlPost(body, url, referer)
        }
        throw PageRateLimitedException()
    }

    // ---------------- 파일 받기 ----------------

    private suspend fun gifExists(url: String, post: PostInfo): Boolean = try {
        withContext(Dispatchers.IO) {
            (post.mediaClient ?: client).newCall(Http.mediaRequest(url, post.referer, method = "HEAD", headers = post.headers)).await().use { it.code < 400 }
        }
    } catch (e: IOException) {
        false
    }

    /**
     * 주소 후보를 순서대로 시도. 429 는 회차 재시도로 넘기고, 404 등은 다음 후보로.
     * 성공하면 저장한 파일 이름을 [onSaved] 로 알려준다.
     */
    private suspend fun downloadOne(item: Item, target: DownloadTarget, post: PostInfo, onSaved: (String) -> Unit): Outcome {
        val gif = item.candidate.gifCheckUrl?.let { gifExists(it, post) } ?: false
        var lastFail = "실패"
        var transient: Outcome.Retry? = null
        for (url in item.candidate.attempts(gif)) {
            val name = item.candidate.fileName ?: FileNames.fileName(item.index, item.total, url)
            val response = try {
                (post.mediaClient ?: client).newCall(Http.mediaRequest(url, post.referer, headers = post.headers)).await()
            } catch (e: IOException) {
                transient = Outcome.Retry(rateLimited = false, reason = e.message)
                continue
            }
            val outcome = response.use { r ->
                when {
                    r.code == 429 -> Outcome.Retry(
                        rateLimited = true,
                        retryAfterSeconds = r.header("Retry-After")?.trim()?.toLongOrNull(),
                    )
                    r.code >= 500 || r.code == 408 -> Outcome.Retry(rateLimited = false, reason = "HTTP ${r.code}")
                    !r.isSuccessful -> Outcome.Fail("HTTP ${r.code}")
                    else -> try {
                        save(r, name, target)
                        onSaved(name)
                        Outcome.Success
                    } catch (e: IOException) {
                        Outcome.Retry(rateLimited = false, reason = e.message)
                    }
                }
            }
            when (outcome) {
                Outcome.Success -> return outcome
                is Outcome.Retry -> {
                    if (outcome.rateLimited) return outcome
                    transient = outcome
                }
                is Outcome.Fail -> {
                    lastFail = outcome.reason
                }
            }
        }
        return transient ?: Outcome.Fail(lastFail)
    }

    private suspend fun save(r: Response, name: String, target: DownloadTarget) {
        val body = r.body ?: throw IOException("빈 응답")
        val length = body.contentLength()
        ProgressTracker.fileStarted(name, length)
        try {
            target.write(name) { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        ProgressTracker.fileProgress(name, read)
                    }
                    if (read == 0L) throw IOException("빈 파일")
                    if (length > 0 && read < length) throw IOException("받다가 끊김")
                }
            }
        } finally {
            ProgressTracker.fileFinished(name)
        }
    }

    companion object {
        private const val TAG = "PostDownloader"
    }
}

/** OkHttp 호출을 코루틴 취소와 연결 (취소되면 요청도 끊는다) */
suspend fun Call.await(): Response = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : okhttp3.Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resumeWith(Result.success(response)) else response.close()
        }
    })
}
