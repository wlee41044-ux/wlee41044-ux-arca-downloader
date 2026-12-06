package io.github.arcadownloader.save

import android.content.Context
import android.util.Log
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.ArcaApi
import io.github.arcadownloader.core.DriveQuota
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.DriveAccount
import io.github.arcadownloader.data.DriveForm
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.drive.DriveAuthException
import io.github.arcadownloader.drive.DriveQuotaException
import kotlinx.coroutines.CancellationException
import java.io.File

/** 연결된 모든 계정이 가득 참 → 업로드 멈춤, 파일은 폰 임시 폴더에 보관 */
class DriveFullException(message: String) : Exception(message)

/** 업로드할 수 있는 계정이 없음 (계정 없음 / 모두 다시 로그인 필요) */
class DriveNotReadyException(message: String) : Exception(message)

data class DriveUploadResult(val archiveId: Long, val folderId: String, val email: String, val uploaded: Int)

/**
 * 여러 드라이브 계정 중 하나에 글 하나를 올린다.
 * - 우선순위가 높은 계정부터, 남은 용량이 (글 크기 + 여유분) 보다 적으면 다음 계정
 * - 올리는 도중 storageQuotaExceeded 가 나면 그 계정에 올라간 부분을 지우고 다음 계정에 처음부터 (한 글은 한 계정에만)
 * - 중간에 끊겨도(재시도) 같은 계정에서 이어서 올린다 (보관함 DB 에 올린 파일 기록)
 */
