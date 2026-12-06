package io.github.arcadownloader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.DriveAccount
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.drive.DriveAuthException
import io.github.arcadownloader.save.Thumbnails
import io.github.arcadownloader.viewer.ViewCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 보관함 필터 */
data class ArchiveFilter(
    val query: String = "",
    /** null=전체, "DRIVE", "DEVICE" */
    val kind: String? = null,
    val channel: String? = null,
    val accountEmail: String? = null,
)

data class ArchiveRow(
    val post: ArchivePost,
    val thumb: String?,
    /** 이 글이 저장된 계정이 연결이 끊겼거나 로그인이 만료됨 */
    val needsReauth: Boolean,
)

class ArchiveViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ArcaApp
    private val dao = app.database.archiveDao()
    private val accountDao = app.database.accountDao()

    val filter = MutableStateFlow(ArchiveFilter())
    val message = MutableStateFlow<String?>(null)
    val refreshing = MutableStateFlow(false)

    val accounts: StateFlow<List<DriveAccount>> =
        accountDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val all: Flow<List<ArchiveRow>> = combine(dao.observeDone(), dao.observeFirstImages(), accountDao.observeAll()) { posts, firsts, accs ->
        val thumbs = firsts.associate { it.archiveId to it.thumbPath }
        posts.map { p -> ArchiveRow(p, thumbs[p.id], needsReauth(p, accs)) }
    }

    /** 필터 고를 때 보여줄 채널/계정 목록 */
    val channels: StateFlow<List<String>> = dao.observeDone().map { list -> list.mapNotNull { it.channel }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val emails: StateFlow<List<String>> = dao.observeDone().map { list -> list.mapNotNull { it.accountEmail }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val rows: StateFlow<List<ArchiveRow>> = combine(all, filter) { list, f ->
        list.filter { r ->
            val p = r.post
            (f.query.isBlank() || p.title.contains(f.query.trim(), ignoreCase = true)) &&
                (f.kind == null || (f.kind == KIND_DRIVE) == ArchiveStorage.isDrive(p.storage)) &&
                (f.channel == null || p.channel == f.channel) &&
                (f.accountEmail == null || p.accountEmail == f.accountEmail)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun observe(id: Long) = dao.observe(id)
    fun observeImages(id: Long) = dao.observeImages(id)

    fun needsReauth(p: ArchivePost, accs: List<DriveAccount>): Boolean {
        if (!ArchiveStorage.isDrive(p.storage)) return false
        val acc = accs.firstOrNull { it.id == p.accountId } ?: accs.firstOrNull { it.email == p.accountEmail }
        return acc == null || acc.needsReauth
    }

    fun touch(id: Long) = viewModelScope.launch { dao.touch(id) }

    /** 보관함 기록 삭제 (옵션: 드라이브 파일도 같이) */
    fun delete(post: ArchivePost, alsoDrive: Boolean) = viewModelScope.launch {
        if (alsoDrive && ArchiveStorage.isDrive(post.storage) && post.driveFolderId != null && post.accountEmail != null) {
            try {
                DriveApi(app, app.http, post.accountEmail).delete(post.driveFolderId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: DriveAuthException) {
                markReauth(post)
                message.value = "드라이브 파일을 지우려면 다시 로그인이 필요해요 (${post.accountEmail}). 기록은 남겨 둘게요."
                return@launch
            } catch (e: Exception) {
                message.value = "드라이브 파일 삭제 실패: ${e.message}. 기록은 남겨 둘게요."
                return@launch
            }
        }
        val images = dao.images(post.id)
        dao.deleteImages(post.id)
        dao.deletePost(post.id)
        withContext(Dispatchers.IO) {
            images.mapNotNull { it.thumbPath }.forEach { File(it).delete() }
            post.sourcePostId?.let { Thumbnails.dir(app, it).takeIf { d -> d.list()?.isEmpty() == true }?.delete() }
            ViewCache.delete(app, post.id)
        }
        message.value = if (alsoDrive) "기록과 드라이브 파일을 삭제했어요" else "보관함 기록을 삭제했어요"
    }

    /** 새로고침: 드라이브에서 지워진 파일은 "드라이브에 없음" 으로 표시 */
    fun refresh(post: ArchivePost) = viewModelScope.launch {
        val email = post.accountEmail ?: return@launch
        if (!ArchiveStorage.isDrive(post.storage)) return@launch
        refreshing.value = true
        try {
            val api = DriveApi(app, app.http, email)
            var missing = 0
            if (post.storage == ArchiveStorage.DRIVE_ZIP) {
                val ok = post.driveZipFileId?.let { api.exists(it) } ?: false
                for (img in dao.images(post.id)) dao.setMissing(img.id, !ok)
                if (!ok) missing = post.imageCount
            } else {
                for (img in dao.images(post.id)) {
                    val ok = img.driveFileId?.let { api.exists(it) } ?: false
                    if (img.missing == ok) dao.setMissing(img.id, !ok)
                    if (!ok) missing++
                }
            }
            accountFor(post)?.let { if (it.needsReauth) accountDao.setNeedsReauth(it.id, false) }
            message.value = if (missing == 0) "모든 파일이 드라이브에 있어요" else "${missing}장이 드라이브에 없어요"
        } catch (e: CancellationException) {
            throw e
        } catch (e: DriveAuthException) {
            markReauth(post)
            message.value = "다시 로그인 필요 ($email)"
        } catch (e: Exception) {
            message.value = "새로고침 실패: ${e.message}"
        } finally {
            refreshing.value = false
        }
    }

    private suspend fun accountFor(post: ArchivePost): DriveAccount? =
        post.accountId?.let { accountDao.get(it) } ?: post.accountEmail?.let { accountDao.byEmail(it) }

    private suspend fun markReauth(post: ArchivePost) {
        accountFor(post)?.let { accountDao.setNeedsReauth(it.id, true) }
    }

    companion object {
        const val KIND_DRIVE = "DRIVE"
        const val KIND_DEVICE = "DEVICE"
    }
}

/** 이미지 목록에서 화면에 쓸 정보 */
fun ArchiveImage.thumbFile(): File? = thumbPath?.let(::File)?.takeIf { it.isFile }
