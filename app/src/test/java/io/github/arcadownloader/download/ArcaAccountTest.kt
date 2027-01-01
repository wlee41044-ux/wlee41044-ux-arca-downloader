package io.github.arcadownloader.download

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** 한국 접속에서 막힌 글(451): 로그인 안 했으면 안내, 로그인했으면 계정으로 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ArcaAccountTest {
    private val post = "https://arca.live/b/ch/123"
    private val page = """<html><head><meta property="og:title" content="제목 - 어떤 채널"></head><body><div class="article-body">
        <div class="fr-view article-content"><img src="//ac-p.namu.la/a/one.jpg?expires=1&amp;key=K"><img src="//ac-p.namu.la/a/two.png?expires=1&amp;key=K"></div></div></body></html>"""
    private val seen = CopyOnWriteArrayList<String>()

    /** 네트워크 없이 답하는 클라이언트. [answer] = 주소 → (상태, 본문) */
    private fun fake(name: String, answer: (String) -> Pair<Int, String>) = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val url = chain.request().url.toString()
        seen += "$name $url"
        val (code, body) = if (url.contains("namu.la")) 200 to "사진" else answer(url)
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody("text/html".toMediaType())).build()
    }).build()

    private class Memory : DownloadTarget {
        val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        override suspend fun exists(name: String) = files.containsKey(name)
        override suspend fun write(name: String, block: suspend (OutputStream) -> Unit) {
            files[name] = ByteArrayOutputStream().also { block(it) }.toByteArray()
        }
    }

    private fun run(anonymous: OkHttpClient, account: ArcaAccount?): Pair<PostResult, Memory> = runBlocking {
        val memory = Memory()
        PostDownloader(anonymous, "token", arcaAccount = account).download(post, 2, { memory }, { _, _ -> }, {}) to memory
    }

    @Test
    fun withoutLoginTellsWhy() {
        try {
            run(fake("익명") { 451 to "" }, null)
            fail()
        } catch (e: RegionBlockedException) {
            assertTrue(e.message!!.contains("로그인해 두면"))
        }
        // 어차피 막힌 글이라 더 물어보지 않음
        assertEquals(1, seen.size)
    }

    @Test
    fun withLoginOpensWithAccount() {
        val account = ArcaAccount(fake("계정") { 200 to page }, "webview-ua") { fail("웹뷰까지 갈 필요 없음"); null }
        val (result, memory) = run(fake("익명") { 451 to "" }, account)
        assertEquals("제목", result.title)
        assertEquals(setOf("001.jpg", "002.png"), memory.files.keys.toSet())
        // 사진은 계정 쿠키 없이 받음
        assertEquals(listOf(post), seen.filter { it.startsWith("계정") }.map { it.substringAfter(' ') })
    }

    @Test
    fun cloudflareOnDirectRequestFallsBackToWebView() {
        val account = ArcaAccount(fake("계정") { 403 to "<title>Just a moment...</title>" }, "webview-ua") { ArcaAccount.Page(200, page) }
        assertEquals(2, run(fake("익명") { 451 to "" }, account).first.downloaded)
    }

    @Test
    fun accountInBlockedCountryTellsToCheckSetting() {
        val account = ArcaAccount(fake("계정") { 451 to "" }, "webview-ua") { ArcaAccount.Page(451, "") }
        try {
            run(fake("익명") { 451 to "" }, account)
            fail()
        } catch (e: RegionBlockedException) {
            assertTrue(e.message!!.contains("국가 및 지역"))
        }
    }

    @Test
    fun ordinaryPostNeverUsesAccount() {
        val api = """{"id":"123","title":"평범한 글","boardSlug":"ch","content":"<img src=\"//ac-p.namu.la/a/one.jpg?expires=1&amp;key=K\">"}"""
        val account = ArcaAccount(fake("계정") { 200 to page }, "webview-ua") { null }
        assertEquals("평범한 글", run(fake("익명") { 200 to api }, account).first.title)
        assertTrue(seen.none { it.startsWith("계정") })
    }
}
