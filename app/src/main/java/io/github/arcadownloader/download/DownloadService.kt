package io.github.arcadownloader.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.save.SaveWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 대기열을 하나씩 처리하는 포그라운드 서비스 (type=dataSync).
 * 대기열은 Room 에 있으므로 앱이 꺼져도 남아 있고, 앱을 다시 열거나 새로 공유하면 이어서 받는다.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var worker: Job? = null
    private var restartRequested = false // 메인 스레드에서만 접근
    private var wakeLock: PowerManager.WakeLock? = null

    private val app get() = application as ArcaApp
    private val dao get() = app.database.postDao()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isActive == true) {
            restartRequested = true
        } else {
            worker = scope.launch { runQueue() }
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean = try {
        val n = Notifications.progress(this, ProgressTracker.state.value)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, Notifications.ID_PROGRESS, n, type)
        true
    } catch (e: Exception) {
        // Android 12+ 에서 백그라운드 시작이 막힌 경우 등: 앱을 열면 다시 시작된다
        Log.w(TAG, "startForeground 실패", e)
        false
    }

    private suspend fun runQueue() {
        acquireWakeLock()
        dao.resetRunning()
        ProgressTracker.reset()
        val ticker = scope.launch {
            while (isActive) {
                ProgressTracker.tick(1000)
                refreshNotification()
                delay(1000)
            }
        }
        val processed = java.util.concurrent.atomic.AtomicInteger(0)
        try {
            while (true) {
                // 두 줄이 따로 동시에: 아카·트위터 등은 하나씩 차례로, 사이트에서 받은 파일은 따로 (최대 SITE_PARALLEL 개 함께)
                // 둘 다 할 일이 없을 때만 끝냄 (한쪽이 받는 동안 다른 쪽에 새로 들어오면 바로 받게)
                mainIdle = false
                siteIdle = false
                kotlinx.coroutines.coroutineScope {
                    launch {
                        while (true) {
                            val post = dao.nextQueuedMain()
                            if (post != null) {
                                mainIdle = false
                                processPost(post)
                                processed.incrementAndGet()
                                continue
                            }
                            mainIdle = true
                            if (siteIdle) break
                            delay(700)
                        }
                    }
                    launch {
                        val running = mutableListOf<Job>()
                        while (true) {
                            running.removeAll { !it.isActive }
                            if (running.size < SITE_PARALLEL) {
                                val post = dao.nextQueuedSite()
                                if (post != null) {
                                    dao.markRunning(post.id)
                                    siteIdle = false
                                    running += launch { processSite(post); processed.incrementAndGet() }
                                    continue
                                }
                            }
                            siteIdle = running.isEmpty()
                            if (siteIdle && mainIdle) break
                            delay(700)
                        }
                    }
                }
                // 마지막 확인과 종료를 메인 스레드에서 해서, 그 사이에 새로 공유된 글을 놓치지 않게 한다
                val again = withContext(Dispatchers.Main) {
                    if (restartRequested) {
                        restartRequested = false
                        true
                    } else false
                }
                if (!again) break
            }
        } finally {
            ticker.cancel()
            ProgressTracker.reset()
            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                if (processed.get() > 0) Notifications.allDone(this@DownloadService, processed.get())
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                releaseWakeLock()
                stopSelf()
            }
        }
    }

    private suspend fun processPost(post: PostEntity) {
        dao.markRunning(post.id)
        val settings = app.settings.current()
        val waiting = (dao.countActive() - 1).coerceAtLeast(0)
        ProgressTracker.update {
            it.copy(postId = post.id, url = post.url, title = post.title, done = 0, total = 0, queued = waiting)
        }
        var title: String? = post.title
        var total = 0
        val job = scope.launch {
            try {
                // 사이트에서 브라우저가 만든 파일(이미 꺼내 둠): 받을 것 없이 바로 마무리
                val siteDir = PendingFiles.dir(this@DownloadService, post.id)
                if (io.github.arcadownloader.core.UrlExtractor.isSite(post.url) && SiteJobs.takeLocal(this@DownloadService, post.url, siteDir)) {
                    val n = SiteJobs.afterDownload(this@DownloadService, post.url, siteDir)
                    title = post.title
                    dao.markReview(post.id, n, n, null)
                    if (settings.autoSave) {
                        dao.setStatus(post.id, PostStatus.SAVING, null)
                        SaveWorker.enqueue(this@DownloadService, post.id, settings.defaultSaveMode, null)
                    } else {
                        Notifications.reviewReady(this@DownloadService, post.id, post.title ?: "사이트 파일", n, n)
                    }
                    return@launch
                }
                val downloader = PostDownloader(
                    app.http,
                    app.settings.deviceToken(),
                    teraClient = io.github.arcadownloader.source.TeraBoxSession.client(app.http),
                    teraLoggedIn = withContext(Dispatchers.Main) { io.github.arcadownloader.source.TeraBoxSession.isLoggedIn() },
                    onTeraSubfolders = { urls -> for (u in urls) app.enqueueIfNew(u) },
                    arcaAccount = io.github.arcadownloader.source.ArcaSession.account(this@DownloadService, app.http),
                    preset = if (io.github.arcadownloader.core.UrlExtractor.isSite(post.url)) SiteJobs.postInfo(this@DownloadService, post.url) else null,
                )
                val dir = PendingFiles.dir(this@DownloadService, post.id)
                val result = downloader.download(
                    postUrl = post.url,
                    concurrency = settings.concurrency,
                    targetFor = { PendingTarget(dir) },
                    onMeta = { t, n ->
                        title = t; total = n
                        dao.updateMeta(post.id, t, n)
                    },
                    onCount = { n -> dao.updateDownloaded(post.id, n) },
                )
                if (result.downloaded == 0) {
                    throw java.io.IOException("파일을 하나도 받지 못했어요 (잠시 뒤 다시 공유해 보세요)")
                }
                // 사이트에서 받은 ZIP 은 풀어서 사진·영상만
                if (io.github.arcadownloader.core.UrlExtractor.isSite(post.url)) {
                    val n = SiteJobs.afterDownload(this@DownloadService, post.url, dir)
                    dao.markReview(post.id, n, n, null)
                    if (settings.autoSave) {
                        dao.setStatus(post.id, PostStatus.SAVING, null)
                        SaveWorker.enqueue(this@DownloadService, post.id, settings.defaultSaveMode, null)
                    } else {
                        Notifications.reviewReady(this@DownloadService, post.id, result.title, n, n)
                    }
                    return@launch
                }
                val error = if (result.downloaded < result.total) "${result.total - result.downloaded}장 실패" else null
                dao.markReview(post.id, result.downloaded, result.total, error)
                if (post.url in app.settings.migrateUrls()) {
                    // 드라이브 글 옮기기: 확인 없이 텔레그램 + 메가로
                    dao.setStatus(post.id, PostStatus.SAVING, error)
                    SaveWorker.enqueue(this@DownloadService, post.id, io.github.arcadownloader.data.SaveMode.CLOUD, null)
                } else if (settings.autoSave) {
                    // 확인 없이 바로 저장
                    dao.setStatus(post.id, PostStatus.SAVING, error)
                    SaveWorker.enqueue(this@DownloadService, post.id, settings.defaultSaveMode, null)
                } else {
                    Notifications.reviewReady(this@DownloadService, post.id, result.title, result.downloaded, result.total)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TeraBoxSplitException) {
                // 파일 없이 폴더만 있던 테라박스 공유: 폴더별 대기열로 나눴으니 이 항목은 지운다
                dao.delete(post.id)
            } catch (e: Exception) {
                Log.w(TAG, "게시글 실패: ${post.url}", e)
                val message = e.message ?: e.javaClass.simpleName
                dao.finish(post.id, PostStatus.FAILED, 0, total, message, null)
                Notifications.postFailed(
                    this@DownloadService, post.id, post.url, title, message,
                    offerBrowser = e is CloudflareBlockedException,
                    offerArcaLogin = e is RegionBlockedException,
                )
            }
        }
        // 화면에서 진행 중인 글을 삭제하면 다운로드를 멈춘다
        val watcher = scope.launch {
            dao.observeById(post.id).first { it == null }
            job.cancel()
        }
        // 대기 개수 갱신
        val queueWatcher = scope.launch {
            dao.observeQueuedCount().collect { q -> ProgressTracker.update { it.copy(queued = q) } }
        }
        job.join()
        watcher.cancel()
        // 삭제됐거나 실패한 글의 임시 파일은 지운다
        val after = dao.get(post.id)
        if (after == null || after.status == PostStatus.FAILED) PendingFiles.delete(this, post.id)
        queueWatcher.cancel()
    }

    @Volatile private var mainIdle = false
    @Volatile private var siteIdle = false

    /** 사이트에서 받은 파일 하나 (아카 대기열과 따로). 진행은 SiteProgress 에 */
    private suspend fun processSite(post: PostEntity) {
        val settings = app.settings.current()
        val dir = PendingFiles.dir(this, post.id)
        val job = scope.launch {
            try {
                if (!SiteJobs.takeLocal(this@DownloadService, post.url, dir)) {
                    SiteJobs.download(this@DownloadService, app.http, post.url, dir) { read, total -> SiteProgress.set(post.id, read, total) }
                }
                val n = SiteJobs.afterDownload(this@DownloadService, post.url, dir)
                dao.markReview(post.id, n, n, null)
                if (settings.autoSave) {
                    dao.setStatus(post.id, PostStatus.SAVING, null)
                    SaveWorker.enqueue(this@DownloadService, post.id, settings.defaultSaveMode, null)
                } else {
                    Notifications.reviewReady(this@DownloadService, post.id, post.title ?: "사이트 파일", n, n)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "사이트 파일 실패: ${post.id}", e)
                val message = e.message ?: e.javaClass.simpleName
                dao.finish(post.id, PostStatus.FAILED, 0, 1, message, null)
                Notifications.postFailed(this@DownloadService, post.id, post.url, post.title, message, offerBrowser = false)
            } finally {
                SiteProgress.remove(post.id)
            }
        }
        val watcher = scope.launch {
            dao.observeById(post.id).first { it == null }
            job.cancel()
        }
        job.join()
        watcher.cancel()
        val after = dao.get(post.id)
        if (after == null || after.status == PostStatus.FAILED) PendingFiles.delete(this, post.id)
    }

    private var lastNotified = 0L
    private fun refreshNotification() {
        if (!Notifications.canNotify(this)) return
        val now = System.currentTimeMillis()
        if (now - lastNotified < 900) return
        lastNotified = now
        try {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm.notify(Notifications.ID_PROGRESS, Notifications.progress(this, ProgressTracker.state.value))
        } catch (_: SecurityException) {
        }
    }

    @Suppress("WakelockTimeout")
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ArcaDownloader:download").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"
        private const val SITE_PARALLEL = 3

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "서비스 시작 실패 (앱을 열면 다시 시작됨)", e)
            }
        }
    }
}
