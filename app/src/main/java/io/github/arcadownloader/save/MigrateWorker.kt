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
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.cloud.CloudNotReadyException
import io.github.arcadownloader.cloud.CloudUploader
import io.github.arcadownloader.cloud.TelegramException
import io.github.arcadownloader.core.Mega
import io.github.arcadownloader.core.MegaException
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.drive.DriveAuthException
import io.github.arcadownloader.drive.DriveHttpException
import io.github.arcadownloader.drive.DriveNotFoundException
import io.github.arcadownloader.viewer.ViewCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * 보관함의 드라이브 글 하나를 텔레그램(사진) + 메가(영상)로 옮긴다.
 * 드라이브에서 원본을 filesDir/migrate/<글ID>/ 로 받고 → 새 "텔레그램 + 메가" 기록으로 올린 뒤 → 드라이브 기록을 지운다.
 * 드라이브의 파일은 지우지 않는다. 여러 글은 하나씩 차례로 (텔레그램 속도 제한).
 */
class MigrateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private val dao = app.database.archiveDao()
    private val archiveId = inputData.getLong(KEY_ARCHIVE, -1)

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("옮기기 준비 중...", 0, 0, null)

    private fun foreground(title: String, done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, title, done, total, text)
        val id = Notifications.ID_MIGRATE_BASE + 50000 + archiveId.toInt()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id, n)
    }

    private var lastProgressAt = 0L

    /** 보관함 화면에 보일 현재 단계 */
    private suspend fun stage(text: String) {
        runCatching { setProgress(workDataOf(KEY_TEXT to text, KEY_TITLE to title)) }
    }

    private var title = ""

    private suspend fun progress(label: String, done: Int, total: Int, text: String) {
        stage("$label $done/$total")
        val now = System.currentTimeMillis()
        if (done in 1 until total && now - lastProgressAt < 700) return
        lastProgressAt = now
        runCatching { setForeground(foreground("$label $done/${total}장", done, total, text)) }
    }

    override suspend fun doWork(): Result {
        val old = dao.get(archiveId) ?: return Result.success()
        if (!ArchiveStorage.isDrive(old.storage) || old.state != ArchiveState.DONE) return Result.success()
        val dir = File(applicationContext.filesDir, "migrate/$archiveId")
        title = old.title
        stage("준비 중")
        return try {
            val uploader = CloudUploader(applicationContext) { label, done, total, text -> progress(label, done, total, text) }
            uploader.readyConfig()
            val images = dao.images(old.id)
            val files = fetchFromDrive(old, images, dir)
            if (files.isEmpty()) {
                return fail(old, "드라이브에 남아 있는 파일이 없어요")
            }
            val record = dao.findMigrating(old.postUrl) ?: createRecord(old, images, files)
            val r = uploader.uploadRecord(record, old.title, old.postUrl, files)

            // 분류·날짜는 그대로, 드라이브 기록은 지움 (썸네일 파일은 새 기록이 같이 씀)
            dao.get(record.id)?.let { dao.update(it.copy(categoryId = old.categoryId, createdAt = old.createdAt, lastViewedAt = old.lastViewedAt)) }
            dao.deleteImages(old.id)
            dao.deletePost(old.id)
            withContext(Dispatchers.IO) {
                ViewCache.delete(applicationContext, old.id)
                dir.deleteRecursively()
            }
            Notifications.migrateResult(applicationContext, old.id, old.title, true, "${r.uploaded}개 · ${r.location}", r.openUrl?.let(Uri::parse))
            Result.success(workDataOf(KEY_TITLE to old.title))
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudNotReadyException) {
            fail(old, e.message)
        } catch (e: DriveAuthException) {
            fail(old, "드라이브 다시 로그인이 필요해요 (${old.accountEmail})")
        } catch (e: Exception) {
            val retryable = (e is IOException && !(e is DriveHttpException && !e.retryable) && !(e is TelegramException && !e.retryable)) ||
                (e is MegaException && Mega.retryable(e.code))
            if (retryable && runAttemptCount < MAX_RETRIES) {
                Log.w(TAG, "옮기기 실패, 나중에 재시도 (${runAttemptCount + 1})", e)
                stage("잠시 뒤 다시 시도: ${e.message}")
                return Result.retry()
            }
            val msg = if (e is DriveHttpException) "드라이브에서 받을 수 없어요: ${e.message}" else e.message
            fail(old, msg)
        }
    }

    private fun fail(old: ArchivePost, message: String?): Result {
        Log.w(TAG, "옮기기 실패: $message")
        Notifications.migrateResult(applicationContext, old.id, old.title, false, message ?: "옮기기 실패", null)
        // 받아 둔 파일은 남겨서 다시 옮길 때 드라이브에서 또 받지 않게.
        // 실패여도 success 로 끝내야 줄 선 다음 글이 계속 진행됨 (오류는 출력값으로 화면에 표시)
        return Result.success(workDataOf(KEY_TITLE to old.title, KEY_ERROR to (message ?: "옮기기 실패")))
    }

    /** 드라이브에서 원본 받기 (이미 받은 파일은 건너뜀). 드라이브에 없는 사진은 빼고 */
    private suspend fun fetchFromDrive(old: ArchivePost, images: List<ArchiveImage>, dir: File): List<File> {
        val email = old.accountEmail ?: throw IOException("계정 정보 없음")
        val api = DriveApi(applicationContext, app.http, email)
        withContext(Dispatchers.IO) { dir.mkdirs() }
        val total = images.size
        if (old.storage == ArchiveStorage.DRIVE_ZIP) {
            val missing = images.filter { !File(dir, it.fileName).isFile }
            if (missing.isNotEmpty()) {
                val zipId = old.driveZipFileId ?: throw IOException("드라이브 ZIP 정보 없음")
                val zip = File(dir, "_post.zip.part")
                try {
                    progress("드라이브에서 받는 중", 0, total, old.title)
                    withContext(Dispatchers.IO) {
                        zip.outputStream().use { out -> api.download(zipId, out) { _, _ -> } }
                        val wanted = images.map { it.fileName }.toSet()
                        ZipInputStream(zip.inputStream().buffered()).use { zin ->
                            while (true) {
                                val entry = zin.nextEntry ?: break
                                val name = File(entry.name).name
                                if (entry.isDirectory || name !in wanted) continue
                                val part = File(dir, "$name.part")
                                part.outputStream().use { zin.copyTo(it) }
                                part.renameTo(File(dir, name))
                            }
                        }
                    }
                } finally {
                    withContext(Dispatchers.IO) { zip.delete() }
                }
            }
        } else {
            images.forEachIndexed { i, img ->
                val target = File(dir, img.fileName)
                val fileId = img.driveFileId
                if (target.isFile || fileId == null || img.missing) return@forEachIndexed
                progress("드라이브에서 받는 중", i, total, old.title)
                val part = File(dir, img.fileName + ".part")
                try {
                    withContext(Dispatchers.IO) {
                        part.outputStream().use { out -> api.download(fileId, out) { _, _ -> } }
                        if (!part.renameTo(target)) throw IOException("파일 저장 실패")
                    }
                } catch (e: DriveNotFoundException) {
                    part.delete()
                    dao.setMissing(img.id, true)
                }
            }
        }
        return images.map { File(dir, it.fileName) }.filter { it.isFile }
    }

    private suspend fun createRecord(old: ArchivePost, images: List<ArchiveImage>, files: List<File>): ArchivePost {
        val names = files.map { it.name }.toSet()
        val kept = images.filter { it.fileName in names }
        val id = dao.insert(
            ArchivePost(
                sourcePostId = null,
                postUrl = old.postUrl,
                title = old.title,
                channel = old.channel,
                storage = ArchiveStorage.CLOUD,
                state = ArchiveState.UPLOADING,
                imageCount = kept.size,
                totalBytes = files.sumOf { it.length() },
                createdAt = old.createdAt,
                categoryId = old.categoryId,
            )
        )
        dao.insertImages(kept.mapIndexed { i, img ->
            ArchiveImage(archiveId = id, idx = i + 1, fileName = img.fileName, thumbPath = img.thumbPath, size = files.first { it.name == img.fileName }.length())
        })
        return dao.get(id)!!
    }

    companion object {
        private const val TAG = "MigrateWorker"
        private const val MAX_RETRIES = 6
        const val KEY_ARCHIVE = "archive_id"
        const val KEY_TEXT = "text"
        const val KEY_TITLE = "title"
        const val KEY_ERROR = "error"
        const val TAG_MIGRATE = "migrate"
        const val UNIQUE = "migrate-to-cloud"

        /** 차례로 옮기기 예약 (이미 줄 선 글은 그대로) */
        suspend fun enqueue(context: Context, archiveIds: List<Long>) {
            val settings = (context.applicationContext as ArcaApp).settings.current()
            val wm = WorkManager.getInstance(context)
            for (id in archiveIds) {
                val request = OneTimeWorkRequestBuilder<MigrateWorker>()
                    .setInputData(workDataOf(KEY_ARCHIVE to id))
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                            .build()
                    )
                    .addTag("migrate")
                    .addTag("migrate-$id")
                    .build()
                wm.enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
            }
        }
    }
}
