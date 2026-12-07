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
    /** null=전체, [ArchiveViewModel.UNCATEGORIZED]=미분류, 그 외 분류 ID */
    val categoryId: Long? = null,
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
    private val categoryDao = app.database.categoryDao()
    private val driveOps = io.github.arcadownloader.drive.ArchiveDriveOps(app)

    /** 분류 목록 */
    val categories: StateFlow<List<io.github.arcadownloader.data.Category>> =
        categoryDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 이름 바꾸기 / 분류 이동처럼 드라이브까지 바꾸는 작업 중 */
    val working = MutableStateFlow(false)

    val filter = MutableStateFlow(ArchiveFilter())
    val message = MutableStateFlow<String?>(null)
    val refreshing = MutableStateFlow(false)

    val accounts: StateFlow<List<DriveAccount>> =
        accountDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val all: Flow<List<ArchiveRow>> = combine(dao.observeDone(), dao.observeFirstImages(), accountDao.observeAll()) { posts, firsts, accs ->
        val thumbs = firsts.associate { it.archiveId to it.thumbPath }
        posts.map { p -> ArchiveRow(p, thumbs[p.id], needsReauth(p, accs)) }
    }

    /** 텔레그램 + 메가로 옮길 수 있는 드라이브 글 */
    val drivePosts: StateFlow<List<ArchivePost>> = dao.observeDone().map { list -> list.filter { ArchiveStorage.isDrive(it.storage) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 옮기기 진행 상황 (WorkManager 기록) */
    val migrateStatus: StateFlow<MigrateStatus?> =
        androidx.work.WorkManager.getInstance(app).getWorkInfosByTagFlow(io.github.arcadownloader.save.MigrateWorker.TAG_MIGRATE)
            .map { infos -> MigrateStatus.from(infos) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 끝난 옮기기 기록 지우기 */
    fun clearMigrateHistory() {
        androidx.work.WorkManager.getInstance(app).pruneWork()
    }

    /** 드라이브 글을 텔레그램(사진) + 메가(영상)로 옮기기 예약 (하나씩 차례로) */
    fun migrate(posts: List<ArchivePost>) = viewModelScope.launch {
        val ids = posts.filter { ArchiveStorage.isDrive(it.storage) }.map { it.id }
        if (ids.isEmpty()) { message.value = "옮길 드라이브 글이 없어요"; return@launch }
        if (!app.settings.cloudConfig().telegramReady) {
            message.value = "먼저 설정 > 텔레그램 + 메가 에서 텔레그램을 연결해 주세요"
            return@launch
        }
        io.github.arcadownloader.save.MigrateWorker.enqueue(app, ids)
        message.value = "${ids.size}개를 차례로 옮겨요. 알림에서 진행 상황을 볼 수 있어요"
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
                (f.kind == null || f.kind == kindOf(p.storage)) &&
                (f.channel == null || p.channel == f.channel) &&
                (f.accountEmail == null || p.accountEmail == f.accountEmail) &&
                (f.categoryId == null || (if (f.categoryId == UNCATEGORIZED) p.categoryId == null else p.categoryId == f.categoryId))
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

    // ---------------- 이름 바꾸기 ----------------

    /** 보관함 글 제목 바꾸기. 드라이브 글이면 드라이브 폴더 이름도 같이 */
    fun rename(post: ArchivePost, newTitle: String) = viewModelScope.launch {
        val title = newTitle.trim()
        if (title.isEmpty() || title == post.title) return@launch
        working.value = true
        try {
            driveOps.rename(post, title)
            dao.setTitle(post.id, title)
            message.value = if (ArchiveStorage.isDrive(post.storage)) "이름을 바꿨어요 (드라이브 폴더도 같이)" else "이름을 바꿨어요"
        } catch (e: CancellationException) {
            throw e
        } catch (e: DriveAuthException) {
            markReauth(post)
            message.value = "드라이브 이름을 바꾸려면 다시 로그인이 필요해요 (${post.accountEmail})"
        } catch (e: Exception) {
            message.value = "이름 바꾸기 실패: ${e.message}"
        } finally {
            working.value = false
        }
    }

    // ---------------- 분류 ----------------

    /** 글들을 분류로 옮기기 (categoryId = null 이면 미분류). 드라이브 폴더도 분류 폴더로 옮김 */
    fun move(posts: List<ArchivePost>, categoryId: Long?) = viewModelScope.launch {
        working.value = true
        val name = categoryId?.let { categoryDao.get(it)?.name }
        var ok = 0
        val failed = mutableListOf<String>()
        try {
            for (p in posts) {
                if (p.categoryId == categoryId) { ok++; continue }
                try {
                    driveOps.move(p, name)
                    dao.setCategory(p.id, categoryId)
                    ok++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DriveAuthException) {
                    markReauth(p)
                    failed += "${p.title} (다시 로그인 필요)"
                } catch (e: Exception) {
                    failed += "${p.title} (${e.message})"
                }
            }
            val where = name ?: "미분류"
            message.value = if (failed.isEmpty()) "${ok}개를 \"$where\" 로 옮겼어요"
            else "${ok}개 옮김, ${failed.size}개 실패: ${failed.first()}"
        } finally {
            working.value = false
        }
    }

    fun addCategory(name: String, onAdded: (Long) -> Unit = {}) = viewModelScope.launch {
        val n = name.trim()
        if (n.isEmpty()) return@launch
        if (categoryDao.byName(n) != null) { message.value = "\"$n\" 분류가 이미 있어요"; return@launch }
        val id = categoryDao.insert(io.github.arcadownloader.data.Category(name = n, sortOrder = categoryDao.maxSort() + 1))
        onAdded(id)
    }

    /** 분류 이름 바꾸기. 드라이브의 분류 폴더 이름도 같이 */
    fun renameCategory(cat: io.github.arcadownloader.data.Category, newName: String) = viewModelScope.launch {
        val n = newName.trim()
        if (n.isEmpty() || n == cat.name) return@launch
        if (categoryDao.byName(n) != null) { message.value = "\"$n\" 분류가 이미 있어요"; return@launch }
        working.value = true
        try {
            val emails = dao.inCategory(cat.id).filter { ArchiveStorage.isDrive(it.storage) }.mapNotNull { it.accountEmail }.toSet()
            try {
                driveOps.renameCategory(emails, cat.name, n)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "드라이브 분류 폴더 이름 바꾸기 실패: ${e.message}"
                return@launch
            }
            categoryDao.rename(cat.id, n)
            message.value = "분류 이름을 바꿨어요"
        } finally {
            working.value = false
        }
    }

    /** 분류 삭제: 안의 글은 미분류로 (드라이브 폴더는 "아카 다운로더" 바로 아래로 꺼냄). 글은 지우지 않음 */
    fun deleteCategory(cat: io.github.arcadownloader.data.Category) = viewModelScope.launch {
        working.value = true
        try {
            val posts = dao.inCategory(cat.id)
            val failedEmails = mutableSetOf<String>()
            var failed = 0
            for (p in posts) {
                try {
                    driveOps.move(p, null)
                    dao.setCategory(p.id, null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    p.accountEmail?.let { failedEmails += it }
                    if (e is DriveAuthException) markReauth(p)
                }
            }
            if (failed > 0) {
                message.value = "${failed}개 글을 드라이브에서 꺼내지 못해서 분류를 남겨 뒀어요. 다시 로그인한 뒤 다시 지워 주세요"
                return@launch
            }
            for (email in posts.mapNotNull { it.accountEmail }.toSet() - failedEmails) {
                runCatching { driveOps.deleteEmptyCategoryFolder(email, cat.name) }
            }
            categoryDao.delete(cat.id)
            if (filter.value.categoryId == cat.id) filter.value = filter.value.copy(categoryId = null)
            message.value = "\"${cat.name}\" 분류를 지웠어요 (글은 미분류로)"
        } finally {
            working.value = false
        }
    }

    companion object {
        const val UNCATEGORIZED = 0L
        const val KIND_DRIVE = "DRIVE"
        const val KIND_DEVICE = "DEVICE"
        const val KIND_CLOUD = "CLOUD"

        fun kindOf(storage: String) = when {
            ArchiveStorage.isDrive(storage) -> KIND_DRIVE
            storage == ArchiveStorage.CLOUD -> KIND_CLOUD
            else -> KIND_DEVICE
        }
    }
}

/** 이미지 목록에서 화면에 쓸 정보 */
fun ArchiveImage.thumbFile(): File? = thumbPath?.let(::File)?.takeIf { it.isFile }

/** 보관함 화면에 보여 줄 옮기기 상태 */
data class MigrateStatus(
    val running: String?,
    val waiting: Int,
    val done: Int,
    val failures: List<String>,
) {
    val visible get() = running != null || waiting > 0 || failures.isNotEmpty()

    companion object {
        fun from(infos: List<androidx.work.WorkInfo>): MigrateStatus? {
            if (infos.isEmpty()) return null
            val W = io.github.arcadownloader.save.MigrateWorker
            val running = infos.firstOrNull { it.state == androidx.work.WorkInfo.State.RUNNING }?.let { i ->
                val t = i.progress.getString(W.KEY_TITLE)
                val text = i.progress.getString(W.KEY_TEXT) ?: "시작하는 중"
                if (t.isNullOrEmpty()) text else "$t · $text"
            }
            val waiting = infos.count { it.state == androidx.work.WorkInfo.State.ENQUEUED || it.state == androidx.work.WorkInfo.State.BLOCKED }
            val finished = infos.filter { it.state == androidx.work.WorkInfo.State.SUCCEEDED }
            val failures = finished.mapNotNull { i ->
                i.outputData.getString(W.KEY_ERROR)?.let { "${i.outputData.getString(W.KEY_TITLE) ?: "?"}: $it" }
            } + infos.filter { it.state == androidx.work.WorkInfo.State.FAILED }.map { "옮기기 작업 오류" }
            return MigrateStatus(running, waiting, finished.count { it.outputData.getString(W.KEY_ERROR) == null }, failures)
        }
    }
}
