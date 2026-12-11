package io.github.arcadownloader.cloud

import android.util.Log
import androidx.room.InvalidationTracker
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.TgBackup
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.Bookmark
import io.github.arcadownloader.data.Category
import io.github.arcadownloader.viewer.AiZipExchange
import io.github.arcadownloader.viewer.Translations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * 텔레그램 백업 (재요청: 앱을 실수로 지웠을 때 복구, "텔레그램에 넣은 것만 백업되게").
 * 텔레그램(+메가)에 올린 책들의 보관함 기록(쪽 목록·책갈피·분류·번역 정보)만 JSON 으로 채널에 올리고 고정.
 * 기록이 바뀌면 30초 뒤 같은 메시지의 파일을 바꿔 둠. 다시 깔고 같은 채널을 연결하면 고정된 백업을 찾아 복원을 물음.
 * 토큰·메가 세션 같은 비밀은 넣지 않음.
 */
object TelegramBackup {
    private const val TAG = "TelegramBackup"
    private const val DELAY_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val dirty = MutableStateFlow(0L)

    /** 마지막 백업 결과 문구 */
    val status = MutableStateFlow<String?>(null)

    /** 채널에서 찾은, 아직 복원하지 않은 백업 */
    data class Found(val chatId: Long, val messageId: Long, val date: Long, val backup: TgBackup.Backup, val newBooks: Int)
    val found = MutableStateFlow<Found?>(null)
    val busy = MutableStateFlow(false)

    @OptIn(FlowPreview::class)
    fun init(app: ArcaApp) {
        app.database.invalidationTracker.addObserver(object : InvalidationTracker.Observer(arrayOf("archive_posts", "archive_images", "bookmarks", "categories")) {
            override fun onInvalidated(tables: Set<String>) { dirty.value++ }
        })
        scope.launch {
            dirty.debounce(DELAY_MS).collect { runCatching { backup(app, force = false) } }
        }
        // 텔레그램을 (다시) 연결하면 그 채널의 백업부터 확인
        scope.launch {
            app.settings.cloud.map { if (it.telegramReady) it.telegramChatId to it.telegramToken else null }
                .distinctUntilChanged()
                .collect { if (it == null) found.value = null else check(app) }
        }
    }

    private fun client(app: ArcaApp, token: String) = TelegramClient(app.http, token)

    /** 연결한 채널에 고정된 백업이 있고 아직 없는 책이 있으면 [found] 에 올림. 확인이 끝나야 백업을 올림 */
    suspend fun check(app: ArcaApp) = lock.withLock {
        val c = app.settings.cloudConfig()
        if (!c.telegramReady) return@withLock
        val chatId = c.telegramChatId!!
        if (app.settings.tgBackupState().first == chatId) return@withLock
        try {
            val tg = client(app, c.telegramToken!!)
            val pinned = TgBackup.pinned(tg.getChat(chatId))
            if (pinned == null) {
                app.settings.setTgBackupState(chatId, 0L)
            } else {
                val backup = read(tg, pinned.fileId)
                val have = existingKeys(app)
                val newBooks = backup.books.count { TgBackup.key(it.postUrl, it.createdAt) !in have }
                if (newBooks == 0) app.settings.setTgBackupState(chatId, pinned.messageId)
                else found.value = Found(chatId, pinned.messageId, pinned.date, backup, newBooks)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "백업 확인 실패: ${e.javaClass.simpleName}")
            status.value = "텔레그램 백업을 확인하지 못했어요: ${e.message ?: e.javaClass.simpleName} (다음에 앱을 열 때 다시 확인해요)"
            return@withLock
        }
        dirty.value++
    }

    private suspend fun read(tg: TelegramClient, fileId: String): TgBackup.Backup {
        val buf = ByteArrayOutputStream()
        tg.download(fileId, buf) { _, _ -> }
        val text = GZIPInputStream(buf.toByteArray().inputStream()).bufferedReader().use { it.readText() }
        return TgBackup.decode(text)
    }

