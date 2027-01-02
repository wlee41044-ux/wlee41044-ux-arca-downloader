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
    /** 번역 경로: null=전체, [ArchiveViewModel.TR_AUTO] 등 */
    val translation: String? = null,
)

data class ArchiveRow(
    val post: ArchivePost,
    val thumb: String?,
    /** 이 글이 저장된 계정이 연결이 끊겼거나 로그인이 만료됨 */
    val needsReauth: Boolean,
    /** 첫 파일이 영상인 글 (서재 모드에서 책 대신 디스크 케이스) */
    val video: Boolean = false,
)

class ArchiveViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ArcaApp
    private val dao = app.database.archiveDao()
    private val accountDao = app.database.accountDao()
    private val categoryDao = app.database.categoryDao()
    private val bookmarkDao = app.database.bookmarkDao()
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

    private val all: Flow<List<ArchiveRow>> = combine(
        dao.observeDone(), dao.observeFirstImages(), accountDao.observeAll(), io.github.arcadownloader.viewer.Translations.version,
    ) { posts, firsts, accs, _ ->
        val byPost = firsts.associateBy { it.archiveId }
        posts.map { p ->
            val first = byPost[p.id]
            // 표지 = 첫 쪽 썸네일 (번역본이 있으면 번역본)
            ArchiveRow(p, first?.thumbFile()?.path ?: first?.thumbPath, needsReauth(p, accs), video = first != null && io.github.arcadownloader.core.FileNames.isVideo(first.fileName))
        }
    }

    /** 책장 모양으로 보기 */
    val shelf: StateFlow<Boolean> = app.settings.settings.map { it.archiveShelf }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** 디지털 모드를 끄고 서재로 돌아옴 (컴퓨터 화면에서 물러나는 모션) */
    val fromComputer = MutableStateFlow(false)

    fun setShelf(value: Boolean) = viewModelScope.launch { app.settings.setArchiveShelf(value) }

    /** 책 읽기 돋보기 지름(dp) */
    val loupeDp: StateFlow<Int> = app.settings.settings.map { it.loupeDp }
        .stateIn(viewModelScope, SharingStarted.Eagerly, io.github.arcadownloader.data.Settings.DEFAULT_LOUPE_DP)

    fun setLoupeDp(dp: Int) = viewModelScope.launch { app.settings.setLoupeDp(dp) }

    /**
     * 책 안의 쪽 빼기 (광고·엉뚱한 사진 같은 불순물): 보관함 기록에서만 빼고 썸네일·임시 파일을 지움.
     * 드라이브/텔레그램/메가에 올라간 파일은 그대로. 다 빼면 안 되니 한 장은 남김.
     */
    fun removePages(archiveId: Long, pages: List<io.github.arcadownloader.data.ArchiveImage>) = viewModelScope.launch {
        val all = dao.images(archiveId)
        val gone = pages.map { it.id }.toSet()
        val rest = all.filter { it.id !in gone }
        if (rest.isEmpty()) { message.value = "모든 쪽을 뺄 수는 없어요. 글 전체를 지우려면 보관함에서 삭제해 주세요"; return@launch }
        val removed = all.filter { it.id in gone }
        dao.deleteImageRows(removed.map { it.id })
        bookmarkDao.deleteAt(archiveId, removed.map { it.idx })
        dao.setCounts(archiveId, rest.size, rest.sumOf { it.size })
        withContext(Dispatchers.IO) {
            for (img in removed) {
                img.thumbPath?.let { File(it).delete() }
                File(io.github.arcadownloader.viewer.ViewCache.dir(app, archiveId), img.fileName).delete()
            }
        }
        message.value = "${removed.size}쪽을 뺐어요"
    }

    /** 책 나누기가 되는 저장 방식인지 (ZIP 하나로 저장한 글은 파일을 나눌 수 없음) */
    fun canSplit(post: ArchivePost?): Boolean =
        post != null && post.state == io.github.arcadownloader.data.ArchiveState.DONE &&
            post.storage != ArchiveStorage.ZIP && post.storage != ArchiveStorage.DRIVE_ZIP

    /**
     * 책 나누기: [starts] = 새 권이 시작하는 쪽(1부터, 보이는 순서). 첫 권은 원래 책(제목 뒤에 " (1)"),
     * 나머지는 새 책 " (2)" " (3)" … 으로 같은 분류에. 쪽 기록·책갈피·번역본·받아 둔 원본을 옮김.
     * 드라이브(사진 따로)는 원래 폴더 옆에 새 제목 폴더를 만들어 그 쪽 파일을 옮김(지우기·이름 바꾸기가 책마다 따로 되게).
     * 텔레그램·메가·갤러리 저장은 기록만 나눔(올린 파일은 그대로).
     */
    fun splitBook(archiveId: Long, starts: List<Int>) = viewModelScope.launch {
        val post = dao.get(archiveId) ?: return@launch
        if (!canSplit(post)) { message.value = "ZIP 하나로 저장한 글은 나눌 수 없어요"; return@launch }
        val all = dao.images(archiveId)
        val ranges = io.github.arcadownloader.core.BookSplit.ranges(all.size, starts)
        if (ranges.size < 2) { message.value = "나눌 쪽을 골라 주세요"; return@launch }
        val drive = post.storage == ArchiveStorage.DRIVE_FILES
        if (drive && all.any { it.driveFileId == null }) { message.value = "드라이브에 다 올라가지 않은 쪽이 있어서 나눌 수 없어요"; return@launch }
        working.value = true
        var made = 0
        try {
            for ((k, r) in ranges.withIndex().drop(1)) {
                val part = all.subList(r.first - 1, r.last)
                val title = io.github.arcadownloader.core.BookSplit.title(post.title, k + 1)
                val folder = if (drive) driveOps.splitFolder(post, title, part.mapNotNull { it.driveFileId }) else post.driveFolderId
                // 원래 책 바로 뒤에 보이게 (보관함은 최근 것부터)
                val newId = dao.insert(post.copy(
                    id = 0, title = title, driveFolderId = folder, imageCount = part.size, totalBytes = part.sumOf { it.size },
                    createdAt = post.createdAt - k, lastViewedAt = null,
                ))
                dao.moveImages(part.map { it.id }, newId)
                bookmarkDao.moveTo(archiveId, newId, part.map { it.idx })
                withContext(Dispatchers.IO) {
                    if (ViewCache.isOffline(app, archiveId)) ViewCache.setOffline(app, listOf(newId), true, move = false)
                    val from = ViewCache.dir(app, archiveId)
                    val to = ViewCache.dir(app, newId)
                    for (img in part) {
                        val f = File(from, img.fileName)
                        if (f.isFile) { to.mkdirs(); if (!f.renameTo(File(to, img.fileName))) { f.copyTo(File(to, img.fileName), true); f.delete() } }
                    }
                    io.github.arcadownloader.viewer.Translations.moveImages(app, archiveId, newId, part.map { it.id })
                }
                made++
            }
            val first = all.subList(0, ranges[0].last)
            dao.setCounts(archiveId, first.size, first.sumOf { it.size })
            val firstTitle = io.github.arcadownloader.core.BookSplit.title(post.title, 1)
            runCatching { driveOps.rename(post, firstTitle) }
            dao.setTitle(archiveId, firstTitle)
            message.value = "${ranges.size}권으로 나눴어요 (" + ranges.joinToString(" / ") { "${it.first}~${it.last}쪽" } + ")"
        } catch (e: CancellationException) {
            throw e
        } catch (e: DriveAuthException) {
            markReauth(post)
            message.value = "드라이브 폴더를 나누려면 다시 로그인이 필요해요 (${post.accountEmail})" + if (made > 0) " — ${made}권까지는 나눴어요" else ""
            fixFirstCounts(archiveId)
        } catch (e: Exception) {
            message.value = "책 나누기 실패: ${e.message}" + if (made > 0) " — ${made}권까지는 나눴어요" else ""
            fixFirstCounts(archiveId)
        } finally {
            working.value = false
        }
    }

    /** 나누다 멈췄을 때 원래 책의 쪽수·용량을 남은 쪽으로 맞춤 */
    private suspend fun fixFirstCounts(archiveId: Long) {
        val rest = dao.images(archiveId)
        dao.setCounts(archiveId, rest.size, rest.sumOf { it.size })
    }

    /** 책갈피 (쪽 순서) */
    fun bookmarks(archiveId: Long) = bookmarkDao.observe(archiveId)

    fun addBookmark(archiveId: Long, page: Int, name: String) = viewModelScope.launch {
        bookmarkDao.insert(io.github.arcadownloader.data.Bookmark(archiveId = archiveId, page = page, name = name.trim().ifEmpty { "책갈피" }))
    }

    fun renameBookmark(id: Long, name: String) = viewModelScope.launch { bookmarkDao.rename(id, name.trim().ifEmpty { "책갈피" }) }

    fun deleteBookmark(id: Long) = viewModelScope.launch { bookmarkDao.delete(id) }

    /** 보관함 전체 (글 수, 총 저장 용량) — 필터와 상관없이 */
    val totals: StateFlow<Pair<Int, Long>> = dao.observeDone().map { list -> list.size to list.sumOf { it.totalBytes } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0 to 0L)

    /** 텔레그램 + 메가로 옮길 수 있는 드라이브 글 */
    val drivePosts: StateFlow<List<ArchivePost>> = dao.observeDone().map { list -> list.filter { ArchiveStorage.isDrive(it.storage) && !io.github.arcadownloader.core.UrlExtractor.isUpload(it.postUrl) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 드라이브 글을 텔레그램(사진) + 메가(영상)로 옮기기 예약 (하나씩 차례로) */
    fun migrate(posts: List<ArchivePost>) = viewModelScope.launch {
        val ids = posts.filter { ArchiveStorage.isDrive(it.storage) }.map { it.id }
        if (ids.isEmpty()) { message.value = "옮길 드라이브 글이 없어요"; return@launch }
        if (!app.settings.cloudConfig().telegramReady) {
            message.value = "먼저 설정 > 텔레그램 에서 연결해 주세요"
            return@launch
        }
        // 드라이브는 로그인이 막혀 있을 수 있어서 원본 글에서 다시 받아 텔레그램 + 메가로 저장
        val urls = posts.filter { ArchiveStorage.isDrive(it.storage) }.map { it.postUrl }.distinct()
        app.settings.addMigrateUrls(urls)
        var added = 0
        for (u in urls) if (app.enqueue(u)) added++
        message.value = "${urls.size}개를 원본 글에서 다시 받아 텔레그램 + 메가로 저장해요. 작업실의 [링크 받기]에서 진행 상황을 볼 수 있어요" +
            if (added < urls.size) " (${urls.size - added}개는 이미 받는 중)" else ""
    }

    /** 필터 고를 때 보여줄 채널/계정 목록 */
    val channels: StateFlow<List<String>> = dao.observeDone().map { list -> list.mapNotNull { it.channel }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val emails: StateFlow<List<String>> = dao.observeDone().map { list -> list.mapNotNull { it.accountEmail }.distinct().sorted() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 책마다 번역 경로: 자동 역식(폰에서 읽고 번역해 그려 넣음) / AI 번역본(AI 앱에서 번역해 가져옴). 번역본이 없는 책은 빠짐 */
    val translationOf: StateFlow<Map<Long, String>> = io.github.arcadownloader.viewer.Translations.version.map {
        withContext(Dispatchers.IO) {
            java.io.File(app.filesDir, "translations").listFiles()?.mapNotNull { d ->
                val id = d.name.removePrefix("a").toLongOrNull() ?: return@mapNotNull null
                when {
                    io.github.arcadownloader.viewer.AutoTranslate.pagesWithLines(app, id).isNotEmpty() -> id to TR_AUTO
                    (io.github.arcadownloader.viewer.Translations.localIds(app, id) + io.github.arcadownloader.viewer.Translations.originals(app, id).keys).isNotEmpty() -> id to TR_AI
                    else -> null
                }
            }?.toMap().orEmpty()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val rows: StateFlow<List<ArchiveRow>> = combine(all, filter, translationOf, io.github.arcadownloader.viewer.NoTranslate.ids) { list, f, tr, korean ->
        list.filter { r ->
            val p = r.post
            val route = tr[p.id] ?: if (p.id in korean) TR_KOREAN else TR_NONE
            (f.translation == null || f.translation == route) &&
            (f.query.isBlank() || p.title.contains(f.query.trim(), ignoreCase = true)) &&
                (f.kind == null || f.kind == kindOf(p.storage)) &&
                (f.channel == null || p.channel == f.channel) &&
                (f.accountEmail == null || p.accountEmail == f.accountEmail) &&
                (f.categoryId == null || (if (f.categoryId == UNCATEGORIZED) p.categoryId == null else p.categoryId == f.categoryId))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 작업실에 보일 최근 책 (받았거나 읽은 차례) */
    val recent: StateFlow<List<ArchivePost>?> = dao.observeDone().map { list -> list.sortedByDescending { maxOf(it.createdAt, it.lastViewedAt ?: 0) }.take(12) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 번역 맡길 수 있는 책 (드라이브·텔레그램/메가에 올린 것) */
    val translatable: StateFlow<List<ArchivePost>> = dao.observeDone().map { list ->
        list.filter { ArchiveStorage.isDrive(it.storage) || it.storage == ArchiveStorage.CLOUD }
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
        // 맡긴 번역도 멈추고 결과 지움
        withContext(Dispatchers.IO) { io.github.arcadownloader.viewer.Translations.clear(app, post.id) }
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
        bookmarkDao.deleteFor(post.id)
        dao.deletePost(post.id)
        withContext(Dispatchers.IO) {
            images.mapNotNull { it.thumbPath }.forEach { File(it).delete() }
            post.sourcePostId?.let { Thumbnails.dir(app, it).takeIf { d -> d.list()?.isEmpty() == true }?.delete() }
            ViewCache.delete(app, post.id)
            io.github.arcadownloader.viewer.Cleaned.dir(app, post.id).deleteRecursively()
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
        /** 글 정보 화면에서 [번역하기] 한 책 (홈 화면이 받아 작업실로) */
        val translateRequest = kotlinx.coroutines.flow.MutableStateFlow<List<Long>?>(null)

        /** 번역(ZIP·시트 만들기)을 할 수 있는 책: 드라이브·텔레그램/메가에 올린 책 (폰 저장 책은 원본을 못 꺼냄), 영상 글 제외 */
        fun canTranslate(p: io.github.arcadownloader.data.ArchivePost, video: Boolean = false) =
            !video && (io.github.arcadownloader.data.ArchiveStorage.isDrive(p.storage) || p.storage == io.github.arcadownloader.data.ArchiveStorage.CLOUD)

        const val UNCATEGORIZED = 0L
        /** 번역 경로 필터 */
        const val TR_AUTO = "AUTO"
        const val TR_AI = "AI"
        const val TR_NONE = "NONE"
        const val TR_KOREAN = "KOREAN"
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
/** 썸네일 (번역본을 적용한 쪽이면 번역본 썸네일) */
fun ArchiveImage.thumbFile(): File? =
    io.github.arcadownloader.viewer.Translations.thumb(archiveId, id) ?: thumbPath?.let(::File)?.takeIf { it.isFile }

