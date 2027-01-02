package io.github.arcadownloader.viewer

import android.util.Log
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.cloud.TelegramClient
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.data.ArchiveStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 번역본을 텔레그램에 올려 그 쪽의 원본 대신 씀 (재요청: 원본을 먼저 띄우지 말고 번역본만, 번역본도 텔레그램에).
 * 올린 뒤에는 폰의 번역본 그림을 지우고(썸네일만 남김) 보관함 기록의 그 쪽 파일 = 텔레그램 번역본.
 * 원래 파일 정보는 originals.txt 에 남겨 [번역 지우기] 때 되돌림.
 */
object TranslationUpload {
    private const val TAG = "TranslationUpload"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    /** 진행 문구 (없으면 null) */
    val status = MutableStateFlow<String?>(null)

    /** [archiveIds] 책들의 폰에 있는 번역본을 올림 (텔레그램이 연결 안 됐으면 그대로 둠) */
    fun start(app: ArcaApp, archiveIds: Collection<Long>) {
        scope.launch {
            lock.withLock {
                try { run(app, archiveIds) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Log.w(TAG, "올리기 실패", e)
                    status.value = "번역본을 텔레그램에 못 올렸어요: ${e.message ?: e.javaClass.simpleName} (폰에 그대로 있어요)"
                }
            }
        }
    }

    /** 폰에 있는 번역본이 있는 모든 책 */
    fun startAll(app: ArcaApp) = start(app, Translations.counts(app).keys)

    private suspend fun run(app: ArcaApp, archiveIds: Collection<Long>) {
        val c = app.settings.cloudConfig()
        if (!c.telegramReady) return
        val tg = TelegramClient(app.http, c.telegramToken!!)
        val chatId = c.telegramChatId!!
        val dao = app.database.archiveDao()
        var done = 0
        for (id in archiveIds) {
            val post = dao.get(id) ?: continue
            if (post.storage == ArchiveStorage.DRIVE_ZIP) continue // ZIP 하나로 올린 책은 쪽마다 바꿀 수 없어 폰에 둠
            val local = Translations.localIds(app, id)
            if (local.isEmpty()) continue
            val images = dao.images(id).associateBy { it.id }
            for ((k, imageId) in local.withIndex()) {
                val img = images[imageId] ?: continue
                val file = File(Translations.dir(app, id), "$imageId.jpg")
                status.value = "번역본 텔레그램에 올리는 중… 「${post.title.take(20)}」 ${k + 1}/${local.size}"
                val sent = tg.sendDocuments(chatId, listOf(file), if (k == 0) "[번역본] ${post.title}" else null).first()
                val ref = "tg:${sent.first}" + (sent.second?.let { ":$it" } ?: "")
                img.driveFileId?.let { Translations.rememberOriginal(app, id, imageId, it, img.size) }
                // 뷰어 임시 저장소의 원본을 지워 다음에 번역본을 받게
                File(ViewCache.dir(app, id), img.fileName).delete()
                dao.replaceFile(imageId, ref, file.length())
                file.delete()
                done++
                delay(Telegram.pauseAfter(1))
            }
            Translations.version.value++
        }
        status.value = if (done > 0) "번역본 ${done}쪽을 텔레그램에 올리고 원본 대신 쓰게 했어요" else null
        // 앱에 받아 둔 책이면 바뀐 쪽(번역본)을 다시 받아 둠
        if (done > 0) OfflineSaver.start(app)
    }

    /** 한 쪽만 원본으로 되돌리기 (올리는 중이면 끝난 뒤에) */
    suspend fun restorePage(app: ArcaApp, archiveId: Long, imageId: Long) = lock.withLock {
        val dao = app.database.archiveDao()
        Translations.originals(app, archiveId)[imageId]?.let { orig ->
            // 먼저 지우고 기록을 바꿈 (기록이 바뀌면 열려 있는 화면이 바로 원본을 다시 받으므로)
            dao.images(archiveId).firstOrNull { it.id == imageId }?.let { File(ViewCache.dir(app, archiveId), it.fileName).delete() }
            dao.replaceFile(imageId, orig.first, orig.second)
        }
        Translations.clearPage(app, archiveId, imageId)
    }

    /** [번역 지우기]: 텔레그램으로 바꾼 쪽을 원래 파일로 되돌리고 번역 폴더를 지움 */
    suspend fun restore(app: ArcaApp, archiveId: Long) {
        val dao = app.database.archiveDao()
        val images = dao.images(archiveId).associateBy { it.id }
        for ((imageId, orig) in Translations.originals(app, archiveId)) {
            val img = images[imageId] ?: continue
            File(ViewCache.dir(app, archiveId), img.fileName).delete()
            dao.replaceFile(imageId, orig.first, orig.second)
        }
        // 자동 번역한 제목이면 원래 제목으로 (그 뒤 사용자가 직접 바꾼 제목은 그대로 둠)
        val dir = Translations.dir(app, archiveId)
        val before = File(dir, "original-title.txt").takeIf { it.isFile }?.readText()
        val after = File(dir, "translated-title.txt").takeIf { it.isFile }?.readText()
        if (!before.isNullOrBlank() && after != null && dao.get(archiveId)?.title == after) dao.setTitle(archiveId, before)
        Translations.clear(app, archiveId)
    }
}
