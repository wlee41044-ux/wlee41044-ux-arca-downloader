package io.github.arcadownloader.viewer

import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.AutoTypeset
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.MachineTranslate
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.AutoTrConfig
import io.github.arcadownloader.download.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * 자동 역식: 책을 고르면 폰에서 말풍선 찾기 → 글자 읽기 → 번역기(대사 글자만 보냄) → 지우고 식자 → 번역본으로 적용.
 * 대사는 translations/a<글>/<쪽ID>.auto 에 남겨, 고쳐서 그 쪽만 다시 식자할 수 있음.
 */
object AutoTranslate {
    data class State(
        val title: String, val done: Int = 0, val total: Int = 0, val message: String = "준비 중…",
        val notes: List<String> = emptyList(), val finished: Boolean = false,
        /** 한 쪽만 해 본 결과: 책 ID 와 쪽 ID ([결과 보기]) */
        val result: Pair<Long, Long>? = null,
    )

    val state = MutableStateFlow<State?>(null)
    internal const val WORK = "auto-typeset"
    /** 한 번에 모아 번역하는 쪽 수 (요청 횟수 한도를 아끼고 말투가 이어지게) */
    private const val CHUNK = 8

    /** [onlyPage] = 그 순서(1부터)의 쪽만 새로 해 봄 (0 = 책 전체) */
    fun start(context: Context, ids: List<Long>, from: MachineTranslate.Source, onlyPage: Int = 0) {
        if (ids.isEmpty()) return
        if (state.value?.finished != false) state.value = State("${ids.size}권")
        val req = OneTimeWorkRequestBuilder<AutoTranslateWorker>()
            .setInputData(workDataOf("ids" to ids.toLongArray(), "from" to from.name, "page" to onlyPage))
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        state.value = null
    }

    // ---- 대사 기록 ----

    private fun lineFile(context: Context, archiveId: Long, imageId: Long) = File(Translations.dir(context, archiveId), "$imageId.auto")

    fun pagesWithLines(context: Context, archiveId: Long): Set<Long> =
        Translations.dir(context, archiveId).list()?.filter { it.endsWith(".auto") }?.mapNotNull { it.removeSuffix(".auto").toLongOrNull() }
            ?.filter { lines(context, archiveId, it)?.isNotEmpty() == true }?.toSet().orEmpty()