    private suspend fun existingKeys(app: ArcaApp): Set<String> =
        app.database.archiveDao().cloudPosts().map { TgBackup.key(it.postUrl, it.createdAt) }.toSet()

    /** [복원하기]: 백업의 책 중 없는 것만 보관함에 넣음 */
    fun restore(app: ArcaApp) {
        val f = found.value ?: return
        scope.launch {
            busy.value = true
            try {
                lock.withLock {
                    val n = insert(app, f.backup)
                    app.settings.setTgBackupState(f.chatId, f.messageId)
                    found.value = null
                    status.value = "백업에서 책 ${n}권을 되살렸어요"
                }
                dirty.value++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "복원 실패: ${e.javaClass.simpleName}")
                status.value = "복원하지 못했어요: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy.value = false
            }
        }
    }

    /** [복원 안 함]: 이 채널의 예전 백업은 그대로 두고(고정만 바뀜) 지금 보관함으로 새 백업을 만듦 */
    fun skip(app: ArcaApp) {
        val f = found.value ?: return
        scope.launch {
            lock.withLock {
                app.settings.setTgBackupState(f.chatId, 0L)
                found.value = null
            }
            dirty.value++
        }
    }

    private suspend fun insert(app: ArcaApp, b: TgBackup.Backup): Int {
        val db = app.database
        val dao = db.archiveDao()
        val cats = db.categoryDao()
        suspend fun categoryId(name: String): Long =
            cats.byName(name)?.id ?: cats.insert(Category(name = name, sortOrder = cats.maxSort() + 1))
        b.categories.forEach { categoryId(it) }
        val have = existingKeys(app).toMutableSet()
        var n = 0
        for (k in b.books) {
            if (!have.add(TgBackup.key(k.postUrl, k.createdAt))) continue
            val id = dao.insert(
                ArchivePost(
                    sourcePostId = null, postUrl = k.postUrl, title = k.title, channel = k.channel,
                    storage = ArchiveStorage.CLOUD, state = ArchiveState.DONE,
                    accountEmail = k.accountEmail, driveFolderId = k.folderId, location = k.location,
                    imageCount = k.imageCount, totalBytes = k.totalBytes, createdAt = k.createdAt,
                    lastViewedAt = k.lastViewedAt, categoryId = k.category?.let { categoryId(it) },
                ),
            )
            dao.insertImages(k.images.map { ArchiveImage(archiveId = id, idx = it.idx, fileName = it.fileName, driveFileId = it.ref, size = it.size, uploadedAt = it.uploadedAt) })
            val byIdx = dao.images(id).associateBy { it.idx }
            k.images.filter { it.origRef != null }.forEach { i ->
                byIdx[i.idx]?.let { Translations.rememberOriginal(app, id, it.id, i.origRef!!, i.origSize) }
            }
            k.origTitle?.let { t -> File(Translations.dir(app, id).apply { mkdirs() }, "original-title.txt").writeText(t) }
            k.code?.let { AiZipExchange.restoreCode(app, id, it) }
            k.marks.forEach { db.bookmarkDao().insert(Bookmark(archiveId = id, page = it.page, name = it.name, createdAt = it.createdAt)) }
            n++
        }
        Translations.version.value++
        return n
    }

    private suspend fun build(app: ArcaApp): TgBackup.Backup {
        val db = app.database
        val dao = db.archiveDao()
        val cats = db.categoryDao().all()
        val catName = cats.associate { it.id to it.name }
        val books = dao.cloudPosts().map { p ->
            val originals = Translations.originals(app, p.id)
            TgBackup.Book(
                postUrl = p.postUrl, title = p.title, channel = p.channel, accountEmail = p.accountEmail,
                folderId = p.driveFolderId, location = p.location, imageCount = p.imageCount, totalBytes = p.totalBytes,
                createdAt = p.createdAt, lastViewedAt = p.lastViewedAt, category = p.categoryId?.let { catName[it] },
                origTitle = File(Translations.dir(app, p.id), "original-title.txt").takeIf { it.isFile }?.readText(),
                code = AiZipExchange.codeOf(app, p.id),
                images = dao.images(p.id).map { i ->
                    val o = originals[i.id]
                    TgBackup.Img(i.idx, i.fileName, i.driveFileId, i.size, i.uploadedAt, o?.first, o?.second ?: 0)
                },
                marks = db.bookmarkDao().list(p.id).map { TgBackup.Mark(it.page, it.name, it.createdAt) },
            )
        }
        return TgBackup.Backup(System.currentTimeMillis(), cats.map { it.name }, books)
    }

    /** [지금 백업하기] */
    fun backupNow(app: ArcaApp) {
        scope.launch {
            busy.value = true
            try { backup(app, force = true) } finally { busy.value = false }
        }
    }

    private suspend fun backup(app: ArcaApp, force: Boolean) = lock.withLock {
        val c = app.settings.cloudConfig()
        if (!c.telegramReady) return@withLock
        val chatId = c.telegramChatId!!
        val (checkedChat, msgId) = app.settings.tgBackupState()
        // 이 채널의 예전 백업을 확인(복원 여부 결정)하기 전에는 덮어쓰지 않음
        if (checkedChat != chatId || found.value != null) return@withLock
        try {
            val b = build(app)
            if (b.books.isEmpty() && msgId == 0L) return@withLock
            val hash = sha(TgBackup.encode(b.copy(savedAt = 0)))
            val hashFile = File(app.filesDir, "tg-backup.hash")
            val mark = "$chatId:$msgId:$hash"
            if (!force && hashFile.isFile && hashFile.readText() == mark) return@withLock

            // 시험판: 다른 이름으로 올리고 고정하지 않음 → 정식판이 고정한 진짜 백업을 건드리지 않음 (복원은 진짜 백업에서 시험 가능)
            val test = io.github.arcadownloader.BuildConfig.IS_TEST
            val file = File(app.cacheDir, if (test) "arca-backup-test.json.gz" else TgBackup.FILE_NAME)
            GZIPOutputStream(file.outputStream()).bufferedWriter().use { it.write(TgBackup.encode(b)) }
            val now = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date())
            val caption = (if (test) "[시험판] " else "") + "📦 아카 다운로더 백업 · 책 ${b.books.size}권 · $now\n" +
                "앱을 다시 깔고 이 채널을 연결하면 이 파일로 복원해요. 고정을 풀거나 지우지 마세요."
            val tg = client(app, c.telegramToken!!)
            var id = msgId
            if (id != 0L) {
                try {
                    tg.replaceDocument(chatId, id, file, caption)
                } catch (e: TelegramException) {
                    if (e.code != 400) throw e
                    if (!e.message.orEmpty().contains("not modified", true)) id = 0L // 지워진 메시지 → 새로
                }
            }
            var pinFailed = false
            if (id == 0L) {
                id = tg.sendDocuments(chatId, listOf(file), caption).first().first
                if (!test) pinFailed = runCatching { tg.pin(chatId, id) }.isFailure
                app.settings.setTgBackupState(chatId, id)
            }
            file.delete()
            hashFile.writeText("$chatId:$id:$hash")
            status.value = "텔레그램 백업: 책 ${b.books.size}권 · $now" +
                if (pinFailed) "\n백업 메시지를 고정하지 못했어요. 채널에서 직접 고정하거나 봇에 '메시지 수정' 권한을 주세요" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "백업 실패: ${e.javaClass.simpleName}")
            status.value = "텔레그램 백업 실패: ${e.message ?: e.javaClass.simpleName} (기록이 바뀌면 다시 시도해요)"
        }
    }

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
