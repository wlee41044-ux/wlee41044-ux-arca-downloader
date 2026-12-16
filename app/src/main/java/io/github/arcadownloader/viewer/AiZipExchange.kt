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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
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
        /** 이미지 시트로 만든 경우: 묶음마다 시트 그림들 + 지시문 */
        val sets: List<SheetSet> = emptyList(),
    )

    /** 한 번에 AI 앱에 보낼 시트 묶음 (최대 5장) */
    data class SheetSet(val label: String, val files: List<File>, val prompt: String)

    /** 지금(또는 마지막) 내보내기 */
    val export = MutableStateFlow<Export?>(null)
    internal var exportJob: Job? = null

    internal fun exportDir(app: ArcaApp) = File(app.cacheDir, "ai-zip")

    // ---- 만든 번역 파일 보관: 책마다 filesDir/ai-out/<책ID>/ (지울 때까지 남음, 다른 책을 만들어도 그대로) ----

    /** 책 하나로 만든 것: ZIP 들 또는 이미지 시트 묶음들 */
    data class Made(val archiveId: Long, val title: String, val sheet: Boolean, val time: Long, val files: List<File>, val sets: List<SheetSet>)

    /** 만든 번역 파일 목록 (최근 것부터). null = 아직 안 읽음 */
    val made = MutableStateFlow<List<Made>?>(null)

    private fun outRoot(app: ArcaApp) = File(app.filesDir, "ai-out")
    /** 만드는 중인 책의 임시 폴더 (다 만들면 ai-out/<책ID> 로 바꿔 끼움) */
    internal fun tmpDir(app: ArcaApp, id: Long) = File(outRoot(app), ".tmp-$id").apply { deleteRecursively(); mkdirs() }

    /** 다 만든 책: 임시 폴더를 제자리로 옮기고 정보를 적음 (같은 책의 예전 것은 바꿈) */
    internal fun saveMade(app: ArcaApp, id: Long, title: String, sheet: Boolean, tmp: File, files: List<File>, sets: List<SheetSet>) {
        val dir = File(outRoot(app), id.toString())
        dir.deleteRecursively()
        if (!tmp.renameTo(dir)) { tmp.copyRecursively(dir, overwrite = true); tmp.deleteRecursively() }
        val o = org.json.JSONObject()
            .put("title", title).put("sheet", sheet).put("time", System.currentTimeMillis())
            .put("files", org.json.JSONArray(files.map { it.name }))
            .put("sets", org.json.JSONArray(sets.map { s ->
                org.json.JSONObject().put("label", s.label).put("prompt", s.prompt).put("files", org.json.JSONArray(s.files.map { it.name }))
            }))
        File(dir, "info.json").writeText(o.toString())
        loadMade(app)
    }

    fun loadMade(app: ArcaApp) {
        val list = outRoot(app).listFiles()?.mapNotNull { dir ->
            val id = dir.name.toLongOrNull() ?: return@mapNotNull null
            runCatching {
                val o = org.json.JSONObject(File(dir, "info.json").readText())
                fun names(a: org.json.JSONArray) = (0 until a.length()).map { File(dir, a.getString(it)) }.filter { it.isFile }
                val sa = o.optJSONArray("sets") ?: org.json.JSONArray()
                Made(
                    id, o.optString("title"), o.optBoolean("sheet"), o.optLong("time"),
                    names(o.optJSONArray("files") ?: org.json.JSONArray()),
                    (0 until sa.length()).map { i -> sa.getJSONObject(i).let { s -> SheetSet(s.optString("label"), names(s.getJSONArray("files")), s.optString("prompt")) } },
                )
            }.getOrNull()
        }.orEmpty().filter { it.files.isNotEmpty() }.sortedByDescending { it.time }
        made.value = list
    }

    fun deleteMade(app: ArcaApp, id: Long) {
        File(outRoot(app), id.toString()).deleteRecursively()
        loadMade(app)
    }

    // ---- 번역 코드: 책마다 "몇 번째로 번역 맡긴 책" 번호 (N[MGTL]). filesDir/ai-zip-codes.txt 에 "책ID=번호" ----
    private val codeLock = Any()
    private fun codesFile(app: ArcaApp) = File(app.filesDir, "ai-zip-codes.txt")
    private fun readCodes(app: ArcaApp): Map<Long, Int> = codesFile(app).takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { l ->
        val (a, b) = l.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
        (a.trim().toLongOrNull() ?: return@mapNotNull null) to (b.trim().toIntOrNull() ?: return@mapNotNull null)
    }.toMap()

    /** 이 책의 번역 코드 번호 (처음이면 다음 번호를 줌, 같은 책은 늘 같은 번호) */
    fun codeFor(app: ArcaApp, archiveId: Long): Int = synchronized(codeLock) {
        val codes = readCodes(app)
        codes[archiveId] ?: ((codes.values.maxOrNull() ?: 0) + 1).also { n ->
            codesFile(app).appendText("$archiveId=$n\n")
        }
    }

    /** 백업에서 되살린 책에 예전 번호를 다시 붙임 (그 번호를 다른 책이 쓰고 있으면 그냥 둠) */
    fun restoreCode(app: ArcaApp, archiveId: Long, code: Int) = synchronized(codeLock) {
        val codes = readCodes(app)
        if (archiveId !in codes && code !in codes.values) codesFile(app).appendText("$archiveId=$code\n")
    }

    /** 번역 코드 번호 → 책 ID */
    fun bookOfCode(app: ArcaApp, code: Int): Long? = synchronized(codeLock) { readCodes(app).entries.firstOrNull { it.value == code }?.key }

    /** 책 ID → 번역 코드 번호 (없으면 null) */
    fun codeOf(app: ArcaApp, archiveId: Long): Int? = synchronized(codeLock) { readCodes(app)[archiveId] }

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
            val work = File(exportDir(app).apply { deleteRecursively(); mkdirs() }, "src")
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
                        val code = codeFor(app, post.id)
                        val out = tmpDir(app, post.id)
                        val made = mutableListOf<File>()
                        for ((pi, range) in ranges.withIndex()) {
                            val zip = File(out, AiZip.zipName(post.title, pi + 1, ranges.size, code))
                            made += zip
                            val names = linkedMapOf<String, Long>()
                            val crcs = linkedMapOf<String, Long>()
                            ZipOutputStream(zip.outputStream().buffered()).use { zo ->
                                zo.putNextEntry(ZipEntry(AiZip.PROMPT_FILE))
                                zo.write(AiZip.prompt(post.title, range.count(), range.first + 1, range.last + 1, pi + 1, ranges.size, code).toByteArray())
                                zo.closeEntry()
                                for (i in range) {
                                    val img = pages[i]
                                    st = st.copy(done = base + i, message = "$label${post.title.take(30)} ${i + 1}쪽 받는 중"); export.value = st
                                    val file = File(viewDir, img.fileName).takeIf { it.isFile } ?: File(work, img.fileName).takeIf { it.isFile }
                                        ?: try { fetch.get(img, work) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                            // 한 번 더 (잠깐 끊긴 경우)
                                            kotlinx.coroutines.delay(2000); fetch.get(img, work)
                                        }
                                    val name = AiZip.pageName(i + 1, img.fileName)
                                    names[name] = img.id
                                    zo.putNextEntry(ZipEntry(name))
                                    val crc = java.util.zip.CRC32()
                                    file.inputStream().use { input ->
                                        val buf = ByteArray(64 * 1024)
                                        while (true) {
                                            val r = input.read(buf)
                                            if (r < 0) break
                                            crc.update(buf, 0, r)
                                            zo.write(buf, 0, r)
                                        }
                                    }
                                    crcs[name] = crc.value
                                    zo.closeEntry()
                                    if (file.parentFile == work) file.delete()
                                }
                                zo.putNextEntry(ZipEntry(AiZip.MANIFEST))
                                zo.write(AiZip.manifest(post.id, post.title, names, crcs).toByteArray())
                                zo.closeEntry()
                            }
                            st = st.copy(zips = st.zips + zip); export.value = st
                        }
                        saveMade(app, post.id, post.title, sheet = false, tmp = out, files = made, sets = emptyList())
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
        outRoot(app).listFiles()?.filter { it.name.startsWith(".tmp-") }?.forEach { it.deleteRecursively() }
    }

    // ---- 가져오기 ----

    /** 돌려받은 ZIP 에서 꺼낸 그림 하나: 쪽 번호와 파일 */
    data class Incoming(val pageNo: Int, val file: File, val crc: Long = 0)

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
        /** 원본 그대로라(번역 안 됨) 뺀 쪽 수 */
        val unchanged: Int = 0,
        /** manifest 의 쪽 ID (있으면) */
        val ids: Map<Int, Long> = emptyMap(),
        /** 돌려받은 ZIP 이름의 한국어 제목(번역 코드는 뺌). 적용하면 책 제목으로 저장 */
        val koTitle: String? = null,
    )

    internal fun importDir(app: ArcaApp) = File(app.cacheDir, "ai-import")

    /** 고른 ZIP 을 풀어 쪽 번호를 읽음 (manifest 나 파일 이름으로 어느 책인지도) */
    suspend fun readZip(app: ArcaApp, uri: Uri): Import = withContext(Dispatchers.IO) {
        val dir = importDir(app).apply { deleteRecursively(); mkdirs() }
        val name = runCatching {
            app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty()
        val input = app.contentResolver.openInputStream(uri) ?: throw IOException("파일을 열 수 없어요")
        readStream(app, input, dir, name)
    }

    private suspend fun readStream(app: ArcaApp, input: java.io.InputStream, dir: File, zipName: String): Import {
        var manifest: AiZip.Manifest? = null
        val incoming = mutableListOf<Incoming>()
        var total = 0L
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
                        val crc = java.util.zip.CRC32()
                        f.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = zin.read(buf)
                                if (r < 0) break
                                total += r
                                if (total > 3L * 1024 * 1024 * 1024) throw IOException("ZIP 이 너무 커요")
                                crc.update(buf, 0, r)
                                out.write(buf, 0, r)
                            }
                        }
                        incoming += Incoming(no, f, crc.value)
                    }
                }
            }
        }
        if (incoming.isEmpty()) throw IOException("ZIP 안에 쪽 그림(p001.jpg 같은 이름)이 없어요")
        // 같은 쪽 번호가 여러 개면 나중 것
        var dedup = incoming.groupBy { it.pageNo }.map { it.value.last() }.sortedBy { it.pageNo }
        val m = manifest
        // 원본과 똑같은 쪽(번역 안 됨)은 뺌
        val before = dedup.size
        if (m != null && m.crcs.isNotEmpty()) dedup = dedup.filter { m.crcs[it.pageNo] != it.crc }
        val unchanged = before - dedup.size
        dedup.let { kept -> incoming.filter { it !in kept }.forEach { it.file.delete() } }
        val dao = app.database.archiveDao()
        // 어느 책인지: manifest → 파일 이름의 번역 코드(N[MGTL]) → 파일 이름의 제목
        val bookId = m?.archiveId?.takeIf { dao.get(it) != null }
            ?: AiZip.codeOf(zipName)?.let { bookOfCode(app, it) }?.takeIf { dao.get(it) != null }
            ?: findByTitle(app, AiZip.titleOf(zipName).ifBlank { m?.title.orEmpty() })
        val base = Import(bookId, m?.title ?: bookId?.let { dao.get(it)?.title } ?: AiZip.titleOf(zipName), dedup, unchanged = unchanged, ids = m?.pages.orEmpty(),
            koTitle = AiZip.titleOf(zipName).takeIf { AiZip.codeOf(zipName) != null && it.any { c -> c in '가'..'힣' } })
        return if (bookId != null) match(app, base, bookId, base.ids) else base
    }

    /** 제목이 같은 책 (파일 이름에 못 쓰는 글자는 빼고 비교) */
    private suspend fun findByTitle(app: ArcaApp, title: String): Long? {
        if (title.isBlank()) return null
        fun norm(s: String) = s.replace(Regex("""[\\/:*?"<>|\s_]"""), "").lowercase()
        val t = norm(title)
        return app.database.archiveDao().observeDone().first().filter { norm(it.title).take(40) == t.take(40) }.singleOrNull()?.id
    }

    // ---- 다운로드 폴더 자동 찾기 ----

    /** 다운로드 폴더를 읽을 수 있는지 (Android 11+ 는 "모든 파일 접근") */
    fun hasFileAccess(context: android.content.Context): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager()
        else androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private val autoLock = kotlinx.coroutines.sync.Mutex()

    /**
     * 다운로드 폴더(하위 3단계까지)에서 돌려받은 번역 ZIP 을 찾아 바로 적용.
     * 대상: 이름에 번역 코드(N[MGTL])가 있거나 "…_번역완료.zip" 이거나, 이 앱이 만든 이름이 아닌 최근 3일 안의 ZIP. 한 번 본 ZIP(경로·크기·시각)은 다시 안 봄.
     * 반환: 사람이 볼 결과 문구들.
     */
    suspend fun autoScan(app: ArcaApp): List<String> = autoLock.withLock {
        withContext(Dispatchers.IO) {
            if (!hasFileAccess(app)) return@withContext emptyList()
            @Suppress("DEPRECATION")
            val root = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            val seenFile = File(app.filesDir, "ai-zip-seen.txt")
            val seen = (if (seenFile.isFile) seenFile.readLines() else emptyList()).toMutableSet()
            val now = System.currentTimeMillis()
            val zips = root.walkTopDown().maxDepth(3).filter { f ->
                f.isFile && f.name.endsWith(".zip", ignoreCase = true) && f.length() in 1..(3L * 1024 * 1024 * 1024) &&
                    (AiZip.isDoneName(f.name) || (!AiZip.isExportName(f.name) && now - f.lastModified() < 3L * 24 * 3600 * 1000))
            }.sortedBy { it.lastModified() }.toList()
            val out = mutableListOf<String>()
            for (z in zips) {
                val key = "${z.path}|${z.length()}|${z.lastModified()}"
                if (key in seen) continue
                val dir = File(app.cacheDir, "ai-auto").apply { deleteRecursively(); mkdirs() }
                try {
                    val imp = z.inputStream().use { readStream(app, it, dir, z.name) }
                    when {
                        imp.archiveId == null -> if (AiZip.isDoneName(z.name)) out += "「${z.name}」 어느 책인지 몰라요 → [번역 ZIP 가져오기]로 직접"
                        imp.matches.isEmpty() -> if (imp.unchanged > 0) Unit else out += "「${z.name}」 맞는 쪽이 없어요"
                        else -> {
                            val n = apply(app, imp.archiveId, imp.matches, imp.koTitle)
                            out += "「${(imp.koTitle ?: imp.title).take(30)}」 번역본 ${n}쪽 자동 적용" + if (imp.unchanged > 0) " (번역 안 된 ${imp.unchanged}쪽 뺌)" else ""
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "자동 찾기: ${z.name}", e)
                    if (AiZip.isDoneName(z.name)) out += "「${z.name}」 읽지 못했어요: ${e.message}"
                } finally {
                    dir.deleteRecursively()
                }
                seen += key
            }
            // 번역돼 돌아온 이미지 시트도
            val before = seen.size
            out += AiSheets.autoScan(app, root, seen)
            if (zips.isNotEmpty() || seen.size != before) seenFile.writeText(seen.toList().takeLast(4000).joinToString("\n"))
            out
        }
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
    suspend fun apply(app: ArcaApp, archiveId: Long, chosen: List<Match>, koTitle: String? = null): Int = withContext(Dispatchers.IO) {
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
        // 한국어 제목을 책 제목으로 (코드는 뺀 것). 원래 제목은 남겨 둠. 드라이브 폴더 이름은 그대로
        if (n > 0 && !koTitle.isNullOrBlank()) {
            val dao = app.database.archiveDao()
            val post = dao.get(archiveId)
            if (post != null && post.title != koTitle) {
                val orig = File(app.filesDir, "translations/a$archiveId/original-title.txt")
                if (!orig.exists()) runCatching { orig.writeText(post.title) }
                dao.setTitle(archiveId, koTitle)
            }
        }
        Translations.version.value++
        // 텔레그램이 연결돼 있으면 번역본을 올려 원본 대신 쓰게 (폰에는 썸네일만)
        if (n > 0) TranslationUpload.start(app, listOf(archiveId))
        n
    }

    fun discardImport(app: ArcaApp) = importDir(app).deleteRecursively()
}
