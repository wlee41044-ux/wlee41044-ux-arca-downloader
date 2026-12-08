package io.github.arcadownloader.viewer

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.AiZip
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 다른 AI 앱(ChatGPT·Gemini·Claude 등)으로 번역:
 * 1) 책 쪽들 + 작업 지시서를 ZIP 으로 만들어 공유 → 2) AI 가 돌려준 ZIP 을 가져와 쪽을 맞춰 미리 보기 → 3) 고른 쪽만 번역본으로 적용.
 * 화면을 나가도 계속되게 앱 범위에서 돌림.
 */
object AiZipExchange {
    private const val TAG = "AiZip"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class Export(
        /** 책 이름 (여러 권이면 "n권") */
        val title: String,
        val done: Int = 0,
        val total: Int = 0,
        val message: String = "준비 중…",
        val zips: List<File> = emptyList(),
        /** 못 만든 책: 이름 → 이유 */
        val errors: List<String> = emptyList(),
        val finished: Boolean = false,
    )

    /** 지금(또는 마지막) 내보내기 */
    val export = MutableStateFlow<Export?>(null)
    private var exportJob: Job? = null

    private fun exportDir(app: ArcaApp) = File(app.cacheDir, "ai-zip")

    /** 책들([archiveIds], 차례로)을 [chunk] 쪽씩 나눠 ZIP 으로 (0 = 책마다 하나) */
    fun startExport(app: ArcaApp, archiveIds: List<Long>, chunk: Int) {
        exportJob?.cancel()
        exportJob = scope.launch {
            val dao = app.database.archiveDao()
            val posts = archiveIds.mapNotNull { dao.get(it) }
            if (posts.isEmpty()) return@launch
            val books = posts.map { it to dao.images(it.id).filter { img -> !FileNames.isVideo(img.fileName) }.sortedBy { img -> img.idx } }
            var st = Export(if (posts.size == 1) posts[0].title else "${posts.size}권", total = books.sumOf { it.second.size })
            export.value = st
            val out = exportDir(app).apply { deleteRecursively(); mkdirs() }
            val work = File(out, "src")
            var base = 0
            try {
                for ((bi, pair) in books.withIndex()) {
                    val (post, pages) = pair
                    val label = if (books.size > 1) "[${bi + 1}/${books.size}] " else ""
                    work.deleteRecursively(); work.mkdirs()
                    try {
                        if (pages.isEmpty()) throw IOException("쪽이 없어요")
                        val fetch = PageFetch(app, post)
                        val viewDir = ViewCache.dir(app, post.id)
                        val ranges = AiZip.chunks(pages.size, chunk)
                        for ((pi, range) in ranges.withIndex()) {
                            val zip = File(out, AiZip.zipName(post.title, pi + 1, ranges.size)).let { z ->
                                // 같은 이름(제목이 같은 책)이면 번호를 붙임
                                if (z.exists()) File(out, z.nameWithoutExtension + "_" + post.id + ".zip") else z
                            }
                            val names = linkedMapOf<String, Long>()
                            ZipOutputStream(zip.outputStream().buffered()).use { zo ->
                                zo.putNextEntry(ZipEntry(AiZip.PROMPT_FILE))
                                zo.write(AiZip.prompt(post.title, range.count(), range.first + 1, range.last + 1, pi + 1, ranges.size).toByteArray())
                                zo.closeEntry()
                                for (i in range) {
                                    val img = pages[i]
                                    st = st.copy(done = base + i, message = "$label${post.title.take(30)} ${i + 1}쪽 받는 중"); export.value = st
                                    val file = File(viewDir, img.fileName).takeIf { it.isFile } ?: File(work, img.fileName).takeIf { it.isFile }
                                        ?: fetch.get(img, work)
                                    val name = AiZip.pageName(i + 1, img.fileName)
                                    names[name] = img.id
                                    zo.putNextEntry(ZipEntry(name))
                                    file.inputStream().use { it.copyTo(zo) }
                                    zo.closeEntry()
                                    if (file.parentFile == work) file.delete()
                                }
                                zo.putNextEntry(ZipEntry(AiZip.MANIFEST))
                                zo.write(AiZip.manifest(post.id, post.title, names).toByteArray())
                                zo.closeEntry()
                            }
                            st = st.copy(zips = st.zips + zip); export.value = st
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "내보내기 실패 ${post.id}", e)
                        st = st.copy(errors = st.errors + "${post.title.take(30)}: ${e.message ?: e.javaClass.simpleName}")
                        export.value = st
                    }
                    base += pages.size
                }
                export.value = st.copy(done = st.total, finished = true, message = "다 만들었어요")
            } catch (e: CancellationException) {
                export.value = null
                throw e
            } finally {
                work.deleteRecursively()
            }
        }
    }

