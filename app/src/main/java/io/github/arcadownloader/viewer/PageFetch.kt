package io.github.arcadownloader.viewer

import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.MegaCrypto
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.drive.DriveApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/** 원본 한 장 받기 (드라이브 / 드라이브 ZIP / 텔레그램 / 메가) — 뷰어와 같은 방식 */
class PageFetch(private val app: ArcaApp, private val post: ArchivePost) {
    private var cloud: io.github.arcadownloader.data.CloudConfig? = null
    private val api = post.accountEmail?.let { DriveApi(app, app.http, it) }
    private var zipDone = false

    suspend fun get(img: ArchiveImage, dir: File): File {
        val target = File(dir, img.fileName)
        if (post.storage == ArchiveStorage.DRIVE_ZIP) {
            if (!zipDone) { unzipAll(dir); zipDone = true }
            withContext(Dispatchers.IO) { Cleaned.use(app, img, target) }
            return target.takeIf { it.isFile } ?: throw IOException("ZIP 안에 없음")
        }
        val ref = img.driveFileId ?: throw IOException("업로드 안 됨")
        // 뷰어·앱에 받아 두기·번역 ZIP 이 같은 쪽을 동시에 받을 수 있어서: 이미 받았으면 그것을 쓰고, 받는 중 파일 이름은 따로
        if (target.isFile && target.length() > 0) return target
        // 워터마크를 지운 쪽이면 그 그림
        if (withContext(Dispatchers.IO) { Cleaned.use(app, img, target) }) return target
        val part = File(dir, ".dl-" + System.nanoTime().toString(36) + ".part")
        dir.mkdirs()
        withContext(Dispatchers.IO) {
          try {
            part.outputStream().use { out ->
                if (post.storage == ArchiveStorage.CLOUD || Telegram.parseRef(ref) != null) {
                    val c = cloud ?: app.settings.cloudConfig().also { cloud = it }
                    val tg = Telegram.parseRef(ref)
                    if (tg != null) {
                        if (!c.telegramReady) throw IOException("텔레그램 연결 필요")
                        val fresh = io.github.arcadownloader.cloud.TelegramClient(app.http, c.telegramToken!!)
                            .downloadMessage(c.telegramChatId!!, tg.first, tg.second, out) { _, _ -> }
                        if (fresh != null) app.database.archiveDao().replaceFile(img.id, "tg:${tg.first}:$fresh", img.size)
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
            if (!part.renameTo(target)) {
                // 다른 쪽에서 먼저 받아 둔 경우는 성공, 아니면 복사로 다시
                if (!(target.isFile && target.length() > 0)) moveByCopy(part, target, img.fileName)
                part.delete()
            }
          } catch (e: Exception) {
            part.delete()
            throw e
          }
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

    /** 이름 바꾸기가 안 될 때 복사로. 그래도 안 되면 이유를 담아 실패 */
    private fun moveByCopy(part: File, target: File, name: String) {
        try {
            part.copyTo(target, overwrite = true)
        } catch (e: Exception) {
            throw IOException("파일 저장 실패 ($name: ${e.javaClass.simpleName} ${e.message.orEmpty().take(80)})")
        }
    }
}
