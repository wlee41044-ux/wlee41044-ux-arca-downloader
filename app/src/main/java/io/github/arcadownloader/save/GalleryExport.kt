package io.github.arcadownloader.save

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.download.MediaSaver
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.viewer.Cleaned
import io.github.arcadownloader.viewer.OfflineSaver
import io.github.arcadownloader.viewer.PageFetch
import io.github.arcadownloader.viewer.Translations
import io.github.arcadownloader.viewer.ViewCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 보관함의 책(드라이브·텔레그램/메가)을 갤러리로 (추가 요청: [폰에 받기] 했는데 갤러리에 안 보임).
 * 읽을 때 보이는 그림 그대로: 번역본이 있으면 번역본, 워터마크를 지웠으면 지운 그림.
 * 자리는 링크를 받을 때의 [갤러리] 저장과 같은 Pictures/<폴더 이름>/<책 제목>/, 번역본이 있는 책은 <책 제목> (번역).
 */
class GalleryExport(private val app: ArcaApp, private val saver: MediaSaver) {
    /** [why] = 못 받은 쪽이 있을 때 마지막 이유, [offline] = 인터넷 문제라 다시 해 볼 만함 */
    data class Done(val saved: Int, val missed: Int, val album: String, val first: Uri?, val why: String?, val offline: Boolean)

    suspend fun run(post: ArchivePost, onPage: suspend (done: Int, total: Int) -> Unit = { _, _ -> }): Done {
        val images = app.database.archiveDao().images(post.id)
        val sent = Translations.originals(app, post.id).keys // 텔레그램에 번역본으로 바꿔 올린 쪽
        val translated = sent.isNotEmpty() || Translations.localIds(app, post.id).isNotEmpty()
        val album = FileNames.exportAlbum(post.title, translated)
        val fetch = PageFetch(app, post)
        val temp = File(app.cacheDir, "gallery/${post.id}")
        var first: Uri? = null
        var saved = 0
        var why: String? = null
        var offline = false
        try {
            for ((i, img) in images.withIndex()) {
                onPage(i, images.size)
                try {
                    val uri = save(post, img, img.id in sent, album, fetch, temp)
                    if (first == null) first = uri
                    saved++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "한 쪽 실패: ${e.javaClass.simpleName}")
                    why = e.message ?: e.javaClass.simpleName
                    if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException) {
                        // 인터넷이 끊긴 것 같으면 남은 쪽을 하나씩 실패시키지 않고 멈춤 (다음에 저장한 쪽은 건너뜀)
                        why = "인터넷이 안 돼서 멈췄어요"
                        offline = true
                        break
                    }
                }
            }
        } finally {
            temp.deleteRecursively()
        }
        return Done(saved, images.size - saved, album, first, why, offline)
    }

    private suspend fun save(post: ArchivePost, img: ArchiveImage, replaced: Boolean, album: String, fetch: PageFetch, temp: File): Uri {
        // 1) 보이는 그림이 이미 폰에 있으면 그 파일
        val changed = Translations.rendered(app, post.id, img.id) ?: Cleaned.file(app, img).takeIf { it.isFile && it.length() > 0 }
        val name = if (changed != null || replaced) FileNames.asJpg(img.fileName) else img.fileName
        val here = changed ?: File(ViewCache.dir(app, post.id), img.fileName).takeIf { it.isFile && it.length() > 0 }
        // 2) 갤러리에 같은 것이 있으면 새로 받지도 쓰지도 않음
        (here?.length() ?: img.size.takeIf { it > 0 })?.let { size -> saver.findComplete(album, name, size)?.let { return it } }
        // 3) 없으면 받아서 넣고 받은 것은 지움
        val file = here ?: fetch.get(img, temp.apply { mkdirs() })
        try {
            return saver.write(album, name) { out -> file.inputStream().use { it.copyTo(out, 64 * 1024) } }
        } finally {
            if (here == null) file.delete()
        }
    }

    companion object {
        private const val TAG = "GalleryExport"

        /** 갤러리·ZIP 으로 저장한 책은 이미 폰에 있음 */
        fun canExport(storage: String) = OfflineSaver.canSave(storage)
    }
}

