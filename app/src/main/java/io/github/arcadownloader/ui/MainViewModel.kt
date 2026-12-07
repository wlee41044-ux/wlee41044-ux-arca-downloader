package io.github.arcadownloader.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.data.PostStatus
import io.github.arcadownloader.data.SaveMode
import io.github.arcadownloader.data.Settings
import io.github.arcadownloader.download.PendingFiles
import io.github.arcadownloader.save.SaveWorker
import io.github.arcadownloader.download.DownloadService
import io.github.arcadownloader.download.DownloadState
import io.github.arcadownloader.download.ProgressTracker
import io.github.arcadownloader.update.UpdateManager
import io.github.arcadownloader.update.UpdateStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ArcaApp
    private val dao = app.database.postDao()

    val active: StateFlow<List<PostEntity>> =
        dao.observeActive().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val review: StateFlow<List<PostEntity>> =
        dao.observeReview().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history: StateFlow<List<PostEntity>> =
        dao.observeHistory().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val settings: StateFlow<Settings> =
        app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())
    val progress: StateFlow<DownloadState> = ProgressTracker.state

    val updateStatus: StateFlow<UpdateStatus> = UpdateManager.status
    val showUpdateDialog = MutableStateFlow(false)
    /** 알림 등에서 열어야 할 화면 */
    val pendingRoute = MutableStateFlow<String?>(null)
    val currentVersion: String get() = UpdateManager.currentVersion

    /** 앱을 열었을 때: 남은 대기열 이어서 받기 + 하루 한 번 업데이트 확인 */
    fun onAppStart() {
        viewModelScope.launch { if (dao.countActive() > 0) DownloadService.start(app) }
        viewModelScope.launch { UpdateManager.checkIfDue(app) }
        // 뷰어 임시 저장소: 용량을 넘은 만큼 오래 안 본 글부터 정리
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            io.github.arcadownloader.viewer.ViewCache.trim(app, app.settings.current().viewCacheMb)
        }
    }

    fun setViewCacheMb(mb: Int) = viewModelScope.launch {
        app.settings.setViewCacheMb(mb)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.arcadownloader.viewer.ViewCache.trim(app, mb) }
    }

    fun checkUpdate() = viewModelScope.launch { UpdateManager.check(app, manual = true) }

    fun downloadUpdate(release: io.github.arcadownloader.core.ReleaseInfo) =
        viewModelScope.launch { UpdateManager.download(app, release) }

    fun installUpdate(file: java.io.File) = UpdateManager.install(app, file)

    /** 직접 올리기: 파일 가져오는 중 (가져온 수, 전체) */
    val importing = MutableStateFlow<Pair<Int, Int>?>(null)

    /**
     * 직접 올리기: 폰에서 고른 파일을 확인 대기 글로 만든다 (원본 글 없음, 주소 "upload:<시각>").
     * 임시 폴더에 다 복사한 뒤에 글을 만들어서, 확인 화면에 반쯤 복사된 글이 보이지 않게.
     * 다 되면 onDone(글 ID) — 확인 화면에서 평소처럼 저장 방식을 고른다.
     */
    fun importFiles(uris: List<android.net.Uri>, title: String, onDone: (Long) -> Unit, onError: (String) -> Unit) {
        if (uris.isEmpty() || importing.value != null) return
        viewModelScope.launch {
            importing.value = 0 to uris.size
            val now = System.currentTimeMillis()
            val tmp = java.io.File(app.cacheDir, "import/$now")
            try {
                // 1) 고른 파일을 앱 임시 폴더로 복사. ZIP 은 풀어서 안의 사진·영상을 순서대로 꺼냄
                val items = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val raw = java.io.File(tmp, "raw").apply { mkdirs() }
                    val cr = app.contentResolver
                    /** (보여 줄 이름, 파일, 확장자 힌트) — 올릴 순서대로 */
                    val items = mutableListOf<Triple<String?, java.io.File, String?>>()
                    uris.forEachIndexed { i, uri ->
                        var name: String? = null
                        cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) name = c.getString(0)
                        }
                        val mime = cr.getType(uri)
                        val ext = mime?.let { android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                        val copy = java.io.File(raw, "f$i")
                        val input = cr.openInputStream(uri) ?: throw java.io.IOException("파일을 열 수 없어요 (${name ?: (i + 1)})")
                        input.use { src -> copy.outputStream().use { src.copyTo(it, 256 * 1024) } }
                        if (io.github.arcadownloader.core.ZipImport.isZip(name, mime)) {
                            items += io.github.arcadownloader.download.ZipUnpack.media(copy, java.io.File(raw, "z$i"), name ?: "ZIP").map { Triple(it.first, it.second, null) }
                            copy.delete()
                        } else {
                            items += Triple(name, copy, ext)
                        }
                        importing.value = (i + 1) to uris.size
                    }
                    items
                }
                onDone(finishImport(now, tmp, title, items))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) { tmp.deleteRecursively() }
                onError("가져오지 못했어요: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                importing.value = null
            }
        }
    }

    /**
     * 가져온 파일들(올릴 순서대로)을 "001_원래이름"으로 옮기고 확인 대기 글을 만듦. 글 ID 를 돌려줌.
     * [tmp] 는 cacheDir/import/<now> (그 안의 raw/ 는 지움).
     */
    private suspend fun finishImport(now: Long, tmp: java.io.File, title: String, items: List<Triple<String?, java.io.File, String?>>): Long {
        val total = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (items.isEmpty()) throw java.io.IOException("올릴 사진·영상이 없어요")
            items.forEachIndexed { k, (name, file, ext) ->
                val out = java.io.File(tmp, io.github.arcadownloader.core.FileNames.uploadName(k + 1, items.size, name, ext))
                if (!file.renameTo(out)) { file.copyTo(out, overwrite = true); file.delete() }
            }
            java.io.File(tmp, "raw").deleteRecursively()
            items.size
        }
        val id = dao.insert(
            PostEntity(
                url = io.github.arcadownloader.core.UrlExtractor.UPLOAD_PREFIX + now,
                title = title.trim().ifBlank { io.github.arcadownloader.core.FileNames.timestampName() },
                status = io.github.arcadownloader.data.PostStatus.REVIEW,
                total = total,
                downloaded = total,
            ),
        )
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dest = io.github.arcadownloader.download.PendingFiles.dir(app, id)
            dest.parentFile?.mkdirs()
            if (!tmp.renameTo(dest)) {
                tmp.copyRecursively(dest, overwrite = true)
                tmp.deleteRecursively()
            }
        }
        return id
    }

    /** 붙여넣은 텍스트 추가. 결과 메시지를 돌려준다. */
    fun addFromText(text: String, onResult: (String) -> Unit, onSite: (String) -> Unit = {}) = viewModelScope.launch {
        val urls = io.github.arcadownloader.source.Sources.extract(text)
        // 지원하지 않는 사이트 주소면: 그 페이지를 열어 [다운로드]/[Download] 를 눌러 받기
        // 주소가 여러 개면 탭 여러 개로 한꺼번에
        val sites = if (urls.isEmpty() && !io.github.arcadownloader.source.Sources.onlyDisabled(text)) io.github.arcadownloader.core.SiteLinks.all(text) else emptyList()
        if (sites.size > 1) {
            sites.take(SiteTabs.MAX).forEach { SiteTabs.add(app, it) }
            SiteTabs.tabs.value.firstOrNull { it.startUrl == sites.first() }?.let { SiteTabs.select(it) }
            onSite("")
            return@launch
        }
        if (sites.size == 1) { onSite(sites.first()); return@launch }
        if (urls.isEmpty()) {
            onResult(
                if (io.github.arcadownloader.source.Sources.onlyDisabled(text)) "테라박스는 꺼 두었어요"
                else "받을 수 있는 링크(${io.github.arcadownloader.source.Sources.label})를 찾지 못했어요"
            )
            return@launch
        }
        var added = 0
        for (u in urls) if (app.enqueue(u)) added++
        val waiting = dao.countActive()
        onResult(if (added > 0) "대기열에 추가됨, ${waiting}개 대기" else "이미 대기열에 있어요")
    }

    fun redownload(post: PostEntity, onResult: (String) -> Unit) = viewModelScope.launch {
        val ok = app.enqueue(post.url)
        onResult(if (ok) "다시 받기: 빠진 것만 채워요" else "이미 대기열에 있어요")
    }

    fun observePost(id: Long) = dao.observeById(id)

    /** 삭제. 확인 대기 중이던 글이면 임시 파일도 지운다 */
    fun remove(post: PostEntity) = viewModelScope.launch {
        if (post.status == PostStatus.SAVING) {
            androidx.work.WorkManager.getInstance(app).cancelUniqueWork("save-${post.id}")
        }
        dao.delete(post.id)
        if (post.status != PostStatus.RUNNING) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PendingFiles.delete(app, post.id) }
        }
    }

    /** 확인 화면에서 고른 사진 지우기 */
    fun deletePendingFiles(postId: Long, names: Set<String>, onDone: () -> Unit) = viewModelScope.launch {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dir = PendingFiles.dir(app, postId)
            for (n in names) java.io.File(dir, n).takeIf { it.parentFile == dir }?.delete()
        }
        onDone()
    }

    /** 저장 시작 (WorkManager) */
    fun save(postId: Long, mode: SaveMode, form: io.github.arcadownloader.data.DriveForm? = null) = viewModelScope.launch {
        dao.setStatus(postId, PostStatus.SAVING)
        SaveWorker.enqueue(app, postId, mode, form)
    }

    fun setWifiOnly(value: Boolean) = viewModelScope.launch { app.settings.setWifiOnly(value) }

    fun setDriveForm(form: io.github.arcadownloader.data.DriveForm) = viewModelScope.launch { app.settings.setDriveForm(form) }

    fun setDriveMargin(mb: Int) = viewModelScope.launch { app.settings.setDriveMarginMb(mb) }

    fun setAutoSave(value: Boolean) = viewModelScope.launch { app.settings.setAutoSave(value) }

    fun setDefaultSaveMode(mode: SaveMode) = viewModelScope.launch { app.settings.setDefaultSaveMode(mode) }

    fun clearHistory() = viewModelScope.launch { dao.clearHistory() }

    fun setConcurrency(n: Int) = viewModelScope.launch { app.settings.setConcurrency(n) }

    fun setRootFolder(name: String) = viewModelScope.launch { app.settings.setRootFolder(name) }
}
