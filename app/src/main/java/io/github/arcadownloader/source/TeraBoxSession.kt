package io.github.arcadownloader.source

import android.webkit.CookieManager
import io.github.arcadownloader.core.TeraBox
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * 테라박스 로그인 상태. 로그인은 앱 안 웹뷰로 하고, 쿠키는 웹뷰 쿠키 저장소(CookieManager)에 그대로 둔다.
 * 테라박스 요청은 그 쿠키를 함께 보낸다.
 */
object TeraBoxSession {
    /** 첫 화면에서 로그인 버튼을 눌러 로그인 */
    /** 로그인 화면 주소. 없으면(404 등) HOME_URL 로 */
    const val LOGIN_URL = "${TeraBox.BASE}/login"
    const val HOME_URL = "${TeraBox.BASE}/"

    /** 로그인 웹뷰는 PC 화면이 기본 (모바일 화면은 앱 설치 안내만 크게 나와서 로그인 버튼을 찾기 어려움) */
    const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val COOKIE_URLS = listOf(TeraBox.BASE, "https://terabox.com", "https://www.1024terabox.com", "https://www.terabox.app")

    private fun manager(): CookieManager? = runCatching { CookieManager.getInstance() }.getOrNull()

    /** 로그인 쿠키(ndus)가 있나 */
    fun isLoggedIn(): Boolean = manager()?.getCookie(TeraBox.BASE)?.contains("ndus=") == true

    fun logout() {
        val cm = manager() ?: return
        for (u in COOKIE_URLS) {
            val raw = cm.getCookie(u) ?: continue
            for (name in raw.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }) {
                for (domain in listOf("", "; Domain=.terabox.com")) {
                    cm.setCookie(u, "$name=; Max-Age=0; Path=/$domain")
                }
            }
        }
        cm.flush()
    }

    /** 웹뷰 쿠키를 쓰는 OkHttp 클라이언트 */
    fun client(base: OkHttpClient): OkHttpClient = base.newBuilder().cookieJar(WebViewCookieJar()).build()

    private class WebViewCookieJar : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val raw = manager()?.getCookie(url.toString()) ?: return emptyList()
            return raw.split(';').mapNotNull { part ->
                val name = part.substringBefore('=').trim()
                val value = part.substringAfter('=', "").trim()
                if (name.isEmpty()) null
                else runCatching { Cookie.Builder().name(name).value(value).domain(url.host).path("/").build() }.getOrNull()
            }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val cm = manager() ?: return
            // 로그인 쿠키(ndus)는 덮어쓰지 않는다 (공유 페이지가 빈 값으로 지우는 일 방지)
            for (c in cookies) if (c.name != "ndus") cm.setCookie(url.toString(), c.toString())
        }
    }
}
