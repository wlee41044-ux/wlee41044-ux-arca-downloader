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

    /** 이미지 주소(공유된 글자)를 받아서 붙임 */
    suspend fun addUrl(context: Context, url: String): File = withContext(Dispatchers.IO) {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36").build()
        (context.applicationContext as StickerApp).http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("받지 못했어요 (${res.code})")
            val type = res.body?.contentType()
            if (type?.type != "image") throw IOException("사진 주소가 아니에요")
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType("${type.type}/${type.subtype}")
            val d = dir(context).apply { mkdirs() }
            val out = File(d, StickerBook.fileName(System.currentTimeMillis(), 0, ext))
            res.body!!.byteStream().use { src -> out.outputStream().use { src.copyTo(it) } }
            refresh(context)
            out
        }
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
