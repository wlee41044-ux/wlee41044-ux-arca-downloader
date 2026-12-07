package io.github.arcadownloader.download

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object Http {
    /** 안드로이드 크롬 User-Agent */
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; SM-S921N) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0.0.0 Mobile Safari/537.36"

    fun createClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .cookieJar(MemoryCookieJar())
        .build()

    fun pageRequest(url: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
        .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")
        .build()

    /** 아카라이브 앱 API 요청 (gallery-dl 방식) */
    fun apiRequest(url: String, deviceToken: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", io.github.arcadownloader.core.ArcaApi.USER_AGENT)
        .header("X-Device-Token", deviceToken)
        .header("Accept", "application/json")
        .build()

    /** 이미지/영상 요청: Referer = 게시글 주소?p=1, User-Agent = 앱 API 와 같은 값 */
    fun mediaRequest(url: String, referer: String, method: String = "GET", headers: Map<String, String> = emptyMap()): Request =
        Request.Builder()
            .url(url)
            .method(method, null)
            .header("User-Agent", io.github.arcadownloader.core.ArcaApi.USER_AGENT)
            .header("Referer", referer)
            .header("Accept", "image/avif,image/webp,image/apng,image/*,video/*,*/*;q=0.8")
            .header("Accept-Language", "ko-KR,ko;q=0.9")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()

    /** 일반 브라우저처럼 보내는 요청 (트위터/테라박스 API) */
    fun browserRequest(url: String, referer: String? = null, accept: String = "application/json, text/plain, */*"): Request =
        Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", accept)
            .header("Accept-Language", "ko-KR,ko;q=0.9,en-US;q=0.8,en;q=0.7")
            .apply { referer?.let { header("Referer", it) } }
            .build()

    /** 앱이 켜져 있는 동안만 쿠키 유지 (게시글 → 이미지 요청에 같은 쿠키를 보내기 위함) */
    private class MemoryCookieJar : CookieJar {
        private val store = mutableMapOf<String, MutableMap<String, Cookie>>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            for (c in cookies) store.getOrPut(c.domain) { mutableMapOf() }[c.name] = c
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            return store.values.flatMap { it.values }.filter { it.expiresAt > now && it.matches(url) }
        }
    }
}
