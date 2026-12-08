package io.github.arcadownloader.viewer

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.MegaCrypto
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.download.Notifications
import io.github.arcadownloader.drive.DriveApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * 번역 맡기기: 책 한 권을 처음부터 끝까지 역식해 둠 (백그라운드, 앱을 닫아도 계속).
 * 원본은 드라이브/텔레그램/메가에서 잠깐 받아(이미 본 쪽은 뷰어 임시 저장소 것을 씀) 역식한 뒤 지움.
 * 무료 사용량을 넘으면(429) 1분 쉬고 이어 감. 이미 역식한 쪽은 건너뜀.
 */
class TranslateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app = context.applicationContext as ArcaApp
    private val archiveId = inputData.getLong(KEY_ARCHIVE, -1)

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("번역 준비 중...", 0, 0)

    private fun foreground(title: String, done: Int, total: Int): ForegroundInfo {
        val n = Notifications.saveProgress(applicationContext, title, done, total, null)
        val id = ID_BASE + archiveId.toInt()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id, n)
    }

    /** 마지막으로 실패한 쪽의 이유 (칸에 보여 줌) */
    private var lastError: String? = null

    private suspend fun report(done: Int, total: Int, failed: Int, message: String) {
        setProgress(workDataOf(KEY_DONE to done, KEY_TOTAL to total, KEY_FAILED to failed, KEY_MESSAGE to message, KEY_ERROR to lastError))
        runCatching { setForeground(foreground("번역 중 $done/$total", done, total)) }
    }

    override suspend fun doWork(): Result {
        val dao = app.database.archiveDao()
        val post = dao.get(archiveId) ?: return Result.success()
        if (!app.settings.trReady.first()) return fail("설정 → 만화 역식에서 AI 키를 넣어 주세요")
        if (!ArchiveStorage.isDrive(post.storage) && post.storage != ArchiveStorage.CLOUD) {
            return fail("폰(갤러리·ZIP)에 저장한 책은 아직 번역할 수 없어요")
        }
        val pages = dao.images(archiveId).filter { !FileNames.isVideo(it.fileName) }.sortedBy { it.idx }
        val total = pages.size
        val work = File(app.cacheDir, "translate-work/$archiveId").apply { mkdirs() }
        val viewDir = ViewCache.dir(app, archiveId)
        var done = 0
        var failed = 0
        log("시작: ${pages.size}쪽 (이미 한 쪽은 건너뜀)")
        try {
            val fetch = Fetch(app, post)
            for ((pi, img) in pages.withIndex()) {
                if (PageTranslator.cached(app, archiveId, img.id) != null) { done++; continue }
                report(done, total, failed, "${img.idx}쪽 원본 받는 중")
                val file = try {
                    File(viewDir, img.fileName).takeIf { it.isFile } ?: File(work, img.fileName).takeIf { it.isFile }
                        ?: fetch.get(img, work)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "원본 받기 실패 ${img.idx}", e)
                    lastError = "${img.idx}쪽 원본 받기: ${e.message ?: e.javaClass.simpleName}"
                    log(lastError!!)
                    failed++
                    continue
                }
                var tries = 0
                while (true) {
                    report(done, total, failed, "${img.idx}쪽 역식 중")
                    try {
                        // 기다리는 동안 몇 초째인지 보여 줌 (멈춘 건지 알 수 있게)
                        var waiting = "AI"
                        var sec = 0
                        val t = kotlinx.coroutines.coroutineScope {
                            val ticker = launch {
                                while (true) { delay(5000); sec += 5; report(done, total, failed, "${img.idx}쪽 역식 중… $waiting 응답 기다리는 중 ${sec}초") }
                            }
                            try {
                                // 맥락: 책 제목 + 바로 앞 쪽 대사 (말투·이름이 쪽마다 달라지지 않게)
                                val prev = pages.getOrNull(pi - 1)?.let { PageTranslator.cached(app, archiveId, it.id)?.bubbles }.orEmpty()
                                PageTranslator.translate(app, archiveId, img.id, file, io.github.arcadownloader.core.TrContext(post.title, previous = prev),
                                    onNote = { log("${img.idx}쪽: $it") },
                                    onWaiting = { waiting = it; sec = 0 })
                            } finally { ticker.cancel() }
                        }
                        done++
                        log("${img.idx}쪽 완료 · 말풍선 ${t.bubbles.size}개 ($waiting)")
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: TranslateRateLimit) {
                        // 무료 사용량: 1분 쉬고 다시 (하루 한도면 오래 걸림 → 5번 넘으면 멈춤, 다시 맡기면 이어서)
                        lastError = "${img.idx}쪽: ${e.message}"
                        log("${img.idx}쪽: 쓸 수 있는 AI 가 모두 바쁘거나 한도 → 1분 쉬고 다시 (${e.message})")
                        if (++tries > 5) return fail("AI 가 계속 바쁘거나 무료 사용량을 다 썼어요. 나중에 [다시] 를 누르면 이어서 해요 ($done/$total)")
                        for (s in 60 downTo 1 step 5) { report(done, total, failed, "AI 가 바빠서 쉬는 중… ${s}초 뒤 다시"); delay(5000) }
                    } catch (e: TranslateKeyError) {
                        return fail(e.message ?: "API 키 오류")
                    } catch (e: Exception) {
                        Log.w(TAG, "역식 실패 ${img.idx}", e)
                        lastError = "${img.idx}쪽: ${e.message ?: e.javaClass.simpleName}"
                        log(lastError!!)
                        if (++tries >= 2) { failed++; break }
                        delay(3000)
                    }
                }
                if (file.parentFile == work) file.delete()
            }
        } finally {
            withContext(Dispatchers.IO) { work.deleteRecursively() }
        }
        val msg = if (failed > 0) "끝까지 했어요 (${failed}쪽 실패, [이어서]로 실패한 쪽만 다시)" else "다 했어요"
        log(msg)
        return Result.success(workDataOf(KEY_DONE to done, KEY_TOTAL to total, KEY_FAILED to failed, KEY_MESSAGE to msg, KEY_ERROR to lastError))
    }

    private fun fail(message: String): Result {
        log("멈춤: $message")
        return Result.failure(workDataOf(KEY_MESSAGE to message))
    }

    private fun log(line: String) = runCatching { TranslateLog.add(app, archiveId, line) }

    /** 원본 한 장 받기 (드라이브 / 드라이브 ZIP / 텔레그램 / 메가) — 뷰어와 같은 방식 */
    private class Fetch(private val app: ArcaApp, private val post: ArchivePost) {
        private var cloud: io.github.arcadownloader.data.CloudConfig? = null
        private val api = post.accountEmail?.let { DriveApi(app, app.http, it) }
        private var zipDone = false

        suspend fun get(img: ArchiveImage, dir: File): File {
            val target = File(dir, img.fileName)
            if (post.storage == ArchiveStorage.DRIVE_ZIP) {
                if (!zipDone) { unzipAll(dir); zipDone = true }
                return target.takeIf { it.isFile } ?: throw IOException("ZIP 안에 없음")
            }
            val ref = img.driveFileId ?: throw IOException("업로드 안 됨")
            val part = File(dir, img.fileName + ".part")
            withContext(Dispatchers.IO) {
                part.outputStream().use { out ->
                    if (post.storage == ArchiveStorage.CLOUD) {
                        val c = cloud ?: app.settings.cloudConfig().also { cloud = it }
                        val tg = Telegram.parseRef(ref)
                        if (tg != null) {
                            val fileId = tg.second ?: throw IOException("텔레그램에서 열어야 하는 파일")
                            if (!c.telegramReady) throw IOException("텔레그램 연결 필요")
                            io.github.arcadownloader.cloud.TelegramClient(app.http, c.telegramToken!!).download(fileId, out) { _, _ -> }
                        } else {
                            val parts = ref.split(':', limit = 4)
                            if (parts.size < 3) throw IOException("메가에서 열어야 하는 파일")
                            val email = parts.getOrNull(3) ?: post.accountEmail
                            val acc = c.megaAccounts.firstOrNull { it.email == email } ?: c.megaAccounts.firstOrNull() ?: throw IOException("메가 로그인 필요")
                            io.github.arcadownloader.cloud.MegaClient(app.http, acc.sid, MegaCrypto.b64decode(acc.masterKey))
                                .download(parts[1], MegaCrypto.b64decode(parts[2]), out) { _, _ -> }
                        }
                    } else {
                        (api ?: throw IOException("계정 정보 없음")).download(ref, out) { _, _ -> }
                    }
                }
                if (!part.renameTo(target)) throw IOException("파일 저장 실패")
            }
            return target
        }

        private suspend fun unzipAll(dir: File) = withContext(Dispatchers.IO) {
            val api = api ?: throw IOException("계정 정보 없음")
            val id = post.driveZipFileId ?: throw IOException("드라이브에 없음")
            val zip = File(dir, "_post.zip")
            try {
                zip.outputStream().use { out -> api.download(id, out) { _, _ -> } }
                ZipInputStream(zip.inputStream().buffered()).use { zin ->
                    while (true) {
                        val e = zin.nextEntry ?: break
                        if (e.isDirectory) continue
                        File(dir, File(e.name).name).outputStream().use { zin.copyTo(it) }
                    }
                }
            } finally {
                zip.delete()
            }
        }
    }

    companion object {
        private const val TAG = "TranslateWorker"
        private const val ID_BASE = 40000
        const val TAG_ALL = "translate"
        const val KEY_ARCHIVE = "archive"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_FAILED = "failed"
        const val KEY_MESSAGE = "message"
        const val KEY_ERROR = "error"

        fun name(archiveId: Long) = "translate-$archiveId"
        fun tagFor(archiveId: Long) = "translate-a$archiveId"
        fun archiveOf(tags: Set<String>): Long? = tags.firstOrNull { it.startsWith("translate-a") }?.removePrefix("translate-a")?.toLongOrNull()

        /** 번역 맡기기 (같은 책이 이미 맡겨져 있으면 그대로) */
        fun enqueue(context: Context, archiveId: Long) {
            val req = OneTimeWorkRequestBuilder<TranslateWorker>()
                .setInputData(workDataOf(KEY_ARCHIVE to archiveId))
                .addTag(TAG_ALL).addTag(tagFor(archiveId))
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(name(archiveId), ExistingWorkPolicy.KEEP, req)
        }

        fun cancel(context: Context, archiveId: Long) = WorkManager.getInstance(context).cancelUniqueWork(name(archiveId))
    }
}
