package io.github.arcadownloader.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.util.Log
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.AiSheet
import io.github.arcadownloader.core.AiZip
import io.github.arcadownloader.core.FileNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.CRC32

/**
 * ZIP 을 못 받는 AI 앱용: 책 쪽들을 격자로 붙인 "이미지 시트"(한 장 최대 16쪽)로 보내고,
 * 번역돼 돌아온 시트를 만들 때 기억해 둔 칸 자리대로 잘라 쪽마다 번역본으로 넣음.
 * 칸 자리·지문은 filesDir/ai-sheets/<책ID>.json.
 */
object AiSheets {
    private const val TAG = "AiSheets"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val GUTTER = 0xFF808080.toInt()

    private fun layoutDir(app: ArcaApp) = File(app.filesDir, "ai-sheets")
    private fun layoutFile(app: ArcaApp, id: Long) = File(layoutDir(app), "$id.json")

    fun hasLayouts(app: ArcaApp) = layoutDir(app).listFiles()?.any { it.name.endsWith(".json") } == true

    private fun layouts(app: ArcaApp): List<AiSheet.Layout> =
        layoutDir(app).listFiles()?.filter { it.name.endsWith(".json") }?.mapNotNull { runCatching { AiSheet.decode(it.readText()) }.getOrNull() }.orEmpty()

    // ---- 만들기 ----

    fun startExport(app: ArcaApp, archiveIds: List<Long>) {
        AiZipExchange.exportJob?.cancel()
        AiZipExchange.exportJob = scope.launch {
            val dao = app.database.archiveDao()
            val posts = archiveIds.mapNotNull { dao.get(it) }
            if (posts.isEmpty()) return@launch
            val books = posts.map { it to dao.images(it.id).filter { img -> !FileNames.isVideo(img.fileName) }.sortedBy { img -> img.idx } }
            var st = AiZipExchange.Export(if (posts.size == 1) posts[0].title else "${posts.size}권", total = books.sumOf { it.second.size })
            AiZipExchange.export.value = st
            val work = File(AiZipExchange.exportDir(app).apply { deleteRecursively(); mkdirs() }, "src")
            var base = 0
            try {
                for ((bi, pair) in books.withIndex()) {
                    val (post, pages) = pair
                    val label = if (books.size > 1) "[${bi + 1}/${books.size}] " else ""
                    try {
                        if (pages.isEmpty()) throw IOException("쪽이 없어요")
                        val fetch = PageFetch(app, post)
                        val viewDir = ViewCache.dir(app, post.id)
                        val code = AiZipExchange.codeFor(app, post.id)
                        val plan = AiSheet.plan(pages.size)
                        val sheets = mutableListOf<AiSheet.Sheet>()
                        val out = AiZipExchange.tmpDir(app, post.id)
                        val madeSets = mutableListOf<AiZipExchange.SheetSet>()
                        for ((gi, group) in plan.withIndex()) {
                            val files = mutableListOf<File>()
                            for ((si, range) in group.withIndex()) {
                                work.deleteRecursively(); work.mkdirs()
                                // 이 시트의 쪽들 받기
                                val src = range.map { i ->
                                    val img = pages[i]
                                    st = st.copy(done = base + i, message = "$label${post.title.take(30)} ${i + 1}쪽 받는 중"); AiZipExchange.export.value = st
                                    File(viewDir, img.fileName).takeIf { it.isFile }
                                        ?: try { fetch.get(img, work) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                            kotlinx.coroutines.delay(2000); fetch.get(img, work)
                                        }
                                }
                                st = st.copy(message = "$label${post.title.take(30)} 시트 ${si + 1}/${group.size} 붙이는 중"); AiZipExchange.export.value = st
                                val name = AiSheet.fileName(post.title, code, gi, plan.size, si, group.size)
                                val file = File(out, name)
                                sheets += compose(range.map { pages[it] }.zip(src), range.first, gi, si, group.size, file)
                                files += file
                                work.deleteRecursively()
                            }
                            val prompt = AiSheet.prompt(post.title, code, group.size, group.sumOf { it.count() }, group.first().first + 1, group.last().last + 1, gi, plan.size)
                            val setLabel = post.title.take(30) + (if (plan.size > 1) " · 묶음 ${gi + 1}/${plan.size}" else "") + " · ${files.size}장"
                            madeSets += AiZipExchange.SheetSet(setLabel, files, prompt)
                            st = st.copy(sets = st.sets + madeSets.last(), zips = st.zips + files)
                            AiZipExchange.export.value = st
                        }
                        layoutDir(app).mkdirs()
                        layoutFile(app, post.id).writeText(AiSheet.encode(AiSheet.Layout(post.id, post.title, sheets)))
                        // 다 만들면 제자리로 (파일 경로가 바뀌므로 묶음도 새 경로로)
                        val dir = File(out.parentFile, post.id.toString())
                        AiZipExchange.saveMade(app, post.id, post.title, sheet = true, tmp = out, files = madeSets.flatMap { it.files }.map { File(dir, it.name) },
                            sets = madeSets.map { s -> s.copy(files = s.files.map { File(dir, it.name) }) })
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w(TAG, "시트 만들기 실패 ${post.id}", e)
                        val why = if (e is OutOfMemoryError) "메모리가 모자라요" else e.message ?: e.javaClass.simpleName
                        st = st.copy(errors = st.errors + "${post.title.take(30)}: $why")
                        AiZipExchange.export.value = st
                    }
                    base += pages.size
                }
                AiZipExchange.export.value = st.copy(done = st.total, finished = true, message = "다 만들었어요")
            } catch (e: CancellationException) {
                AiZipExchange.export.value = null
                throw e
            } finally {
                work.deleteRecursively()
            }
        }
    }