/** 갤러리로 보내는 일 (앱을 꺼도 계속). 여러 권이면 고른 차례로 한 권씩 */
class GalleryExportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private val archiveId = inputData.getLong(KEY_ID, -1)

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("갤러리에 저장 준비 중...", 0, 0, null)

    private fun foreground(head: String, done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, head, done, total, text, stop = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
        val noteId = Notifications.ID_GALLERY_BASE + archiveId.toInt()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(noteId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(noteId, n)
    }

    override suspend fun doWork(): Result {
        val post = app.database.archiveDao().get(archiveId) ?: return Result.success()
        if (io.github.arcadownloader.ui.Permissions.needsStorage(applicationContext)) return finish(post, 0, post.imageCount, null, null, "저장소 권한이 필요해요")
        var shownAt = 0L
        val done = try {
            GalleryExport(app, MediaSaver.create(applicationContext, app.settings.current().rootFolder)).run(post) { i, total ->
                setProgress(workDataOf(KEY_DONE to i, KEY_TOTAL to total))
                val now = System.currentTimeMillis()
                if (i == 0 || now - shownAt > 700) {
                    shownAt = now
                    runCatching { setForeground(foreground("갤러리에 저장 중 $i/${total}장", i, total, post.title)) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("GalleryExport", "실패: ${e.javaClass.simpleName}")
            return finish(post, 0, post.imageCount, null, null, e.message ?: "저장하지 못했어요")
        }
        if (done.offline && runAttemptCount < MAX_RETRIES) return Result.retry()
        return finish(post, done.saved, done.missed, done.album, done.first, done.why)
    }

    /** 실패해도 success 로 끝냄: 뒤에 기다리는 책까지 취소되지 않게 */
    private fun finish(post: ArchivePost, saved: Int, missed: Int, album: String?, first: Uri?, why: String?): Result {
        Notifications.galleryDone(applicationContext, post.id, post.title, saved, missed, album, first, why)
        return Result.success(
            workDataOf(
                KEY_SAVED to saved, KEY_MISSED to missed, KEY_ALBUM to album, KEY_FIRST to first?.toString(),
                KEY_WHY to why?.take(200), KEY_AT to System.currentTimeMillis(),
            )
        )
    }

    companion object {
        private const val CHAIN = "gallery-export"
        private const val MAX_RETRIES = 5
        private const val KEY_ID = "archive_id"
        private const val KEY_DONE = "done"
        private const val KEY_TOTAL = "total"
        private const val KEY_SAVED = "saved"
        private const val KEY_MISSED = "missed"
        private const val KEY_ALBUM = "album"
        private const val KEY_FIRST = "first"
        private const val KEY_WHY = "why"
        private const val KEY_AT = "at"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private fun tag(id: Long) = "gallery-$id"

        /** 예약 (화면을 나가도 끝까지). 이미 저장하고 있는 책은 또 넣지 않음 */
        fun start(app: ArcaApp, ids: List<Long>) = scope.launch {
            val wm = WorkManager.getInstance(app)
            for (id in ids) {
                if (wm.getWorkInfosByTagFlow(tag(id)).first().any { !it.state.isFinished }) continue
                val request = OneTimeWorkRequestBuilder<GalleryExportWorker>()
                    .setInputData(workDataOf(KEY_ID to id))
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                    .addTag(tag(id))
                    // 앱에 다 받아 둔 책은 인터넷 없이도
                    .apply {
                        if (!ViewCache.isOffline(app, id) || OfflineSaver.missing(app, id) > 0)
                            setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    }
                    .build()
                wm.enqueueUniqueWork(CHAIN, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
            }
        }

        /** 기다리는 책까지 모두 멈춤. 다시 누르면 저장한 쪽은 건너뜀 */
        fun stop(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(CHAIN) }

        /** 책 정보 화면에 보일 상태. null = 저장한 적 없음(또는 오래됨) */
        fun observe(context: Context, id: Long): Flow<GalleryState?> = WorkManager.getInstance(context).getWorkInfosByTagFlow(tag(id)).map { all ->
            val running = all.firstOrNull { !it.state.isFinished }
            when {
                running?.state == WorkInfo.State.RUNNING ->
                    GalleryState(working = true, done = running.progress.getInt(KEY_DONE, 0), total = running.progress.getInt(KEY_TOTAL, 0))
                running != null -> GalleryState(working = true)
                else -> all.filter { it.state == WorkInfo.State.SUCCEEDED }.maxByOrNull { it.outputData.getLong(KEY_AT, 0) }?.outputData?.let { d ->
                    GalleryState(false, d.getInt(KEY_SAVED, 0), d.getInt(KEY_SAVED, 0) + d.getInt(KEY_MISSED, 0), d.getString(KEY_ALBUM), d.getString(KEY_FIRST), d.getString(KEY_WHY))
                }
            }
        }
    }
}

/** 한 책의 갤러리 저장 상태. 끝났으면 [done] = 저장한 장수, [total] = 전체 장수 */
data class GalleryState(
    val working: Boolean, val done: Int = 0, val total: Int = 0,
    val album: String? = null, val first: String? = null, val why: String? = null,
)