    fun lines(context: Context, archiveId: Long, imageId: Long): List<AutoLine>? = runCatching {
        val a = JSONArray(lineFile(context, archiveId, imageId).readText())
        fun box(o: JSONArray) = AutoTypeset.Box(o.getDouble(0).toFloat(), o.getDouble(1).toFloat(), o.getDouble(2).toFloat(), o.getDouble(3).toFloat())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            AutoLine(AutoTypeset.Item(box(o.getJSONArray("text")).copy(cls = o.optInt("cls", AutoTypeset.TEXT_IN_BUBBLE)), o.optJSONArray("bubble")?.let(::box), o.optBoolean("shared")), o.getString("src"), o.getString("ko"), o.optBoolean("drawn", true), o.optBoolean("force"))
        }
    }.getOrNull()

    private fun saveLines(context: Context, archiveId: Long, imageId: Long, lines: List<AutoLine>) {
        fun arr(b: AutoTypeset.Box) = JSONArray(listOf(b.l.toDouble(), b.t.toDouble(), b.r.toDouble(), b.b.toDouble()))
        val a = JSONArray()
        for (l in lines) a.put(JSONObject().put("text", arr(l.item.text)).apply { l.item.bubble?.let { put("bubble", arr(it)) } }.put("shared", l.item.shared).put("src", l.source).put("ko", l.ko)
            .put("cls", l.item.text.cls).put("drawn", l.drawn).put("force", l.force))
        lineFile(context, archiveId, imageId).apply { parentFile?.mkdirs() }.writeText(a.toString())
    }

    // ---- 한 권 ----

    /** 쪽의 원본 (이미 번역본으로 바꾼 쪽이면 원래 파일을 다시 받음) */
    private suspend fun original(app: ArcaApp, post: ArchivePost, img: ArchiveImage, fetch: PageFetch, work: File): File {
        val orig = Translations.originals(app, post.id)[img.id]
        // id 를 비워 받는 중에 보관함 기록(번역본)이 원본으로 바뀌지 않게 함
        if (orig != null) return fetch.get(img.copy(id = -1, driveFileId = orig.first, size = orig.second), work)
        return File(ViewCache.dir(app, post.id), img.fileName).takeIf { it.isFile && it.length() > 0 } ?: fetch.get(img, work)
    }

    /** 식자해서 번역본으로 저장 (넣은 대사가 없으면 저장 안 함). 어느 대사를 넣었는지 표시해 돌려줌 */
    private fun typeset(app: ArcaApp, archiveId: Long, imageId: Long, src: File, lines: List<AutoLine>, cfg: AutoTrConfig): List<AutoLine> {
        val page = AutoTypesetter.load(src)
        try {
            val result = AutoTypesetter.render(app, page, lines, cfg.artText, cfg.roundFont)
            if (result.none { it.drawn }) return result
            val out = File(Translations.dir(app, archiveId).apply { mkdirs() }, "$imageId.jpg")
            val part = File(out.path + ".part")
            part.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            if (!part.renameTo(out)) { part.delete(); throw IOException("저장 실패") }
            runCatching { Translations.makeThumb(app, archiveId, imageId) }
            return result
        } finally { page.recycle() }
    }

    private class Page(val img: ArchiveImage, val file: File, val lines: List<AutoLine>)

    internal suspend fun book(
        app: ArcaApp, post: ArchivePost, from: MachineTranslate.Source, models: AutoModels, translators: AutoTranslators, cfg: AutoTrConfig,
        onlyPage: Int, note: (String) -> Unit, report: suspend (Int, Int, String) -> Unit,
    ): Long? {
        if (!ArchiveStorage.isDrive(post.storage) && post.storage != ArchiveStorage.CLOUD) throw IOException("폰에만 저장한 책은 아직 안 돼요")
        val pages = app.database.archiveDao().images(post.id).filter { !FileNames.isVideo(it.fileName) }.sortedBy { it.idx }
            .let { all -> if (onlyPage > 0) listOfNotNull(all.getOrNull(onlyPage - 1)) else all }
        if (pages.isEmpty()) throw IOException("그 쪽이 없어요")
        var drawn: Long? = null
        val work = File(app.cacheDir, "auto-typeset").apply { deleteRecursively(); mkdirs() }
        val fetch = PageFetch(app, post)
        val latin = if (from == MachineTranslate.Source.EN) TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build()) else null
        val previous = mutableListOf<Pair<String, String>>()
        var done = 0
        var failed = 0
        var silent = 0
        try {
            // 한 쪽만 해 볼 때는 이미 한 쪽이어도 처음부터 다시 (번역기를 바꿔 비교할 수 있게)
            val finished = if (onlyPage > 0) emptySet() else (Translations.localIds(app, post.id) + Translations.originals(app, post.id).keys).toSet()
            for (chunk in pages.chunked(CHUNK)) {
                val ready = mutableListOf<Page>()
                for (img in chunk) {
                    coroutineContext.ensureActive()
                    val known = if (onlyPage > 0) null else lines(app, post.id, img.id)
                    // 이미 번역본이 있거나 대사가 없는 쪽은 건너뜀
                    if (img.id in finished || known?.isEmpty() == true) { known?.forEach { previous += it.source to it.ko }; done++; continue }
                    try {
                        report(done, pages.size, "${img.idx}쪽 받는 중")
                        val file = original(app, post, img, fetch, work)
                        report(done, pages.size, "${img.idx}쪽 글자 읽는 중")
                        // 전에 읽고 번역까지 한 쪽이면 다시 번역하지 않음 (글자 수 아끼기)
                        ready += Page(img, file, known ?: analyze(file, from, models, latin))
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        Log.w(WORK, "읽기 실패 ${img.idx}", e)
                        failed++; note("${img.idx}쪽 실패: ${e.message?.take(80) ?: e.javaClass.simpleName}")
                    }
                }
                val todo = ready.flatMap { p -> p.lines.filter { it.ko.isBlank() }.map { it.source } }
                val ko = if (todo.isEmpty()) emptyList() else {
                    report(done, pages.size, "대사 ${todo.size}개 번역 중")
                    translators.translate(todo, previous, post.title).let { (r, engine) -> if (onlyPage > 0) note("$engine 로 대사 ${todo.size}개 번역"); r }
                }
                var k = 0
                for (p in ready) {
                    coroutineContext.ensureActive()
                    val lines = p.lines.map { if (it.ko.isBlank()) it.copy(ko = ko[k++]) else it }
                    previous += lines.map { it.source to it.ko }
                    saveLines(app, post.id, p.img.id, lines)
                    try {
                        report(done, pages.size, "${p.img.idx}쪽 식자 중")
                        val result = if (lines.isEmpty()) lines else typeset(app, post.id, p.img.id, p.file, lines, cfg)
                        saveLines(app, post.id, p.img.id, result)
                        if (result.none { it.drawn }) silent++
                        if (onlyPage > 0 && result.isNotEmpty()) {
                            drawn = p.img.id
                            val left = result.count { !it.drawn }
                            note("찾은 글자 ${result.size}개 중 ${result.size - left}개를 넣었어요" + if (left > 0) " · 그림 위 글자 ${left}개는 원본 그대로([결과 보기]에서 넣을 수 있어요)" else "")
                        }
                        done++
                        Translations.version.value++
                    } catch (e: Exception) {
                        Log.w(WORK, "식자 실패 ${p.img.idx}", e)
                        failed++; note("${p.img.idx}쪽 식자 실패: ${e.message?.take(80) ?: e.javaClass.simpleName}")
                    }
                    if (p.file.parentFile == work && post.storage != ArchiveStorage.DRIVE_ZIP) p.file.delete()
                }
            }
            note("「${post.title.take(24)}」 끝" + (if (silent > 0) " · 바꿀 대사가 없는 쪽 $silent" else "") + if (failed > 0) " · 실패 ${failed}쪽(다시 하면 그 쪽만 해요)" else "")
        } finally {
            latin?.close()
            work.deleteRecursively()
            // 텔레그램이 연결돼 있으면 번역본을 올려 원본 대신 쓰게
            if (done > 0 && onlyPage == 0) TranslationUpload.start(app, listOf(post.id))
        }
        return drawn
    }

    private suspend fun analyze(file: File, from: MachineTranslate.Source, models: AutoModels, latin: com.google.mlkit.vision.text.TextRecognizer?): List<AutoLine> = withContext(Dispatchers.Default) {
        val page = AutoTypesetter.load(file)
        try {
            val items = AutoTypeset.order(AutoTypeset.items(models.detect(page)), rtl = from == MachineTranslate.Source.JA && page.height < page.width * 3)
            items.mapNotNull { item ->
                coroutineContext.ensureActive()
                val t = item.text
                val pad = maxOf(3f, minOf(t.w, t.h) * 0.06f)
                val x = (t.l - pad).toInt().coerceIn(0, page.width - 1)
                val y = (t.t - pad).toInt().coerceIn(0, page.height - 1)
                val crop = Bitmap.createBitmap(page, x, y, (t.w + 2 * pad).toInt().coerceIn(1, page.width - x), (t.h + 2 * pad).toInt().coerceIn(1, page.height - y))
                try {
                    val s = if (latin == null) models.read(crop) else readLatin(crop, latin)
                    if (AutoTypeset.worthTranslating(s)) AutoLine(item, s) else null
                } finally { if (crop !== page) crop.recycle() }
            }
        } finally { page.recycle() }
    }

    private suspend fun readLatin(crop: Bitmap, r: com.google.mlkit.vision.text.TextRecognizer): String {
        val k = maxOf(1f, 64f / minOf(crop.width, crop.height)) * if (crop.width < 400) 2f else 1f
        val big = if (k > 1f) Bitmap.createScaledBitmap(crop, (crop.width * k).toInt(), (crop.height * k).toInt(), true) else crop
        try { return MachineTranslate.clean(r.process(InputImage.fromBitmap(big, 0)).await().text.replace("-\n", "")) } finally { if (big !== crop) big.recycle() }
    }

    /** 고친 대사로 그 쪽만 다시 식자 */
    suspend fun retypeset(app: ArcaApp, archiveId: Long, imageId: Long, lines: List<AutoLine>) = withContext(Dispatchers.IO) {
        val dao = app.database.archiveDao()
        val post = dao.get(archiveId) ?: throw IOException("책이 없어요")
        val img = dao.images(archiveId).firstOrNull { it.id == imageId } ?: throw IOException("쪽이 없어요")
        val work = File(app.cacheDir, "auto-edit").apply { deleteRecursively(); mkdirs() }
        try {
            val src = original(app, post, img, PageFetch(app, post), work)
            val result = typeset(app, archiveId, imageId, src, lines, app.settings.autoTr.first())
            if (result.none { it.drawn }) throw IOException("넣을 대사가 없어요")
            saveLines(app, archiveId, imageId, result)
            Translations.version.value++
            TranslationUpload.start(app, listOf(archiveId))
        } finally { work.deleteRecursively() }
    }
}

