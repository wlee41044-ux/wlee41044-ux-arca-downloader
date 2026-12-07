package io.github.arcadownloader.download

import android.content.Context
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.MediaCandidate
import io.github.arcadownloader.core.UrlExtractor
import io.github.arcadownloader.core.ZipImport
import io.github.arcadownloader.data.PostEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * 다른 사이트에서 [다운로드]/[Download] 를 눌러 잡은 파일 → 대기열 항목.
 * 받을 주소와 웹뷰 쿠키·User-Agent 는 글 주소("upload:site:<토큰>")에 넣지 않고 앱 내부 파일(filesDir/site-jobs/<토큰>.json)에 두고,
 * 다 받으면 지운다 (쿠키가 기록에 남지 않게). 받는 건 다른 링크처럼 DownloadService 가 차례로 (화면을 나가도 계속).
 */
object SiteJobs {
    data class Job(
        val url: String,
        val userAgent: String?,
        val referer: String?,
        val cookie: String?,
        val fileName: String,
        val title: String,
        /** 브라우저 안에서 만든 파일(blob:/data:)을 화면에서 이미 꺼내 둔 경로 — 있으면 받지 않고 이걸 씀 */
        val local: String? = null,
    )

    private fun dir(context: Context) = File(context.filesDir, "site-jobs")
    private fun file(context: Context, postUrl: String) = File(dir(context), postUrl.removePrefix(UrlExtractor.SITE_PREFIX).filter { it.isLetterOrDigit() } + ".json")

    /** 대기열에 넣기. 넣은 글 ID */
    suspend fun enqueue(app: ArcaApp, job: Job): Long {
        val token = System.currentTimeMillis().toString() + (1000..9999).random()
        val postUrl = UrlExtractor.SITE_PREFIX + token
        withContext(Dispatchers.IO) {
            dir(app).mkdirs()
            file(app, postUrl).writeText(
                JSONObject()
                    .put("url", job.url).put("ua", job.userAgent).put("ref", job.referer).put("cookie", job.cookie)
                    .put("name", job.fileName).put("title", job.title).put("local", job.local)
                    .toString(),
            )
        }
        val id = app.database.postDao().insert(PostEntity(url = postUrl, title = job.title))
        DownloadService.start(app)
        return id
    }

    private fun load(context: Context, postUrl: String): Job? = runCatching {
        val o = JSONObject(file(context, postUrl).readText())
        Job(
            o.getString("url"), o.optString("ua").ifEmpty { null }, o.optString("ref").ifEmpty { null },
            o.optString("cookie").ifEmpty { null }, o.getString("name"), o.optString("title"),
            o.optString("local").ifEmpty { null },
        )
    }.getOrNull()

    /** 이미 꺼내 둔 파일이면 받기 폴더로 옮김 (true). 받아야 하면 false */
    suspend fun takeLocal(context: Context, postUrl: String, dir: File): Boolean = withContext(Dispatchers.IO) {
        val job = load(context, postUrl) ?: return@withContext false
        val src = job.local?.let(::File) ?: return@withContext false
        if (!src.isFile) throw IOException("꺼내 둔 파일이 없어요. 사이트에서 다시 [다운로드] 를 눌러 주세요")
        dir.mkdirs()
        val out = File(dir, FileNames.uploadName(1, 1, job.fileName, null))
        if (!src.renameTo(out)) { src.copyTo(out, overwrite = true); src.delete() }
        true
    }

    /** 받을 것 (PostDownloader 가 다른 사이트처럼 받음) */
    fun postInfo(context: Context, postUrl: String): PostInfo {
        val job = load(context, postUrl) ?: throw IOException("받을 정보가 없어요. 사이트에서 다시 [다운로드] 를 눌러 주세요")
        return PostInfo(
            title = job.title.ifBlank { job.fileName.substringBeforeLast('.') },
            channel = UrlExtractor.SITE_CHANNEL,
            files = listOf(MediaCandidate(job.url, fileName = FileNames.uploadName(1, 1, job.fileName, null))),
            referer = job.referer ?: job.url,
            fromApi = true,
            headers = buildMap {
                job.userAgent?.let { put("User-Agent", it) }
                job.cookie?.let { put("Cookie", it) }
                put("Accept", "*/*")
            },
        )
    }

    /** 다 받은 뒤: ZIP 은 풀어서 사진·영상만 "번호_이름"으로 남기고, 받을 정보 파일은 지움. 남은 파일 수 */
    suspend fun afterDownload(context: Context, postUrl: String, dir: File): Int = withContext(Dispatchers.IO) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }?.sortedBy { it.name }.orEmpty()
        val out = mutableListOf<Pair<String?, File>>()
        for (f in files) {
            if (ZipImport.isZip(f.name, null) || looksLikeZip(f)) {
                out += ZipUnpack.media(f, File(dir, "unzip-${f.name}"), f.name).map { it.first to it.second }
                f.delete()
            } else out += f.name.substringAfter('_', f.name) to f
        }
        if (out.isEmpty()) throw IOException("ZIP 안에 사진·영상이 없어요")
        val tmp = out.mapIndexed { k, (name, f) ->
            File(dir, "tmp-$k").also { t -> if (!f.renameTo(t)) { f.copyTo(t, overwrite = true); f.delete() } } to name
        }
        tmp.forEachIndexed { k, (t, name) -> t.renameTo(File(dir, FileNames.uploadName(k + 1, tmp.size, name, null))) }
        dir.listFiles()?.filter { it.isDirectory }?.forEach { it.deleteRecursively() }
        file(context, postUrl).delete()
        tmp.size
    }
}

/** 이름에 .zip 이 없어도 내용이 ZIP 인지 (PK\u0003\u0004) */
private fun looksLikeZip(f: File): Boolean = runCatching {
    f.inputStream().use { val b = ByteArray(4); it.read(b) == 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte() }
}.getOrDefault(false)

/** ZIP 에서 사진·영상만 꺼내기 (직접 올리기·사이트 받기 공용) */
object ZipUnpack {
    /**
     * 사람이 보는 순서(폴더 → 이름, 숫자 크기)로 꺼내 (원래 이름, 파일) 목록. 이름이 UTF-8 이 아니면(윈도우 한글 ZIP) CP949 로 다시 읽음.
     * 경로는 쓰지 않으니 ZIP 밖으로 새지 않음.
     */
    fun media(zip: File, dir: File, label: String): List<Pair<String, File>> {
        val charsets = listOf("UTF-8", "x-windows-949", "EUC-KR", "ISO-8859-1").mapNotNull { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() }
        var lastError: Exception? = null
        for (cs in charsets) {
            try {
                java.util.zip.ZipFile(zip, cs).use { zf ->
                    val entries = zf.entries().toList()
                        .filter { ZipImport.keep(it.name, it.isDirectory) }
                        .sortedWith(compareBy(ZipImport.order) { it.name })
                    dir.mkdirs()
                    return entries.mapIndexed { k, e ->
                        val out = File(dir, "e$k")
                        zf.getInputStream(e).use { src -> out.outputStream().use { src.copyTo(it, 256 * 1024) } }
                        ZipImport.baseName(e.name) to out
                    }
                }
            } catch (e: IllegalArgumentException) {
                lastError = e
                dir.deleteRecursively()
            } catch (e: java.util.zip.ZipException) {
                throw IOException("$label: ZIP 을 풀 수 없어요 (암호가 걸렸거나 깨진 파일)")
            }
        }
        throw IOException("$label: ZIP 을 풀 수 없어요 (${lastError?.message})")
    }
}
