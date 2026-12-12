package io.github.arcadownloader.stickers

import android.content.Context
import android.net.Uri
import io.github.arcadownloader.core.StickerBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 짤 스티커북 저장소: filesDir/stickers/ 안의 파일이 곧 스티커 (이름 순 = 붙인 순).
 * 책은 한 권뿐이라 DB 없이 폴더만 씀.
 */
object StickerStore {
    private val _items = MutableStateFlow<List<File>>(emptyList())
    val items: StateFlow<List<File>> = _items

    fun dir(context: Context) = File(context.filesDir, "stickers")

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        _items.value = dir(context).listFiles()?.filter { it.isFile && !it.name.startsWith(".") }?.sortedBy { it.name }.orEmpty()
    }

    /** 공유받은 사진들을 붙임. 새로 붙은 파일들을 돌려줌 */
    suspend fun addUris(context: Context, uris: List<Uri>): List<File> = withContext(Dispatchers.IO) {
        val cr = context.contentResolver
        val now = System.currentTimeMillis()
        val d = dir(context).apply { mkdirs() }
        val added = uris.mapIndexedNotNull { i, uri ->
            runCatching {
                val mime = cr.getType(uri)
                if (mime != null && !mime.startsWith("image/")) return@runCatching null
                val ext = mime?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                    ?: uri.lastPathSegment?.substringAfterLast('.', "")?.takeIf { it.length in 2..5 }
                val out = File(d, StickerBook.fileName(now, i, ext))
                val input = cr.openInputStream(uri) ?: return@runCatching null
                input.use { src -> out.outputStream().use { src.copyTo(it) } }
                if (out.length() == 0L) { out.delete(); null } else out
            }.getOrNull()
        }
        refresh(context)
        added
    }

    const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    /** 공유받은 주소: 사진이면 바로 붙인 파일, 웹 페이지면 그 페이지의 사진 주소들 */
    sealed interface UrlResult {
        data class Image(val file: File) : UrlResult
        data class Page(val urls: List<String>, val referer: String, val ua: String = UA) : UrlResult
    }

    suspend fun fromUrl(context: Context, url: String): UrlResult = withContext(Dispatchers.IO) {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", UA).build()
        (context.applicationContext as StickerApp).http.newCall(req).execute().use { res ->
            val type = res.body?.contentType()
            if (res.isSuccessful && type?.type == "image") {
                val out = save(context, res, 0)
                refresh(context)
                return@use UrlResult.Image(out)
            }
            val body = res.body?.string().orEmpty()
            if (io.github.arcadownloader.core.CloudflareDetector.isChallenge(res.code, res.header("cf-mitigated"), body))
                throw IOException("이 사이트는 앱이 직접 못 읽어요. 사진을 꾹 눌러 [이미지 공유]로 보내 주세요")
            if (!res.isSuccessful) throw IOException("받지 못했어요 (${res.code})")
            UrlResult.Page(io.github.arcadownloader.core.PageImages.extract(body, res.request.url.toString()), res.request.url.toString())
        }
    }

    /**
     * 아카라이브 글: 브라우저로 열면 Cloudflare 에 막혀서, 메인 앱처럼 아카 앱 API(gallery-dl 방식)로 글 내용을 받아
     * 사진·움짤(gif)·아카콘 주소를 뽑음. 받을 때도 같은 User-Agent + 글 주소 Referer.
     */
    suspend fun fromArca(context: Context, url: String): UrlResult.Page = withContext(Dispatchers.IO) {
        val ref = io.github.arcadownloader.core.ArcaApi.parsePostUrl(url) ?: throw IOException("아카라이브 글 주소가 아니에요")
        val prefs = context.getSharedPreferences("arca", Context.MODE_PRIVATE)
        val token = prefs.getString("device_token", null)
            ?: io.github.arcadownloader.core.ArcaApi.newDeviceToken().also { prefs.edit().putString("device_token", it).apply() }
        val req = okhttp3.Request.Builder().url(io.github.arcadownloader.core.ArcaApi.articleApiUrl(ref.id))
            .header("User-Agent", io.github.arcadownloader.core.ArcaApi.USER_AGENT)
            .header("X-Device-Token", token)
            .header("Accept", "application/json")
            .build()
        val (code, body) = (context.applicationContext as StickerApp).http.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
        if (code == 429) throw IOException("아카라이브가 잠시 막았어요. 1~2분 뒤 다시 공유해 주세요")
        if (code == 404) throw IOException("글이 없거나 지워졌어요")
        if (code != 200) throw IOException("아카라이브 글을 못 읽었어요 (${code}) ${io.github.arcadownloader.core.ArcaApi.errorMessage(body).orEmpty()}")
        val article = io.github.arcadownloader.core.ArcaApi.parseArticle(body)
        val files = io.github.arcadownloader.core.ArcaApi.extractFiles(article.content, includeEmoticons = true)
        // 영상은 움짤(gif) 원본이 있을 때만 (짤은 사진만 붙임)
        val urls = files.map { it.gifCheckUrl ?: it.url }.distinct()
        UrlResult.Page(urls, io.github.arcadownloader.core.ArcaApi.referer(article.boardSlug ?: ref.channel, ref.id), io.github.arcadownloader.core.ArcaApi.USER_AGENT)
    }

    private fun save(context: Context, res: okhttp3.Response, i: Int): File {
        val type = res.body!!.contentType()
        val ext = type?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType("${it.type}/${it.subtype}") }
            ?: res.request.url.encodedPath.substringAfterLast('.', "").takeIf { it.length in 2..5 }
        val d = dir(context).apply { mkdirs() }
        val out = File(d, StickerBook.fileName(System.currentTimeMillis(), i, ext))
        res.body!!.byteStream().use { src -> out.outputStream().use { src.copyTo(it) } }
        return out
    }

    /** 웹 페이지에서 고른 사진 주소들을 받아 차례로 붙임 (사진이 아닌 것·실패한 것은 건너뜀) */
    suspend fun addUrls(context: Context, urls: List<String>, referer: String, ua: String = UA, progress: (Int) -> Unit = {}): List<File> = withContext(Dispatchers.IO) {
        val http = (context.applicationContext as StickerApp).http
        val out = mutableListOf<File>()
        for ((i, u) in urls.withIndex()) {
            progress(i)
            runCatching {
                val cookie = runCatching { android.webkit.CookieManager.getInstance().getCookie(u) }.getOrNull()
                val req = okhttp3.Request.Builder().url(u).header("User-Agent", ua).header("Referer", referer)
                    .apply { if (!cookie.isNullOrBlank()) header("Cookie", cookie) }.build()
                http.newCall(req).execute().use { res ->
                    if (res.isSuccessful && res.body?.contentType()?.type == "image") out += save(context, res, i)
                }
            }
        }
        refresh(context)
        out
    }

    /** 앱 안 파일들(받은 사진·ZIP 에서 꺼낸 사진)을 한 장씩 붙임. 사진이 아닌 것은 건너뜀 */
    suspend fun addLocal(context: Context, files: List<File>): List<File> = withContext(Dispatchers.IO) {
        val d = dir(context).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val out = mutableListOf<File>()
        for (f in files) {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            val mime = o.outMimeType ?: continue
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: f.extension.ifBlank { null }
            val i = out.size
            val dst = File(d, StickerBook.fileName(now + i / 1000, i, ext))
            f.copyTo(dst, overwrite = true)
            out += dst
        }
        refresh(context)
        out
    }

    suspend fun removeAll(context: Context, files: List<File>) = withContext(Dispatchers.IO) {
        val d = dir(context)
        for (f in files) if (f.parentFile == d) f.delete()
        refresh(context)
    }

    suspend fun remove(context: Context, file: File) = withContext(Dispatchers.IO) {
        if (file.parentFile == dir(context)) file.delete()
        refresh(context)
    }
}
