package io.github.arcadownloader.save

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import io.github.arcadownloader.core.DriveQuota
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.DriveForm
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.drive.DriveAuthException
import io.github.arcadownloader.drive.DriveHttpException
import java.util.concurrent.TimeUnit
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.data.SaveMode
import io.github.arcadownloader.download.MediaSaver
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.download.PendingFiles
import kotlinx.coroutines.CancellationException
import java.io.File

/** 결과: 완료 알림을 눌렀을 때 열 곳 */
data class SaveResult(val saved: Int, val openUri: Uri?, val location: String)

/**
 * 확인을 마친 글을 저장 (WorkManager: 앱을 꺼도 계속).
 * 저장이 끝나면 임시 폴더(filesDir/pending/<글ID>)를 지운다.
 */
class SaveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private val dao = app.database.postDao()
    private val postId = inputData.getLong(KEY_POST, -1)
    private val mode = SaveMode.entries.firstOrNull { it.name == inputData.getString(KEY_MODE) } ?: SaveMode.GALLERY
    private val form = DriveForm.entries.firstOrNull { it.name == inputData.getString(KEY_FORM) } ?: DriveForm.FILES

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("저장 준비 중...", 0, 0, null)

    private fun foreground(title: String, done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, title, done, total, text)
        val id = Notifications.ID_SAVE_BASE + postId.toInt()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id, n)
    }

    /** 진행 알림 갱신 */
    private var lastProgressAt = 0L

    /** 진행 알림 갱신 (예: "드라이브 업로드 중 12/37장 · 제목") */
    suspend fun progress(label: String, done: Int, total: Int, text: String) {
        val now = System.currentTimeMillis()
        if (done in 1 until total && now - lastProgressAt < 700) return
        lastProgressAt = now
        val head = if (label == "드라이브 업로드 중" && total == 100 && text.contains('@') && done <= 100) "$label $done%" else "$label $done/${total}장"
        runCatching { setForeground(foreground(head, done, total, text)) }
    }

    override suspend fun doWork(): Result {
        val post = dao.get(postId) ?: return Result.success()
        val files = PendingFiles.list(applicationContext, postId)
        if (files.isEmpty()) {
            dao.finish(postId, PostStatus.FAILED, 0, post.total, "저장할 파일이 없어요", null)
            return Result.success()
        }
        if (mode == SaveMode.DRIVE && !SaveMode.DRIVE_ENABLED) {
            // 예전에 드라이브로 예약된 저장: 파일은 그대로 두고 확인 대기로 돌려놓음
            dao.setStatus(postId, PostStatus.REVIEW, "구글 드라이브 저장은 꺼져 있어요. 갤러리나 ZIP 으로 저장해 주세요")
            return Result.success()
        }
        dao.setStatus(postId, PostStatus.SAVING)
        val title = post.title ?: FileNames.albumName(null)
        return try {
            val result = when (mode) {
                SaveMode.GALLERY -> saveToGallery(post, title, files)
                SaveMode.ZIP -> saveToZip(post, files)
                SaveMode.DRIVE -> saveToDrive(post, title, files)
                SaveMode.CLOUD -> saveToCloud(post, title, files)
            }
            if (mode == SaveMode.GALLERY || mode == SaveMode.ZIP) recordDevice(post, title, files, mode, result.openUri)
            dao.finish(postId, PostStatus.DONE, result.saved, post.total, null, result.openUri?.toString())
            dao.setSaveMode(postId, mode.name)
            // 저장이 끝나면 임시 파일 삭제 (썸네일은 filesDir/thumbs 에 남김)
            PendingFiles.delete(applicationContext, postId)
            Notifications.saveDone(applicationContext, postId, mode, title, result.saved, result.openUri, result.location)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: DriveFullException) {
            // 모든 계정이 가득 참: 업로드 멈춤, 파일은 폰 임시 폴더에 보관
            dao.setStatus(postId, PostStatus.REVIEW, e.message)
            Notifications.driveFull(applicationContext, postId, title)
            Result.success()
        } catch (e: io.github.arcadownloader.cloud.CloudNotReadyException) {
            // 텔레그램/메가 설정·로그인 필요, 메가 용량 부족: 파일은 폰에 보관하고 확인 대기로
            dao.setStatus(postId, PostStatus.REVIEW, e.message)
            Notifications.saveFailed(applicationContext, postId, title, e.message ?: "저장 실패")
            Result.success()
        } catch (e: Exception) {
            val retryable = (e is java.io.IOException && e !is DriveAuthException &&
                !(e is DriveHttpException && !e.retryable) &&
                !(e is io.github.arcadownloader.cloud.TelegramException && !e.retryable)) ||
                (e is io.github.arcadownloader.core.MegaException && io.github.arcadownloader.core.Mega.retryable(e.code))
            if (retryable && runAttemptCount < MAX_RETRIES) {
                Log.w(TAG, "저장 실패, 나중에 재시도 (${runAttemptCount + 1})", e)
                dao.setStatus(postId, PostStatus.SAVING, "재시도 대기 중: ${e.message}")
                return Result.retry()
            }
            Log.w(TAG, "저장 실패", e)
            // 파일은 그대로 두고 다시 확인 대기로 → 다시 저장할 수 있게
            dao.setStatus(postId, PostStatus.REVIEW, "저장 실패: ${e.message}")
            Notifications.saveFailed(applicationContext, postId, title, e.message ?: "저장 실패")
            Result.success()
        }
    }

    private suspend fun saveToGallery(post: PostEntity, title: String, files: List<File>): SaveResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            androidx.core.content.ContextCompat.checkSelfPermission(applicationContext, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) throw IllegalStateException("저장소 권한이 필요합니다. 앱을 열어 권한을 허용한 뒤 다시 저장하세요.")
        val settings = app.settings.current()
        val saver = MediaSaver.create(applicationContext, settings.rootFolder)
        val album = FileNames.albumName(post.title)
        var first: Uri? = null
        files.forEachIndexed { i, f ->
            progress("갤러리에 저장 중", i, files.size, title)
            // 이미 같은 이름의 완성된 파일이 있으면 건너뛰기 (다시 공유하면 빠진 것만 채우기)
            val uri = saver.findComplete(album, f.name)
                ?: saver.write(album, f.name) { out -> f.inputStream().use { it.copyTo(out, 64 * 1024) } }
            if (first == null) first = uri
        }
        return SaveResult(files.size, first, "Pictures/${settings.rootFolder}/$album")
    }

    private suspend fun saveToZip(post: PostEntity, files: List<File>): SaveResult {
        val name = FileNames.albumName(post.title)
        val uri = ZipSaver.save(applicationContext, name, files) { done ->
            progress("ZIP 만드는 중", done, files.size, name)
        }
        return SaveResult(files.size, uri, "Download/$name.zip")
    }

    /** 갤러리/ZIP 으로 저장한 글도 보관함에 "기기 저장" 으로 기록 (썸네일 + 위치만) */
    private suspend fun recordDevice(post: PostEntity, title: String, files: List<File>, mode: SaveMode, uri: Uri?) {
        try {
            val archive = app.database.archiveDao()
            val thumbDir = Thumbnails.dir(applicationContext, post.id)
            val thumbs = files.mapIndexed { i, f ->
                progress("썸네일 만드는 중", i, files.size, title)
                Thumbnails.create(applicationContext, f, Thumbnails.fileFor(thumbDir, f.name))
            }
            val id = archive.insert(
                ArchivePost(
                    sourcePostId = post.id,
                    postUrl = post.url,
                    title = title,
                    channel = io.github.arcadownloader.core.UrlExtractor.channelOf(post.url),
                    storage = if (mode == SaveMode.ZIP) ArchiveStorage.ZIP else ArchiveStorage.GALLERY,
                    state = ArchiveState.DONE,
                    location = uri?.toString(),
                    imageCount = files.size,
                    totalBytes = files.sumOf { it.length() },
                )
            )
            archive.insertImages(files.mapIndexed { i, f ->
                ArchiveImage(archiveId = id, idx = i + 1, fileName = f.name, thumbPath = thumbs[i]?.path, size = f.length())
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "보관함 기록 실패 (저장은 완료됨)", e)
        }
    }

    private suspend fun saveToDrive(post: PostEntity, title: String, files: List<File>): SaveResult {
        val settings = app.settings.current()
        val uploader = DriveUploader(applicationContext) { label, done, total, text -> progress(label, done, total, text) }
        val r = uploader.upload(post, title, files, form, settings.driveMarginMb * DriveQuota.MB)
        return SaveResult(r.uploaded, Uri.parse(DriveApi.folderUrl(r.folderId)), "${r.email} · ${DriveApi.ROOT_FOLDER_NAME}/$title")
    }

    private suspend fun saveToCloud(post: PostEntity, title: String, files: List<File>): SaveResult {
        val r = io.github.arcadownloader.cloud.CloudUploader(applicationContext) { label, done, total, text -> progress(label, done, total, text) }
            .upload(post, title, files)
        if (post.url in app.settings.migrateUrls()) replaceDriveRecords(post.url, r.archiveId)
        return SaveResult(r.uploaded, r.openUrl?.let(Uri::parse), r.location)
    }

    /** 드라이브 글 옮기기 끝: 분류·날짜를 새 기록으로 옮기고 드라이브 기록은 지움 (드라이브 파일은 그대로) */
    private suspend fun replaceDriveRecords(url: String, newId: Long) {
        try {
            val archive = app.database.archiveDao()
            val olds = archive.driveByUrl(url)
            val first = olds.firstOrNull()
            val fresh = archive.get(newId)
            if (first != null && fresh != null) {
                archive.update(fresh.copy(title = first.title, categoryId = first.categoryId, createdAt = first.createdAt))
            }
            for (old in olds) {
                val imgs = archive.images(old.id)
                archive.deleteImages(old.id)
                archive.deletePost(old.id)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    imgs.mapNotNull { it.thumbPath }.forEach { File(it).delete() }
                    io.github.arcadownloader.viewer.ViewCache.delete(applicationContext, old.id)
                    io.github.arcadownloader.viewer.Cleaned.dir(applicationContext, old.id).deleteRecursively()
                }
            }
            app.settings.removeMigrateUrl(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "드라이브 기록 바꾸기 실패 (저장은 완료됨)", e)
        }
    }

    companion object {
        private const val TAG = "SaveWorker"
        private const val MAX_RETRIES = 6
        const val KEY_POST = "post_id"
        const val KEY_MODE = "mode"
        const val KEY_FORM = "form"

        /** 저장 예약. 드라이브는 "와이파이에서만" 설정이면 와이파이(무제한 데이터)일 때만 실행 */
        suspend fun enqueue(context: Context, postId: Long, mode: SaveMode, form: DriveForm? = null) {
            val settings = (context.applicationContext as ArcaApp).settings.current()
            val builder = OneTimeWorkRequestBuilder<SaveWorker>()
                .setInputData(workDataOf(KEY_POST to postId, KEY_MODE to mode.name, KEY_FORM to (form ?: settings.driveForm).name))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("save")
            if (mode == SaveMode.DRIVE || mode == SaveMode.CLOUD) {
                builder.setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                        .build()
                )
            }
            val request = builder.build()
            WorkManager.getInstance(context).enqueueUniqueWork("save-$postId", ExistingWorkPolicy.KEEP, request)
        }
    }
}