/** 화면을 나가거나 앱을 닫아도 계속되게 (여러 권은 차례로) */
class AutoTranslateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private var notifiedAt = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("자동 역식 준비 중", 0, 0, null)

    private fun foreground(title: String, done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, title, done, total, text)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFICATION, n)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ids = inputData.getLongArray("ids")?.toList().orEmpty()
        val from = MachineTranslate.Source.entries.firstOrNull { it.name == inputData.getString("from") } ?: MachineTranslate.Source.JA
        val onlyPage = inputData.getInt("page", 0)
        var st = AutoTranslate.State("자동 역식")
        fun set(s: AutoTranslate.State) { st = s; AutoTranslate.state.value = s }
        val note = { s: String -> set(st.copy(notes = (st.notes + s).distinct().takeLast(12))) }
        set(st)
        runCatching { setForeground(getForegroundInfo()) }
        val cfg = app.settings.autoTr.first()
        try {
            AutoModels.open(app) { set(st.copy(message = it)) }.use { models ->
                AutoTranslators(app.http, cfg, from, note).use { translators ->
                    for ((i, id) in ids.withIndex()) {
                        val post = app.database.archiveDao().get(id) ?: continue
                        val title = (if (ids.size > 1) "[${i + 1}/${ids.size}] " else "") + post.title + if (onlyPage > 0) " · ${onlyPage}쪽만" else ""
                        set(st.copy(title = title, done = 0, total = 0))
                        try {
                            val drawn = AutoTranslate.book(app, post, from, models, translators, cfg, onlyPage, note) { done, total, message ->
                                set(st.copy(done = done, total = total, message = message))
                                val now = System.currentTimeMillis()
                                if (now - notifiedAt > 1500) { notifiedAt = now; runCatching { setForeground(foreground("자동 역식 $done/$total", done, total, message)) } }
                            }
                            if (onlyPage > 0 && drawn != null) set(st.copy(result = id to drawn))
                        } catch (e: CancellationException) { throw e } catch (e: AutoKeyError) { throw e } catch (e: Exception) {
                            Log.w(AutoTranslate.WORK, "책 실패 $id", e)
                            note("「${post.title.take(24)}」 멈춤: ${e.message?.take(100) ?: e.javaClass.simpleName}")
                        }
                    }
                }
            }
            set(st.copy(message = "다 했어요", finished = true))
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.w(AutoTranslate.WORK, "멈춤", e)
            set(st.copy(message = "멈췄어요: ${e.message ?: e.javaClass.simpleName}", finished = true))
        }
        // 실패해도 뒤에 줄 선 책은 이어서 하게 success 로 끝냄 (이유는 화면에 남음)
        Result.success()
    }

    private companion object { const val NOTIFICATION = 40001 }
}
