package io.github.arcadownloader.download

import android.net.Uri
import io.github.arcadownloader.core.ArcaParser
import io.github.arcadownloader.core.CloudflareDetector
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.Outcome
import io.github.arcadownloader.core.ParsedPost
import io.github.arcadownloader.core.RoundRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

class CloudflareBlockedException : Exception("Cloudflare 확인 페이지가 떴습니다. 브라우저로 게시글을 한 번 열어본 뒤 다시 시도하세요.")
class NoImagesException : Exception("이미지를 찾지 못함 (사이트 구조 변경 가능성)")
class PageRateLimitedException : Exception("요청이 너무 많아 게시글을 열 수 없음 (잠시 뒤 다시 시도하세요)")

data class PostResult(
    val title: String,
    val downloaded: Int,
    val total: Int,
    val firstUri: Uri?,
)

private data class Item(val index: Int, val url: String, val name: String)

class PostDownloader(
    private val client: OkHttpClient,
    private val saver: MediaSaver,
    private val runner: RoundRunner = RoundRunner(maxRounds = 10, pauseMillis = 20_000),
) {
    suspend fun download(
        postUrl: String,
        concurrency: Int,
        onMeta: suspend (title: String, total: Int) -> Unit,
        onCount: suspend (downloaded: Int) -> Unit,
    ): PostResult {
        ProgressTracker.update { it.copy(phase = Phase.ANALYZING, title = null, done = 0, total = 0, files = emptyList()) }
        val post = fetchPost(postUrl)
        if (post.images.isEmpty()) throw NoImagesException()

        val album = FileNames.albumName(post.title)
        val title = post.title ?: album
        val total = post.images.size
        val items = post.images.mapIndexed { i, url -> Item(i + 1, url, FileNames.fileName(i + 1, total, url)) }
        onMeta(title, total)

        val done = AtomicInteger(0)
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
            val outcome = if (saver.findComplete(album, item.name) != null) Outcome.Success
            else downloadOne(item, album, postUrl)
            if (outcome == Outcome.Success) {
                val n = done.incrementAndGet()
                ProgressTracker.update { it.copy(done = n) }
                onCount(n)
            }
            outcome
        }

        val firstUri = result.succeeded.firstOrNull()?.let { saver.findComplete(album, it.name) }
        return PostResult(title, result.succeeded.size, total, firstUri)
    }

    /** 게시글 HTML 받아서 분석. 게시글 자체가 429 면 20초씩 쉬며 3번까지만 다시 시도. */
    private suspend fun fetchPost(url: String): ParsedPost {
        repeat(3) { attempt ->
            val (code, cfHeader, body) = withContext(Dispatchers.IO) {
                client.newCall(Http.pageRequest(url)).await().use { r ->
                    Triple(r.code, r.header("cf-mitigated"), r.body?.string().orEmpty())
                }
            }
            if (CloudflareDetector.isChallenge(code, cfHeader, body)) throw CloudflareBlockedException()
            if (code == 429) {
                if (attempt == 2) throw PageRateLimitedException()
                for (s in 20 downTo 1) {
                    ProgressTracker.update { it.copy(phase = Phase.COOLDOWN, cooldownSeconds = s, nextRound = attempt + 2, rateLimited = true) }
                    delay(1000)
                }
                ProgressTracker.update { it.copy(phase = Phase.ANALYZING) }
                return@repeat
            }
            if (code == 404) throw IOException("게시글이 없거나 삭제됨 (404)")
            if (code !in 200..299) throw IOException("게시글을 열 수 없음 (HTTP $code)")
            return ArcaParser.parse(body, url)
        }
        throw PageRateLimitedException()
    }

    private suspend fun downloadOne(item: Item, album: String, referer: String): Outcome {
        val response = try {
            client.newCall(Http.mediaRequest(item.url, referer)).await()
        } catch (e: IOException) {
            return Outcome.Retry(rateLimited = false, reason = e.message)
        }
        return response.use { r ->
            when {
                r.code == 429 -> Outcome.Retry(
                    rateLimited = true,
                    retryAfterSeconds = r.header("Retry-After")?.trim()?.toLongOrNull(),
                )
                r.code == 404 || r.code == 410 -> Outcome.Fail("HTTP ${r.code}")
                r.code >= 500 || r.code == 408 -> Outcome.Retry(rateLimited = false, reason = "HTTP ${r.code}")
                !r.isSuccessful -> Outcome.Fail("HTTP ${r.code}")
                else -> try {
                    save(r, item, album)
                    Outcome.Success
                } catch (e: IOException) {
                    Outcome.Retry(rateLimited = false, reason = e.message)
                }
            }
        }
    }

    private suspend fun save(r: Response, item: Item, album: String) {
        val body = r.body ?: throw IOException("빈 응답")
        val length = body.contentLength()
        ProgressTracker.fileStarted(item.name, length)
        try {
            saver.write(album, item.name) { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        ProgressTracker.fileProgress(item.name, read)
                    }
                    if (read == 0L) throw IOException("빈 파일")
                    if (length > 0 && read < length) throw IOException("받다가 끊김")
                }
            }
        } finally {
            ProgressTracker.fileFinished(item.name)
        }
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
