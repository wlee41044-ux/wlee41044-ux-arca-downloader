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
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.Watermark
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.download.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * 워터마크 지우기: 여러 쪽에서 되풀이되는 표시를 찾아(core [Watermark]) 보여 주고, 고른 것만 책 전체에서 지움.
 * 한 번에 한 권. 그림은 폰 밖으로 안 나감.
 */
object WatermarkRemover {
    enum class Step { FIND, CHOOSE, TRY, CLEAN, DONE, FAILED }
    data class Found(val picture: File, val share: Int)
    data class State(
        val archiveId: Long, val title: String, val step: Step, val done: Int = 0, val total: Int = 0, val message: String = "준비 중…",
        val found: List<Found> = emptyList(), /** 한 쪽 시험: 전, 후 */ val trial: Pair<File, File>? = null,
    ) { val busy get() = step == Step.FIND || step == Step.TRY || step == Step.CLEAN }

    val state = MutableStateFlow<State?>(null)
    internal const val WORK = "watermark"

    internal fun folder(context: Context) = File(context.cacheDir, "watermark")

    fun find(context: Context, post: ArchivePost) = go(context, State(post.id, post.title, Step.FIND), IntArray(0))
    /** [chosen] = 지울 것의 번호 */
    fun tryOne(context: Context, chosen: Collection<Int>) { state.value?.let { go(context, it.copy(step = Step.TRY, done = 0, total = 0, message = "한 쪽 시험 중…"), chosen.toIntArray()) } }
    fun clean(context: Context, chosen: Collection<Int>) { state.value?.let { go(context, it.copy(step = Step.CLEAN, done = 0, total = 0, message = "준비 중…"), chosen.toIntArray()) } }

    private fun go(context: Context, s: State, chosen: IntArray) {
        state.value = s
        val req = OneTimeWorkRequestBuilder<WatermarkWorker>()
            .setInputData(workDataOf("id" to s.archiveId, "step" to s.step.name, "chosen" to chosen))
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(WORK); state.value = null }

    suspend fun undo(app: ArcaApp, archiveId: Long) = withContext(Dispatchers.IO) {
        Cleaned.undo(app, archiveId, app.database.archiveDao().images(archiveId))
        OfflineSaver.start(app)
    }
}

class WatermarkWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private val step = WatermarkRemover.Step.entries.firstOrNull { it.name == inputData.getString("step") } ?: WatermarkRemover.Step.FIND
    private val folder = WatermarkRemover.folder(app)
    private val marksFile = File(folder, "marks.bin")
    private var notifiedAt = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(0, 0, null)

    private fun foreground(done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, if (step == WatermarkRemover.Step.FIND) "워터마크 찾기" else "워터마크 지우기", done, total, text)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFICATION, n)
    }

    private suspend fun show(done: Int, total: Int, message: String) {
        WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(done = done, total = total, message = message)
        val now = System.currentTimeMillis()
        if (now - notifiedAt > 1500) { notifiedAt = now; runCatching { setForeground(foreground(done, total, message)) } }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val post = app.database.archiveDao().get(inputData.getLong("id", -1)) ?: return@withContext Result.success()
        // 앱이 꺼졌다 다시 이어진 경우
        if (WatermarkRemover.state.value == null) WatermarkRemover.state.value = WatermarkRemover.State(post.id, post.title, step)
        runCatching { setForeground(getForegroundInfo()) }
        val work = File(folder, "work").apply { deleteRecursively(); mkdirs() }
        try {
            val images = app.database.archiveDao().images(post.id).sortedBy { it.idx }.filter { it.fileName.substringAfterLast('.').lowercase() in PICTURES }
            when (step) {
                WatermarkRemover.Step.FIND -> find(post, images, work)
                WatermarkRemover.Step.TRY -> trial(post, images, work)
                else -> clean(post, images, work)
            }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) {
            // 큰 그림에서 메모리가 모자라도 앱이 꺼지지 않게
            Log.w(WatermarkRemover.WORK, "멈춤", e)
            val why = if (e is OutOfMemoryError) "메모리가 모자라요" else e.message ?: e.javaClass.simpleName
            WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(step = WatermarkRemover.Step.FAILED, message = "멈췄어요: $why")
        } finally { work.deleteRecursively() }
        Result.success()
    }

    private suspend fun source(post: ArchivePost, img: ArchiveImage, fetch: PageFetch, work: File): File =
        File(ViewCache.dir(app, post.id), img.fileName).takeIf { it.isFile && it.length() > 0 } ?: fetch.get(img, work)

    private fun picture(b: Bitmap) = io.github.arcadownloader.core.Picture(b.width, b.height) { x, y, w, h -> IntArray(w * h).also { b.getPixels(it, 0, w, x, y, w, h) } }

    private suspend fun find(post: ArchivePost, images: List<ArchiveImage>, work: File) {
        folder.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
        val fetch = PageFetch(app, post)
        val picks = Watermark.sample(images.size).map { images[it] }
        val files = mutableListOf<File>(); var failed: String? = null
        for ((i, img) in picks.withIndex()) {
            show(i, picks.size, "쪽을 살펴보는 중…")
            try { files += source(post, img, fetch, work) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = e.message }
        }
        if (files.size < Watermark.MIN_PAGES) throw IOException(failed ?: "쪽이 너무 적어요. ${Watermark.MIN_PAGES}쪽은 있어야 되풀이되는 표시를 찾을 수 있어요")
        show(picks.size, picks.size, "되풀이되는 표시를 찾는 중…")
        val k = Watermark.scale(files.maxOf { f -> android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeFile(f.path, it) }.let { maxOf(it.outWidth, it.outHeight) } })
        val pages = files.map { f -> coroutineContext.ensureActive(); runCatching { AutoTypesetter.load(f) }.getOrNull()?.let { b -> try { Watermark.gray(picture(b), k) } finally { b.recycle() } } }
        val job = coroutineContext[Job]
        val marks = Watermark.find(pages.size, k) { job?.ensureActive(); pages[it] }
        val found = marks.mapIndexed { i, m ->
            val at = pages.indices.first { pages[it]?.let { g -> Watermark.locate(m, g) } != null }
            WatermarkRemover.Found(draw(files[at], m, Watermark.locate(m, pages[at]!!)!!, File(folder, "mark-$i-${System.currentTimeMillis()}.jpg")), m.share)
        }
        DataOutputStream(marksFile.outputStream().buffered()).use { Watermark.save(marks, it) }
        WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(
            step = if (marks.isEmpty()) WatermarkRemover.Step.DONE else WatermarkRemover.Step.CHOOSE, found = found,
            message = if (marks.isEmpty()) "쪽마다 되풀이되는 표시가 없어요" else "",
        )
    }

    /** 찾은 표시를 빨갛게 칠한 조각 그림 */
    private fun draw(file: File, m: Watermark.Mark, at: Pair<Int, Int>, out: File): File {
        val page = AutoTypesetter.load(file)
        val pad = 60 * m.k
        val l = (at.first * m.k - pad).coerceAtLeast(0); val t = (at.second * m.k - pad).coerceAtLeast(0)
        val w = minOf(page.width, (at.first + m.w) * m.k + pad) - l; val h = minOf(page.height, (at.second + m.h) * m.k + pad) - t
        val px = IntArray(w * h); page.getPixels(px, 0, w, l, t, w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val a = (x + l) / m.k - at.first; val b = (y + t) / m.k - at.second
            if (a !in 0 until m.w || b !in 0 until m.h || !m.mask[b * m.w + a]) continue
            val c = px[y * w + x]
            px[y * w + x] = (255 shl 24) or (((c shr 16 and 255) + 510) / 3 shl 16) or ((c shr 8 and 255) / 3 shl 8) or ((c and 255) / 3)
        }
        page.recycle()
        val b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        out.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        b.recycle()
        return out
    }

    private fun chosen(): List<Watermark.Mark> {
        val on = inputData.getIntArray("chosen")?.toSet().orEmpty()
        if (!marksFile.isFile) throw IOException("찾은 기록이 없어졌어요. 다시 찾아 주세요")
        return DataInputStream(marksFile.inputStream().buffered()).use { Watermark.load(it) }.filterIndexed { i, _ -> i in on }.ifEmpty { throw IOException("지울 것을 골라 주세요") }
    }

    /** [file] 에서 지워 [out] 에 저장. 이 쪽에 없으면 false */
    private fun erase(file: File, marks: List<Watermark.Mark>, models: AutoModels, out: File): Boolean {
        val page = AutoTypesetter.load(file)
        try {
            val n = Watermark.clean(picture(page), marks, { x, y, w, h, px -> page.setPixels(px, 0, w, x, y, w, h) }) { Watermark.Filler(models::fill) }
            if (n == 0) return false
            out.parentFile?.mkdirs()
            val part = File(out.parentFile, out.name + ".part")
            try {
                if (!part.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 95, it) }) throw IOException("저장 실패")
                if (!part.renameTo(out)) part.copyTo(out, overwrite = true)
            } finally { part.delete() }
            return true
        } finally { page.recycle() }
    }

    private suspend fun trial(post: ArchivePost, images: List<ArchiveImage>, work: File) {
        val marks = chosen(); val fetch = PageFetch(app, post); val job = coroutineContext[Job]
        val name = System.currentTimeMillis()
        val before = File(folder, "before-$name.jpg"); val after = File(folder, "after-$name.jpg")
        AutoModels(app, { job?.ensureActive() }) { m -> WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(message = m) }.use { models ->
            // 가운데 쪽부터 표시가 있는 쪽을 찾아
            for (img in images.drop(images.size / 2).take(8)) {
                coroutineContext.ensureActive()
                val src = source(post, img, fetch, work)
                if (!erase(src, marks, models, after)) continue
                src.copyTo(before, overwrite = true)
                WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(step = WatermarkRemover.Step.CHOOSE, message = "", trial = before to after)
                return
            }
        }
        throw IOException("시험할 쪽을 못 찾았어요")
    }

    private suspend fun clean(post: ArchivePost, images: List<ArchiveImage>, work: File) {
        val marks = chosen(); val fetch = PageFetch(app, post); val job = coroutineContext[Job]
        var done = 0; var failed = 0; var why = ""
        AutoModels(app, { job?.ensureActive() }) { m -> WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(message = m) }.use { models ->
            for ((i, img) in images.withIndex()) {
                coroutineContext.ensureActive()
                show(i, images.size, "지우는 중… ${done}쪽 지움")
                try {
                    val src = source(post, img, fetch, work)
                    var hit = false
                    val keep = Cleaned.file(app, img)
                    if (erase(src, marks, models, keep)) {
                        hit = true
                        // 뷰어 저장소에 원본이 있으면 바꿔 둠
                        val shown = File(ViewCache.dir(app, post.id), img.fileName)
                        if (shown.isFile) Cleaned.use(app, img, shown)
                    }
                    // 폰에 있는 번역본 그림에서도
                    Translations.rendered(app, post.id, img.id)?.let { r ->
                        val tmp = File(work, "r-${img.id}.jpg")
                        if (erase(r, marks, models, tmp)) {
                            val finish = Cleaned.backup(app, post.id, r)
                            tmp.copyTo(r, overwrite = true); finish()
                            Translations.makeThumb(app, post.id, img.id)
                            hit = true
                        }
                        tmp.delete()
                    }
                    if (hit) done++
                    if (src.parentFile == work && post.storage != io.github.arcadownloader.data.ArchiveStorage.DRIVE_ZIP) src.delete()
                } catch (e: CancellationException) { throw e } catch (e: AutoModelError) { throw e } catch (e: Exception) {
                    Log.w(WatermarkRemover.WORK, "쪽 실패", e); failed++; why = e.message ?: e.javaClass.simpleName
                }
            }
        }
        Translations.version.value++
        WatermarkRemover.state.value = WatermarkRemover.state.value?.copy(
            step = WatermarkRemover.Step.DONE, done = images.size, total = images.size,
            message = "${done}쪽에서 지웠어요" + if (failed > 0) ". ${failed}쪽은 못 했어요 (${why.take(60)})" else "",
        )
    }

    private companion object {
        const val NOTIFICATION = 40002
        val PICTURES = setOf("jpg", "jpeg", "png", "webp", "bmp", "avif", "heic")
    }
}
