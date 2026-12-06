package io.github.arcadownloader.save

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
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

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("저장 준비 중...", 0, 0, null)

    private fun foreground(title: String, done: Int, total: Int, text: String?): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, title, done, total, text)
        val id = Notifications.ID_SAVE_BASE + postId.toInt()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id, n)
    }

    /** 진행 알림 갱신 */
    suspend fun progress(label: String, done: Int, total: Int, title: String) {
        runCatching { setForeground(foreground("$label $done/${total}장", done, total, title)) }
    }

    override suspend fun doWork(): Result {
        val post = dao.get(postId) ?: return Result.success()
        val files = PendingFiles.list(applicationContext, postId)
        if (files.isEmpty()) {
            dao.finish(postId, PostStatus.FAILED, 0, post.total, "저장할 파일이 없어요", null)
            return Result.success()
        }
        dao.setStatus(postId, PostStatus.SAVING)
        val title = post.title ?: FileNames.albumName(null)
        return try {
            val result = when (mode) {
                SaveMode.GALLERY -> saveToGallery(post, title, files)
                SaveMode.ZIP -> saveToZip(post, files)
            }
            dao.finish(postId, PostStatus.DONE, result.saved, post.total, null, result.openUri?.toString())
            dao.setSaveMode(postId, mode.name)
            PendingFiles.delete(applicationContext, postId)
            Notifications.saveDone(applicationContext, postId, mode, title, result.saved, result.openUri)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "저장 실패", e)
            // 파일은 그대로 두고 다시 확인 대기로 → 다시 저장할 수 있게
            dao.setStatus(postId, PostStatus.REVIEW, "저장 실패: ${e.message}")
            Notifications.saveFailed(applicationContext, postId, title, e.message ?: "저장 실패")
            Result.failure()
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

    companion object {
        private const val TAG = "SaveWorker"
        const val KEY_POST = "post_id"
        const val KEY_MODE = "mode"

        fun enqueue(context: Context, postId: Long, mode: SaveMode) {
            val request = OneTimeWorkRequestBuilder<SaveWorker>()
                .setInputData(workDataOf(KEY_POST to postId, KEY_MODE to mode.name))
                .addTag("save")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("save-$postId", ExistingWorkPolicy.KEEP, request)
        }
    }
}