class DriveUploader(
    private val context: Context,
    /** 진행 표시: (제목줄 앞부분, 완료, 전체, 보조 문구) */
    private val progress: suspend (label: String, done: Int, total: Int, text: String) -> Unit,
) {
    private val app = ArcaApp.from(context)
    private val accounts = app.database.accountDao()
    private val archive = app.database.archiveDao()

    suspend fun upload(post: PostEntity, title: String, files: List<File>, form: DriveForm, marginBytes: Long): DriveUploadResult {
        val list = accounts.enabled()
        if (list.isEmpty()) {
            throw DriveNotReadyException("연결된 드라이브 계정이 없어요. 설정 > 드라이브 계정 관리에서 계정을 추가하세요.")
        }

        // 보관함은 네트워크 없이 보이도록 썸네일을 먼저 만든다
        val thumbDir = Thumbnails.dir(context, post.id)
        val thumbs = files.mapIndexed { i, f ->
            progress("썸네일 만드는 중", i, files.size, title)
            Thumbnails.create(context, f, Thumbnails.fileFor(thumbDir, f.name))
        }
        val totalBytes = files.sumOf { it.length() }

        var existing = archive.findUploading(post.id)
        // 이어 올리기: 지난번에 쓰던 계정을 먼저 시도
        val ordered = existing?.accountId?.let { id -> list.sortedBy { if (it.id == id) 0 else 1 } } ?: list
        val full = mutableListOf<DriveAccount>()
        val reauth = mutableListOf<DriveAccount>()

        for (acc in ordered) {
            val api = DriveApi(context, app.http, acc.email)
            val about = try {
                api.about()
            } catch (e: DriveAuthException) {
                accounts.setNeedsReauth(acc.id, true)
                reauth += acc
                continue
            }
            accounts.setQuota(acc.id, about.usage, about.limit)
            if (acc.needsReauth) accounts.setNeedsReauth(acc.id, false)

            val resumingHere = existing != null && existing.accountId == acc.id
            val already = if (resumingHere) archive.images(existing!!.id).filter { it.driveFileId != null }.sumOf { it.size } else 0L
            if (!DriveQuota.hasRoom(about.usage, about.limit, totalBytes - already, marginBytes)) {
                full += acc
                continue
            }
            if (full.isNotEmpty()) Notifications.driveSwitched(context, full.last().email, acc.email)
            if (existing != null && !resumingHere) {
                discard(existing)
                existing = null
            }

            try {
                return uploadTo(acc, api, post, title, files, thumbs, form, totalBytes, existing)
            } catch (e: DriveQuotaException) {
                Log.w(TAG, "${acc.email} 용량 부족 → 다음 계정", e)
                archive.findUploading(post.id)?.let { discard(it, api) }
                existing = null
                full += acc
            } catch (e: DriveAuthException) {
                accounts.setNeedsReauth(acc.id, true)
                reauth += acc
                archive.findUploading(post.id)?.let { discard(it, null) }
                existing = null
            }
        }

        if (full.isNotEmpty()) {
            throw DriveFullException(
                "드라이브 용량 부족: 연결된 계정(${full.joinToString { it.email }})이 모두 가득 찼어요. " +
                    "계정을 추가하거나 공간을 비운 뒤 다시 저장하세요. 파일은 폰에 보관 중이에요."
            )
        }
        throw DriveNotReadyException("다시 로그인 필요: ${reauth.joinToString { it.email }} (설정 > 드라이브 계정 관리)")
    }

    private suspend fun uploadTo(
        acc: DriveAccount,
        api: DriveApi,
        post: PostEntity,
        title: String,
        files: List<File>,
        thumbs: List<File?>,
        form: DriveForm,
        totalBytes: Long,
        resume: ArchivePost?,
    ): DriveUploadResult {
        val record = resume ?: run {
            val root = ensureRoot(acc, api)
            val folderId = api.createFolder(title, root)
            val id = archive.insert(
                ArchivePost(
                    sourcePostId = post.id,
                    postUrl = post.url,
                    title = title,
                    channel = ArcaApi.parsePostUrl(post.url)?.channel,
                    storage = if (form == DriveForm.ZIP) ArchiveStorage.DRIVE_ZIP else ArchiveStorage.DRIVE_FILES,
                    state = ArchiveState.UPLOADING,
                    accountId = acc.id,
                    accountEmail = acc.email,
                    driveFolderId = folderId,
                    imageCount = files.size,
                    totalBytes = totalBytes,
                )
            )
            archive.insertImages(files.mapIndexed { i, f ->
                ArchiveImage(archiveId = id, idx = i + 1, fileName = f.name, thumbPath = thumbs[i]?.path, size = f.length())
            })
            archive.get(id)!!
        }
        val folder = record.driveFolderId ?: throw IllegalStateException("드라이브 폴더 없음")
        val byName = files.associateBy { it.name }

        if (record.storage == ArchiveStorage.DRIVE_ZIP) {
            if (record.driveZipFileId == null) {
                val zip = File(context.cacheDir, "upload/${post.id}.zip")
                try {
                    ZipSaver.writeZipFile(zip, files) { done -> progress("ZIP 만드는 중", done, files.size, title) }
                    var lastPct = -1
                    val fileId = api.upload(zip, "$title.zip", "application/zip", folder) { bytes ->
                        lastPct = (bytes * 100 / zip.length().coerceAtLeast(1)).toInt()
                    }.also { lastPct = 100 }
                    progress("드라이브 업로드 중", lastPct, 100, acc.email)
                    archive.setZipFile(record.id, fileId)
                } finally {
                    zip.delete()
                }
            }
        } else {
            val images = archive.images(record.id)
            images.forEachIndexed { i, img ->
                if (img.driveFileId != null) return@forEachIndexed
                val f = byName[img.fileName] ?: return@forEachIndexed
                progress("드라이브 업로드 중", i, images.size, "$title · ${acc.email}")
                val fileId = api.upload(f, f.name, FileNames.mimeType(f.name), folder) { }
                archive.setUploaded(img.id, fileId)
            }
            progress("드라이브 업로드 중", images.size, images.size, "$title · ${acc.email}")
        }
        archive.setState(record.id, ArchiveState.DONE)
        return DriveUploadResult(record.id, folder, acc.email, files.size)
    }

    /** 계정마다 "아카 다운로더" 폴더 하나 */
    private suspend fun ensureRoot(acc: DriveAccount, api: DriveApi): String {
        acc.rootFolderId?.let { if (api.exists(it)) return it }
        val id = api.findFolder(DriveApi.ROOT_FOLDER_NAME, "root") ?: api.createFolder(DriveApi.ROOT_FOLDER_NAME, "root")
        accounts.setRootFolder(acc.id, id)
        return id
    }

    /** 올리다 만 글 정리: 드라이브 폴더 삭제(가능하면) + 보관함 기록 삭제 */
    private suspend fun discard(record: ArchivePost, api: DriveApi? = null) {
        val folder = record.driveFolderId
        if (folder != null) {
            val a = api ?: record.accountEmail?.let { DriveApi(context, app.http, it) }
            try {
                a?.delete(folder)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "올리다 만 폴더 삭제 실패 (${record.accountEmail})", e)
            }
        }
        archive.deleteImages(record.id)
        archive.deletePost(record.id)
    }

    companion object {
        private const val TAG = "DriveUploader"
    }
}