    /** 쪽들을 한 장에 붙여 [out] 에 저장. 메모리가 모자라면 더 작게 */
    private fun compose(
        pages: List<Pair<io.github.arcadownloader.data.ArchiveImage, File>>,
        firstIndex: Int, group: Int, index: Int, count: Int, out: File,
    ): AiSheet.Sheet {
        val sizes = pages.map { (_, f) ->
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            o.outWidth to o.outHeight
        }
        val ok = sizes.filter { it.first > 0 && it.second > 0 }
        if (ok.isEmpty()) throw IOException("그림을 읽지 못했어요")
        val aspect = ok.map { it.first.toDouble() / it.second }.sorted()[ok.size / 2]
        val maxH = ok.maxOf { it.second }
        var last: Throwable? = null
        for (side in intArrayOf(AiSheet.MAX_SIDE, 3072, 2048)) {
            var sheet: Bitmap? = null
            try {
                val g = AiSheet.grid(pages.size, aspect, maxH, side)
                sheet = Bitmap.createBitmap(g.width, g.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(sheet)
                canvas.drawColor(GUTTER)
                val white = Paint().apply { color = Color.WHITE }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                val cells = mutableListOf<AiSheet.Cell>()
                for ((i, pair) in pages.withIndex()) {
                    val (img, f) = pair
                    val (cx, cy) = g.cell(i)
                    canvas.drawRect(cx.toFloat(), cy.toFloat(), (cx + g.cellW).toFloat(), (cy + g.cellH).toFloat(), white)
                    val (w, h) = sizes[i]
                    val fit = AiSheet.fit(g.cellW, g.cellH, w, h)
                    val dst = Rect(cx + fit[0], cy + fit[1], cx + fit[0] + fit[2], cy + fit[1] + fit[3])
                    if (w > 0 && h > 0) {
                        var sample = 1
                        while (w / (sample * 2) >= fit[2] && h / (sample * 2) >= fit[3]) sample *= 2
                        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                        if (bmp != null) { canvas.drawBitmap(bmp, null, dst, paint); bmp.recycle() }
                    }
                    cells += AiSheet.Cell(img.id, firstIndex + i + 1, dst.left, dst.top, dst.width(), dst.height(), w, h)
                }
                out.outputStream().buffered().use { sheet.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                val fp = fingerprint(sheet)
                return AiSheet.Sheet(group, index, count, g.width, g.height, fp, crc(out), cells)
            } catch (e: OutOfMemoryError) {
                last = e
                out.delete()
            } finally {
                sheet?.recycle()
            }
        }
        throw last ?: IOException("시트를 만들지 못했어요")
    }

    private fun fingerprint(bmp: Bitmap): ByteArray {
        val small = Bitmap.createScaledBitmap(bmp, AiSheet.FP, AiSheet.FP, true)
        val px = IntArray(AiSheet.FP * AiSheet.FP)
        small.getPixels(px, 0, AiSheet.FP, 0, 0, AiSheet.FP, AiSheet.FP)
        if (small !== bmp) small.recycle()
        return ByteArray(px.size) { i ->
            val c = px[i]
            ((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000).toByte()
        }
    }

    private fun crc(f: File): Long {
        val c = CRC32()
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val r = input.read(buf); if (r < 0) break; c.update(buf, 0, r) }
        }
        return c.value
    }

    /** 파일의 지문 (작게 풀어서) + 크기 */
    private fun fingerprintOf(f: File): Triple<ByteArray, Int, Int>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= 256 && o.outHeight / (sample * 2) >= 256) sample *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return try { Triple(fingerprint(bmp), o.outWidth, o.outHeight) } finally { bmp.recycle() }
    }

    // ---- 돌려받은 시트 자르기 ----

    data class Result(
        /** 책마다 잘라 낸 쪽들 (미리 보기·적용용) */
        val imports: List<AiZipExchange.Import>,
        /** 어느 시트인지 모르는 그림 수 */
        val unknown: Int,
        /** 원본 시트 그대로(번역 안 됨)라 뺀 그림 수 */
        val unchanged: Int,
        /** 시트를 덜 받은 책 안내 */
        val short: List<String> = emptyList(),
    )

    /** 고른 그림들을 읽어 시트에 짝짓고 잘라 냄 */
    suspend fun readImages(app: ArcaApp, uris: List<Uri>): Result = withContext(Dispatchers.IO) {
        val dir = File(AiZipExchange.importDir(app), "sheets-${System.currentTimeMillis()}").apply { mkdirs() }
        val files = uris.mapIndexedNotNull { i, uri ->
            val name = runCatching {
                app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull().orEmpty()
            val f = File(dir, "in$i.img")
            runCatching { app.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } }
            if (f.length() > 0) f to name else null
        }
        if (files.isEmpty()) throw IOException("그림을 열 수 없어요")
        process(app, files, AiSheet.MATCH, dir, ownInputs = true)
    }

    /** 이름에서 시트 번호 힌트: (코드 번호, 묶음 0부터, 시트 0부터) */
    private fun hint(name: String): Triple<Int, Int, Int>? {
        val code = AiZip.codeOf(name) ?: return null
        val sheet = Regex("""시트\s*(\d+)""").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val group = Regex("""묶음\s*(\d+)""").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        return Triple(code, group - 1, sheet - 1)
    }

    private suspend fun process(app: ArcaApp, files: List<Pair<File, String>>, threshold: Double, dir: File, ownInputs: Boolean, auto: Boolean = false): Result {
        val all = layouts(app).flatMap { l -> l.sheets.map { l to it } }
        if (all.isEmpty()) throw IOException("이 폰에서 만든 이미지 시트가 없어요 (시트 자리를 모름)")
        val codes = all.map { it.first.archiveId }.distinct().associateWith { AiZipExchange.codeOf(app, it) }
        var unchanged = 0
        val infos = files.mapNotNull { (f, name) ->
            val c = crc(f)
            if (all.any { it.second.crc == c }) { unchanged++; if (ownInputs) f.delete(); return@mapNotNull null }
            fingerprintOf(f)?.let { Triple(f, name, it) }
        }
        val raw = infos.map { (_, name, fp) ->
            val h = hint(name)
            DoubleArray(all.size) { j ->
                val (l, s) = all[j]
                var v = AiSheet.similarity(fp.first, s.fp, fp.second.toDouble() / fp.third, s.width.toDouble() / s.height)
                if (h != null && codes[l.archiveId] == h.first && s.group == h.second && s.index == h.third) v += 0.3
                v
            }
        }
        val pairs = AiSheet.assign(raw.map { row -> DoubleArray(row.size) { if (row[it] >= threshold) row[it] else -1.0 } }).toMutableMap()
        // 기준을 못 넘은 그림: 같이 고른 그림이 맞춘 책(또는 시트를 만든 책이 하나뿐이면 그 책)의 남은 시트 중 가장 닮은 것에.
        // AI 가 그림을 많이 고쳐 그리면 지문이 덜 닮아 그 시트의 쪽이 통째로 빠지던 것 (0.0.121)
        if (!auto) {
            val books = pairs.values.map { all[it].first.archiveId }.toSet().ifEmpty { all.map { it.first.archiveId }.toSet().takeIf { it.size == 1 }.orEmpty() }
            val rest = infos.indices.filter { it !in pairs }
            val cand = rest.flatMap { i -> all.indices.filter { j -> all[j].first.archiveId in books && j !in pairs.values }.map { j -> Triple(i, j, raw[i][j]) } }
                .filter { it.third > 0.2 }.sortedByDescending { it.third }
            for ((i, j, _) in cand) if (i !in pairs && j !in pairs.values) pairs[i] = j
        }
        val byBook = linkedMapOf<Long, MutableList<AiZipExchange.Incoming>>()
        val ids = mutableMapOf<Long, MutableMap<Int, Long>>()
        for ((i, j) in pairs) {
            val (f, _, fp) = infos[i]
            val (l, s) = all[j]
            val list = byBook.getOrPut(l.archiveId) { mutableListOf() }
            val idMap = ids.getOrPut(l.archiveId) { mutableMapOf() }
            val decoder = runCatching {
                if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(f.path) else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(f.path, false)
            }.getOrNull()
            // 부분 풀기를 못 하는 형식이면 통째로 풀어 자름
            val whole = if (decoder == null) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null
            if (decoder == null && whole == null) continue
            try {
                for (c in s.cells) {
                    val r = AiSheet.scaled(c, s.width, s.height, fp.second, fp.third)
                    val bmp = runCatching {
                        if (decoder != null) decoder.decodeRegion(Rect(r[0], r[1], r[0] + r[2], r[1] + r[3]), null)
                        else Bitmap.createBitmap(whole!!, r[0].coerceAtMost(whole.width - 1), r[1].coerceAtMost(whole.height - 1),
                            r[2].coerceAtMost(whole.width - r[0].coerceAtMost(whole.width - 1)), r[3].coerceAtMost(whole.height - r[1].coerceAtMost(whole.height - 1)))
                    }.getOrNull() ?: continue
                    // 책 ID 까지 넣어 이름이 겹치지 않게 (여러 권을 한꺼번에 가져오면 같은 쪽 번호끼리 덮어쓰던 것)
                    val outFile = File(dir, "${l.archiveId}_%04d_s.jpg".format(c.pageNo))
                    outFile.outputStream().buffered().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                    bmp.recycle()
                    list += AiZipExchange.Incoming(c.pageNo, outFile)
                    idMap[c.pageNo] = c.imageId
                }
            } finally {
                decoder?.recycle()
                whole?.recycle()
            }
            if (ownInputs) f.delete()
        }
        val imports = byBook.mapNotNull { (bookId, incoming) ->
            if (incoming.isEmpty()) return@mapNotNull null
            val title = all.first { it.first.archiveId == bookId }.first.title
            val base = AiZipExchange.Import(bookId, title, incoming.sortedBy { it.pageNo }, ids = ids[bookId].orEmpty())
            if (app.database.archiveDao().get(bookId) == null) null else AiZipExchange.match(app, base, bookId, base.ids)
        }
        // 책마다 시트를 몇 장 맞췄는지 (덜 맞췄으면 알려 줌)
        val short = pairs.values.groupBy { all[it].first.archiveId }.mapNotNull { (id, js) ->
            val l = all.first { it.first.archiveId == id }.first
            if (js.size < l.sheets.size) "「${l.title.take(20)}」 시트 ${l.sheets.size}장 중 ${js.size}장만 받았어요 (빠진 시트: " +
                l.sheets.indices.filter { k -> js.none { all[it].second === l.sheets[k] } }.joinToString(", ") { "${it + 1}번" } + ")" else null
        }
        return Result(imports, infos.size - pairs.size, unchanged, short)
    }

    /**
     * 다운로드 폴더에서 번역돼 돌아온 시트 그림을 찾아 바로 적용 (AiZipExchange.autoScan 안에서 부름).
     * 최근 3일 안의 그림 중 이 앱이 만든 이름이 아니고, 만든 시트와 아주 닮은 것만.
     */
    internal suspend fun autoScan(app: ArcaApp, root: File, seen: MutableSet<String>): List<String> {
        if (!hasLayouts(app)) return emptyList()
        val now = System.currentTimeMillis()
        val imgs = root.walkTopDown().maxDepth(3).filter { f ->
            f.isFile && f.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") && f.length() in (30L * 1024)..(80L * 1024 * 1024) &&
                now - f.lastModified() < 3L * 24 * 3600 * 1000 && !AiSheet.isExportName(f.name)
        }.filter { "${it.path}|${it.length()}|${it.lastModified()}" !in seen }.sortedBy { it.lastModified() }.toList()
        if (imgs.isEmpty()) return emptyList()
        imgs.forEach { seen += "${it.path}|${it.length()}|${it.lastModified()}" }
        val dir = File(app.cacheDir, "ai-auto-sheets").apply { deleteRecursively(); mkdirs() }
        return try {
            val r = process(app, imgs.map { it to it.name }, 0.75, dir, ownInputs = false, auto = true)
            r.imports.filter { it.matches.isNotEmpty() }.map { imp ->
                val n = AiZipExchange.apply(app, imp.archiveId!!, imp.matches)
                "「${imp.title.take(30)}」 이미지 시트에서 번역본 ${n}쪽 자동 적용"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "시트 자동 찾기", e)
            emptyList()
        } finally {
            dir.deleteRecursively()
        }
    }
}
