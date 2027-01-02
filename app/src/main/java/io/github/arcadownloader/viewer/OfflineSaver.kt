package io.github.arcadownloader.viewer

import android.util.Log
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.data.ArchiveStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 앱에 받아 두기 (추가 요청: 인터넷이 안 되면 고화질을 못 봄). 갤러리로 보내는 것은 save/GalleryExport.
 * 고른 책(드라이브·텔레그램/메가)의 원본을 모두 filesDir/offline/<ID> 에 받아 둠 → 뷰어가 그걸 먼저 씀.
 * 받다 끊기면 다음에 앱을 열 때 남은 쪽만 이어 받음.
 */
object OfflineSaver {
    private const val TAG = "OfflineSaver"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** 진행·결과 문구 */
    val status = MutableStateFlow<String?>(null)
    /** 받아 두기 목록이 바뀔 때마다 +1 (화면 새로 그리기) */
    val version = MutableStateFlow(0)

    fun canSave(storage: String) = ArchiveStorage.isDrive(storage) || storage == ArchiveStorage.CLOUD

    fun pin(app: ArcaApp, ids: Collection<Long>) {
        ViewCache.setOffline(app, ids, true)
        version.value++
        start(app)
    }

    fun unpin(app: ArcaApp, ids: Collection<Long>) {
        scope.launch {
            job?.cancel(); job?.join()
            ViewCache.setOffline(app, ids, false)
            runCatching { ViewCache.trim(app, app.settings.current().viewCacheMb) }
            version.value++
            status.value = "앱에 받아 둔 것을 지웠어요 (${ids.size}권)"
            start(app)
        }
    }

    /** 받아 둔 책 중 아직 안 받은 쪽을 받음 (이미 돌고 있으면 그대로) */
    fun start(app: ArcaApp) {
        if (job?.isActive == true) return
        job = scope.launch { run(app) }
    }

    /** 이 책에서 아직 폰에 없는 쪽 수 */
    suspend fun missing(app: ArcaApp, archiveId: Long): Int {
        val dao = app.database.archiveDao()
        val post = dao.get(archiveId) ?: return 0
        if (post.storage == ArchiveStorage.DRIVE_ZIP) {
            val dir = ViewCache.dir(app, archiveId)
            return dao.images(archiveId).count { !File(dir, it.fileName).isFile }
        }
        val dir = ViewCache.dir(app, archiveId)
        return dao.images(archiveId).count { it.driveFileId != null && !File(dir, it.fileName).isFile }
    }

    private suspend fun run(app: ArcaApp) {
        val dao = app.database.archiveDao()
        var books = 0
        var failed = 0
        var lastError: String? = null
        for (id in ViewCache.offlineIds(app).sorted()) {
            val post = dao.get(id)
            if (post == null) { ViewCache.setOffline(app, listOf(id), false, move = false); continue }
            if (!canSave(post.storage)) continue
            val dir = ViewCache.dir(app, id).apply { mkdirs() }
            val todo = dao.images(id).filter { (it.driveFileId != null || post.storage == ArchiveStorage.DRIVE_ZIP) && !File(dir, it.fileName).isFile }
            if (todo.isEmpty()) { books++; continue }
            val fetch = PageFetch(app, post)
            var miss = 0
            for ((k, img) in todo.withIndex()) {
                if (File(dir, img.fileName).isFile) continue // ZIP 은 한 번에 풀림
                status.value = "앱에 받는 중… 「${post.title.take(20)}」 ${k + 1}/${todo.size}"
                try {
                    fetch.get(img, dir)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "받기 실패: ${e.javaClass.simpleName}")
                    miss++
                    lastError = e.message ?: e.javaClass.simpleName
                    // 인터넷이 끊긴 것 같으면 멈추고 다음에 이어 받음
                    if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException) {
                        status.value = "인터넷이 안 돼서 멈췄어요. 다음에 앱을 열면 이어서 받아요"
                        version.value++
                        return
                    }
                }
            }
            if (miss == 0) books++ else failed++
            version.value++
        }
        status.value = when {
            failed > 0 -> "앱에 받아 두기: ${failed}권에서 못 받은 쪽이 있어요 ($lastError). 다시 누르면 남은 쪽만 받아요"
            books > 0 -> "앱에 받아 둔 책 ${books}권 — 인터넷 없이 고화질로 볼 수 있어요"
            else -> null
        }
    }
}
