package io.github.arcadownloader.source

import android.content.Context
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.arcadownloader.core.ArcaApi
import io.github.arcadownloader.download.ArcaAccount
import io.github.arcadownloader.download.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONTokener

/**
 * 아카라이브 로그인 상태. 아카라이브는 비로그인 접속이면 접속한 나라를 보고 일부 글을 막고(HTTP 451),
 * 로그인하면 계정의 "국가 및 지역" 설정을 따른다 → 막힌 글만 사용자의 계정으로 연다.
 * 로그인은 앱 안 웹뷰로 하고 쿠키는 웹뷰 쿠키 저장소에만 둔다 (비밀번호는 앱이 모름).
 */
object ArcaSession {
    const val LOGIN_URL = "${ArcaApi.ROOT}/u/login"
    const val HOME_URL = "${ArcaApi.ROOT}/"

    /** 로그인했는지: 로그아웃 링크가 있으면 in, 로그인 링크만 있으면 out, 모르면 ? */
    const val CHECK_JS = "(function(){var q=function(s){return !!document.querySelector(s)};" +
        "return q('a[href*=\"/u/logout\"],form[action*=\"/u/logout\"]')?'in':(q('a[href*=\"/u/login\"],form[action*=\"/u/login\"]')||location.pathname.indexOf('/u/login')===0?'out':'?')})()"

    private fun prefs(context: Context) = context.getSharedPreferences("arca-session", Context.MODE_PRIVATE)

    fun isLoggedIn(context: Context): Boolean =
        prefs(context).getBoolean("in", false) && !WebCookies.manager()?.getCookie(ArcaApi.ROOT).isNullOrBlank()

    fun setLoggedIn(context: Context, value: Boolean) = prefs(context).edit().putBoolean("in", value).apply()

    fun logout(context: Context) {
        setLoggedIn(context, false)
        WebCookies.clear(listOf(ArcaApi.ROOT), ".arca.live")
    }

    /** 막힌 글을 열 때 쓸 계정 (로그인 안 했으면 null) */
    suspend fun account(context: Context, base: OkHttpClient): ArcaAccount? = withContext(Dispatchers.Main) {
        if (!isLoggedIn(context)) return@withContext null
        // 로그인한 웹뷰와 같은 브라우저로 보이게
        val ua = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault(Http.USER_AGENT)
        ArcaAccount(base.newBuilder().cookieJar(WebCookies.Jar()).build(), ua) { open(context.applicationContext, it) }
    }

    /** 로그인한 웹뷰로 글을 열어 페이지를 꺼냄 (화면 없이). 못 열면 null */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private suspend fun open(context: Context, url: String): ArcaAccount.Page? = withContext(Dispatchers.Main) {
        val web = runCatching { WebView(context) }.getOrNull() ?: return@withContext null
        var status = 0
        var dead = false
        try {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            // 사진은 다운로더가 따로 받음 (여기서는 주소만 필요)
            web.settings.blockNetworkImage = true
            web.settings.mediaPlaybackRequiresUserGesture = true
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    request.url.scheme != "https" && request.url.scheme != "http"

                // Cloudflare 확인 중에는 403·503 이 먼저 오고 저절로 넘어가므로, 끝난 답만 기억
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                    if (request.isForMainFrame && errorResponse.statusCode in listOf(404, 410, 451)) status = errorResponse.statusCode
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) dead = true
                }

                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    dead = true
                    return true
                }
            }
            web.layout(0, 0, 1080, 2200)
            web.onResume()
            web.loadUrl(url)
            withTimeoutOrNull(40_000) {
                while (true) {
                    delay(500)
                    if (dead) return@withTimeoutOrNull null
                    if (status != 0) return@withTimeoutOrNull ArcaAccount.Page(status, "")
                    val html = eval(web, PAGE_JS)
                    if (html.isNotEmpty()) return@withTimeoutOrNull ArcaAccount.Page(200, html)
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } finally {
            runCatching { web.stopLoading(); web.destroy() }
        }
    }

    /** 본문이 다 그려졌으면 페이지 전체, 아니면 빈 글 */
    private const val PAGE_JS = "(function(){return document.readyState!=='loading'&&document.querySelector('.article-body,.article-content,.fr-view')?document.documentElement.outerHTML:''})()"

    private suspend fun eval(web: WebView, js: String): String = suspendCancellableCoroutine { cont ->
        web.evaluateJavascript(js) { v ->
            val s = runCatching { JSONTokener(v ?: "").nextValue() as? String }.getOrNull().orEmpty()
            if (cont.isActive) cont.resumeWith(Result.success(s))
        }
    }
}
