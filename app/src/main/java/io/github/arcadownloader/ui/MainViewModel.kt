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

    /** 붙여넣은 텍스트 추가. 결과 메시지를 돌려준다. */
    fun addFromText(text: String, onResult: (String) -> Unit) = viewModelScope.launch {
        val urls = io.github.arcadownloader.source.Sources.extract(text)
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
