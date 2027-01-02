package io.github.arcadownloader.viewer

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.MegaCrypto
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.core.ViewerLogic
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.drive.DriveApi
import io.github.arcadownloader.drive.DriveAuthException
import io.github.arcadownloader.drive.DriveNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import io.github.arcadownloader.save.Thumbnails
import java.io.File
import java.util.zip.ZipInputStream

/** 사진 한 장의 불러오기 상태 */
data class ImageLoad(
    /** 0~1, 모르면 null */
    val progress: Float? = null,
    val loading: Boolean = false,
    val file: File? = null,
    val error: String? = null,
)

/**
 * 보관함 글을 볼 때만 드라이브에서 원본을 cacheDir/view/<글ID>/ 로 받아 보여준다.
 * 보이는 사진과 앞뒤 사진부터, 동시 4개.
 */
class ViewerViewModel(application: Application, handle: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application as ArcaApp
    private val dao = app.database.archiveDao()
    val archiveId: Long = handle.get<Long>("archiveId") ?: -1

    private val _loads = MutableStateFlow<Map<Int, ImageLoad>>(emptyMap())
    /** 사진 번호(idx) → 상태 */
    val loads: StateFlow<Map<Int, ImageLoad>> = _loads
    val message = MutableStateFlow<String?>(null)
    val needsReauth = MutableStateFlow(false)

    private val lock = Mutex()
    private val pending = mutableSetOf<Int>()
    private var visible: IntRange? = null
    /** true 면 보이는(고른) 것만 받음. 만들자마자(첫 화면 그릴 때) 정해야 함 */
    var onlyVisible = false
    /** onlyVisible 이어도 받을 것 (썸네일 만들기) */
    private val extra = mutableSetOf<Int>()
    private var running = 0
    private var post: ArchivePost? = null
    private var images: Map<Int, ArchiveImage> = emptyMap()
    private var api: DriveApi? = null
    private val dir = ViewCache.dir(app, archiveId)

    init {
        viewModelScope.launch {
            val p = dao.get(archiveId) ?: return@launch
            post = p
            val cloud = p.storage == ArchiveStorage.CLOUD
            if (!ArchiveStorage.isDrive(p.storage) && !cloud) return@launch
            val list = dao.images(archiveId)
            // 번역본으로 바꾼 쪽은 드라이브 책이어도 텔레그램에 있음
            if (cloud || list.any { Telegram.parseRef(it.driveFileId) != null }) cloudConfig = app.settings.cloudConfig()
            images = list.associateBy { it.idx }
            withContext(Dispatchers.IO) {
                ViewCache.touch(app, archiveId)
                if (p.storage == ArchiveStorage.DRIVE_ZIP && Cleaned.has(app, archiveId)) for (img in list) if (!File(dir, img.fileName).isFile) Cleaned.use(app, img, File(dir, img.fileName))
            }
            api = p.accountEmail?.let { DriveApi(app, app.http, it) }
            val initial = mutableMapOf<Int, ImageLoad>()
            lock.withLock {
                for (img in list) {
                    val f = File(dir, img.fileName)
                    when {
                        f.isFile -> { initial[img.idx] = ImageLoad(progress = 1f, file = f); ensureThumb(img, f) }
                        p.storage == ArchiveStorage.DRIVE_FILES && (img.missing || img.driveFileId == null) ->
                            initial[img.idx] = ImageLoad(error = "드라이브에 없음")
                        cloud -> {
                            val problem = cloudProblem(img)
                            if (problem != null) initial[img.idx] = ImageLoad(error = problem)
                            else { initial[img.idx] = ImageLoad(); pending += img.idx }
                        }
                        else -> { initial[img.idx] = ImageLoad(); pending += img.idx }
                    }
                }
            }
            _loads.value = initial
            if (p.storage == ArchiveStorage.DRIVE_ZIP) {
                if (pending.isNotEmpty()) viewModelScope.launch { loadZip(p) }
            } else {
                startWorkers()
            }
        }
    }

    /** 화면에 보이는 사진 번호 범위 (그리드나 전체 화면에서 알려줌) */
    fun setVisible(range: IntRange) {
        visible = range
        if (onlyVisible) startWorkers()
    }

    /** 썸네일이 없는 것들을 받아서 썸네일 만들기 (받으면 ensureThumb 가 만듦) */
    fun fetchForThumbs(idxs: Collection<Int>) = viewModelScope.launch {
        lock.withLock { extra += idxs }
        startWorkers()
    }

    /**
     * 썸네일이 없는 파일(예전에 저장한 영상 글: 원본이 폰에 없어 그때 못 만듦)은 볼 때 받은 파일로 만들어 DB 에 넣음.
     * 보관함·디스크 화면은 DB 를 지켜보니 바로 보임.
     */
    private fun ensureThumb(img: ArchiveImage, file: File) {
        if (img.thumbPath?.let { File(it).isFile } == true) return
        viewModelScope.launch {
            val dest = Thumbnails.fileFor(File(app.filesDir, "thumbs/a$archiveId"), img.fileName)
            val t = Thumbnails.create(app, file, dest) ?: return@launch
            dao.setThumb(img.id, t.path)
            images = images + (img.idx to img.copy(thumbPath = t.path))
        }
    }

    /** 실패한 사진 다시 받기 */
    fun retry(idx: Int) = viewModelScope.launch {
        val p = post ?: return@launch
        val img = images[idx] ?: return@launch
        if (p.storage == ArchiveStorage.DRIVE_FILES && img.driveFileId == null) return@launch
        if (p.storage == ArchiveStorage.CLOUD) {
            cloudConfig = app.settings.cloudConfig()
            cloudProblem(img)?.let { setError(idx, it); return@launch }
        }
        lock.withLock { pending += idx }
        needsReauth.value = false
        _loads.update { it + (idx to ImageLoad()) }
        if (p.storage == ArchiveStorage.DRIVE_ZIP) loadZip(p) else startWorkers()
    }

    /** 보관함 기록에서 파일이 바뀐 쪽(번역본 ↔ 원본)만 다시 받음. 같은 텔레그램 메시지의 파일 번호만 바뀐 것은 그대로 */
    fun sync(now: List<ArchiveImage>) {
        fun key(ref: String?) = Telegram.parseRef(ref)?.first?.toString() ?: ref
        for (n in now) {
            val old = images[n.idx] ?: continue
            if (old.id == n.id && old.driveFileId != null && key(old.driveFileId) != key(n.driveFileId)) reload(n.id)
        }
    }

    /** 쪽의 파일이 바뀜(번역본 → 원본): 보관함 기록을 다시 읽어 새로 받음 */
    fun reload(imageId: Long) = viewModelScope.launch {
        val img = dao.images(archiveId).firstOrNull { it.id == imageId } ?: return@launch
        images = images + (img.idx to img)
        if (cloudConfig == null) cloudConfig = app.settings.cloudConfig()
        lock.withLock { pending += img.idx }
        _loads.update { it + (img.idx to ImageLoad()) }
        startWorkers()
    }

    private fun startWorkers() = viewModelScope.launch {
        lock.withLock {
            val want = minOf(PARALLEL, pending.size) - running
            repeat(want.coerceAtLeast(0)) {
                running++
                viewModelScope.launch { worker() }
            }
        }
    }

    private suspend fun worker() {
        try {
            while (true) {
                val idx = lock.withLock {
                    (ViewerLogic.next(pending, visible, onlyVisible) ?: if (onlyVisible) pending.filter { it in extra }.minOrNull() else null)?.also { pending -= it }
                } ?: break
                val img = images[idx] ?: continue
                loadOne(img)
            }
        } finally {
            withContext(NonCancellable) { lock.withLock { running-- } }
        }
    }

    private var cloudConfig: io.github.arcadownloader.data.CloudConfig? = null

    /** 텔레그램/메가 글에서 앱 안에서 못 여는 이유 (열 수 있으면 null) */
    private fun cloudProblem(img: ArchiveImage): String? {
        val ref = img.driveFileId ?: return "업로드 안 됨"
        val c = cloudConfig ?: return "설정 없음"
        Telegram.parseRef(ref)?.let { (_, fileId) ->
            return when {
                fileId == null -> "텔레그램에서 열어 주세요"
                img.size > Telegram.MAX_DOWNLOAD -> "20MB 넘는 파일은 텔레그램에서 열어 주세요"
                !c.telegramReady -> "텔레그램 연결 필요 (설정)"
                else -> null
            }
        }
        if (ref.startsWith("mega:")) {
            return when {
                ref.split(':').size < 3 -> "메가에서 열어 주세요"
                megaAccountFor(ref, c) == null -> "메가 로그인 필요 (설정)"
                else -> null
            }
        }
        return "열 수 없음"
    }

    /** "mega:<핸들>:<키>:<이메일>" 의 계정 (예전 기록은 이메일이 없어서 글의 계정 → 첫 계정) */
    private fun megaAccountFor(ref: String, c: io.github.arcadownloader.data.CloudConfig): io.github.arcadownloader.data.MegaAccount? {
        val email = ref.split(':', limit = 4).getOrNull(3) ?: post?.accountEmail
        return c.megaAccounts.firstOrNull { it.email == email } ?: if (email == null) c.megaAccounts.firstOrNull() else null
    }

    /** 원본 받기: 드라이브 / 텔레그램 / 메가 */
    private suspend fun fetch(img: ArchiveImage, out: java.io.OutputStream, onProgress: (Long, Long) -> Unit) {
        val ref = img.driveFileId ?: throw java.io.IOException("파일 없음")
        val c = cloudConfig
        val tg = Telegram.parseRef(ref)
        if (tg != null) {
            if (c == null || !c.telegramReady) throw java.io.IOException("텔레그램 연결 필요 (설정)")
            val fresh = io.github.arcadownloader.cloud.TelegramClient(app.http, c.telegramToken!!)
                .downloadMessage(c.telegramChatId!!, tg.first, tg.second, out, onProgress)
            // 앱을 다시 깔고 봇을 새로 만든 경우: 이 봇의 file_id 로 기록을 고쳐 둠
            if (fresh != null) app.database.archiveDao().replaceFile(img.id, "tg:${tg.first}:$fresh", img.size)
            return
        }
        if (ref.startsWith("mega:") && c != null) {
            val parts = ref.split(':', limit = 4)
            val acc = megaAccountFor(ref, c) ?: throw java.io.IOException("메가 로그인 필요 (설정)")
            io.github.arcadownloader.cloud.MegaClient(app.http, acc.sid, MegaCrypto.b64decode(acc.masterKey))
                .download(parts[1], MegaCrypto.b64decode(parts[2]), out, onProgress)
            return
        }
        val api = api ?: throw java.io.IOException("계정 정보 없음")
        api.download(ref, out, onProgress)
    }

    private suspend fun loadOne(img: ArchiveImage) {
        if (cloudConfig == null && api == null) return setError(img.idx, "계정 정보 없음")
        if (img.driveFileId == null) return setError(img.idx, "드라이브에 없음")
        val target = File(dir, img.fileName)
        val part = File(dir, ".dl-" + System.nanoTime().toString(36) + ".part")
        set(img.idx, ImageLoad(progress = 0f, loading = true))
        try {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                // 워터마크를 지운 쪽이면 그 그림
                if (Cleaned.use(app, img, target)) return@withContext
                part.outputStream().use { out ->
                    var last = 0f
                    fetch(img, out) { done, total ->
                        val t = if (total > 0) total else img.size
                        val pr = if (t > 0) (done.toFloat() / t).coerceIn(0f, 1f) else null
                        if (pr == null || pr - last >= 0.02f) {
                            last = pr ?: 0f
                            set(img.idx, ImageLoad(progress = pr, loading = true))
                        }
                    }
                }
                if (!part.renameTo(target)) {
                    if (!(target.isFile && target.length() > 0)) {
                        try { part.copyTo(target, overwrite = true) } catch (e: Exception) {
                            throw java.io.IOException("파일 저장 실패 (${e.javaClass.simpleName})")
                        }
                    }
                    part.delete()
                }
            }
            set(img.idx, ImageLoad(progress = 1f, file = target))
            ensureThumb(img, target)
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: Exception) {
            part.delete()
            failed(img.idx, e)
        }
    }

    /** ZIP 으로 올린 글: ZIP 하나를 받아서 풀어 보여준다 */
    private var zipLoading = false

    private suspend fun loadZip(p: ArchivePost) {
        if (zipLoading) return
        val api = api
        val fileId = p.driveZipFileId
        if (api == null || fileId == null) {
            images.keys.forEach { setError(it, "드라이브에 없음") }
            return
        }
        zipLoading = true
        val waiting = lock.withLock { pending.toSet().also { pending.clear() } }
        val zip = File(dir, "_post.zip.part")
        fun all(load: ImageLoad) = _loads.update { m -> m + waiting.associateWith { load } }
        try {
            all(ImageLoad(progress = 0f, loading = true))
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                zip.outputStream().use { out ->
                    var last = 0f
                    api.download(fileId, out) { done, total ->
                        val t = if (total > 0) total else p.totalBytes
                        val pr = if (t > 0) (done.toFloat() / t).coerceIn(0f, 1f) else null
                        if (pr == null || pr - last >= 0.01f) { last = pr ?: 0f; all(ImageLoad(progress = pr, loading = true)) }
                    }
                }
                val byName = images.values.associateBy { it.fileName }
                ZipInputStream(zip.inputStream().buffered()).use { zin ->
                    while (true) {
                        val entry = zin.nextEntry ?: break
                        val name = File(entry.name).name
                        val img = byName[name]
                        if (entry.isDirectory || img == null) continue
                        val target = File(dir, name)
                        val part = File(dir, "$name.part")
                        part.outputStream().use { zin.copyTo(it) }
                        part.renameTo(target)
                        Cleaned.use(app, img, target)
                        set(img.idx, ImageLoad(progress = 1f, file = target))
                        withContext(Dispatchers.Main) { ensureThumb(img, target) }
                    }
                }
            }
            _loads.update { m -> m + waiting.filter { m[it]?.file == null }.associateWith { ImageLoad(error = "ZIP 안에 없음") } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            waiting.forEach { failed(it, e) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { zip.delete() }
            zipLoading = false
        }
    }

    private fun failed(idx: Int, e: Exception) {
        Log.w(TAG, "불러오기 실패 $idx", e)
        when (e) {
            is DriveAuthException -> {
                needsReauth.value = true
                setError(idx, "다시 로그인 필요")
            }
            is DriveNotFoundException -> {
                setError(idx, "드라이브에 없음")
                images[idx]?.let { img -> viewModelScope.launch { dao.setMissing(img.id, true) } }
            }
            else -> setError(idx, if (cloudConfig != null) (e.message ?: "불러오기 실패") else "불러오기 실패")
        }
    }

    private fun set(idx: Int, load: ImageLoad) = _loads.update { it + (idx to load) }
    private fun setError(idx: Int, msg: String) = set(idx, ImageLoad(error = msg))

    override fun onCleared() {
        // 글 화면을 나가면: 용량 0 이면 바로 삭제, 아니면 오래 안 본 글부터 정리
        val id = archiveId
        Thread {
            val limit = runCatching { runBlocking { app.settings.current().viewCacheMb } }.getOrDefault(0)
            if (limit == 0) ViewCache.delete(app, id, keepOffline = true) else ViewCache.trim(app, limit)
        }.start()
    }

    companion object {
        private const val TAG = "ViewerViewModel"
        const val PARALLEL = 4
    }
}