    fun cancelExport(app: ArcaApp) {
        exportJob?.cancel()
        export.value = null
        exportDir(app).deleteRecursively()
    }

    // ---- 가져오기 ----

    /** 돌려받은 ZIP 에서 꺼낸 그림 하나: 쪽 번호와 파일 */
    data class Incoming(val pageNo: Int, val file: File)

    /** 미리 보기 한 줄: 맞춘 쪽 */
    data class Match(val pageNo: Int, val image: ArchiveImage, val file: File)

    data class Import(
        val archiveId: Long?,
        val title: String,
        val incoming: List<Incoming>,
        val matches: List<Match> = emptyList(),
        /** 쪽 번호를 못 읽었거나 책에 없는 쪽 번호인 그림 수 */
        val unmatched: Int = 0,
        val missingPages: Int = 0,
    )

    private fun importDir(app: ArcaApp) = File(app.cacheDir, "ai-import")

    /** ZIP 을 풀어 쪽 번호를 읽음 (manifest 가 있으면 어느 책인지도) */
    suspend fun readZip(app: ArcaApp, uri: Uri): Import = withContext(Dispatchers.IO) {
        val dir = importDir(app).apply { deleteRecursively(); mkdirs() }
        var manifest: AiZip.Manifest? = null
        val incoming = mutableListOf<Incoming>()
        var total = 0L
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("파일을 열 수 없어요")
        ZipInputStream(input.buffered()).use { zin ->
            var n = 0
            while (true) {
                val e = zin.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name
                val base = name.substringAfterLast('/').substringAfterLast('\\')
                if (base.startsWith(".") || name.startsWith("__MACOSX")) continue
                if (++n > 3000) throw IOException("파일이 너무 많아요")
                when {
                    base.equals(AiZip.MANIFEST, ignoreCase = true) -> manifest = AiZip.parseManifest(zin.readBytes().decodeToString())
                    AiZip.isImage(base) -> {
                        val no = AiZip.pageNo(base) ?: continue
                        val f = File(dir, "%04d_%d.%s".format(no, n, base.substringAfterLast('.', "jpg").lowercase()))
                        f.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = zin.read(buf)
                                if (r < 0) break
                                total += r
                                if (total > 3L * 1024 * 1024 * 1024) throw IOException("ZIP 이 너무 커요")
                                out.write(buf, 0, r)
                            }
                        }
                        incoming += Incoming(no, f)
                    }
                }
            }
        }
        if (incoming.isEmpty()) throw IOException("ZIP 안에 쪽 그림(p001.jpg 같은 이름)이 없어요")
        // 같은 쪽 번호가 여러 개면 나중 것
        val dedup = incoming.groupBy { it.pageNo }.map { it.value.last() }.sortedBy { it.pageNo }
        val m = manifest
        val base = Import(m?.archiveId, m?.title.orEmpty(), dedup)
        if (m != null && app.database.archiveDao().get(m.archiveId) != null) match(app, base, m.archiveId, m.pages) else base.copy(archiveId = null)
    }

    /** 책을 정해 쪽 맞추기 (manifest 의 쪽 ID 가 있으면 그걸, 없으면 책 안 순서) */
    suspend fun match(app: ArcaApp, imp: Import, archiveId: Long, ids: Map<Int, Long> = emptyMap()): Import = withContext(Dispatchers.IO) {
        val dao = app.database.archiveDao()
        val post = dao.get(archiveId)
        val pages = dao.images(archiveId).filter { !FileNames.isVideo(it.fileName) }.sortedBy { it.idx }
        val byId = pages.associateBy { it.id }
        val matches = imp.incoming.mapNotNull { inc ->
            val img = ids[inc.pageNo]?.let { byId[it] } ?: pages.getOrNull(inc.pageNo - 1)
            img?.let { Match(inc.pageNo, it, inc.file) }
        }
        imp.copy(
            archiveId = archiveId, title = post?.title ?: imp.title, matches = matches,
            unmatched = imp.incoming.size - matches.size,
            missingPages = pages.size - matches.map { it.image.id }.toSet().size,
        )
    }

    /** 고른 쪽을 번역본으로 (그 쪽의 AI 역식 결과는 덮어씀) */
    suspend fun apply(app: ArcaApp, archiveId: Long, chosen: List<Match>): Int = withContext(Dispatchers.IO) {
        var n = 0
        for (m in chosen) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(m.file.path, bounds)
            if (bounds.outWidth <= 0) continue
            val dir = File(app.filesDir, "translations/a$archiveId").apply { mkdirs() }
            m.file.copyTo(File(dir, "${m.image.id}.jpg"), overwrite = true)
            runCatching { Translations.makeThumb(app, archiveId, m.image.id) }
            n++
        }
        Translations.version.value++
        n
    }

    fun discardImport(app: ArcaApp) = importDir(app).deleteRecursively()
}
