package io.github.arcadownloader.source

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/** 앱 안 웹뷰로 로그인한 쿠키를 함께 쓰기. 쿠키는 웹뷰 쿠키 저장소(CookieManager)에만 있고 기록·로그에 남기지 않음 */
object WebCookies {
    fun manager(): CookieManager? = runCatching { CookieManager.getInstance() }.getOrNull()

    /** 이 주소들의 쿠키를 모두 지움 */
    fun clear(urls: List<String>, domain: String) {
        val cm = manager() ?: return
        for (u in urls) {
            val raw = cm.getCookie(u) ?: continue
            for (name in raw.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }) {
                for (d in listOf("", "; Domain=$domain")) cm.setCookie(u, "$name=; Max-Age=0; Path=/; Secure$d")
            }
        }
        cm.flush()
    }

    /** 웹뷰 쿠키를 쓰는 OkHttp 쿠키 저장소. [keep] = 응답이 덮어쓰지 못하게 할 쿠키 이름 */
    class Jar(private val keep: Set<String> = emptySet()) : CookieJar {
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
            for (c in cookies) if (c.name !in keep) cm.setCookie(url.toString(), c.toString())
        }
    }
}
