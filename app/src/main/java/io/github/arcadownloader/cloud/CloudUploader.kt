package io.github.arcadownloader.cloud

import android.content.Context
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.core.Mega
import io.github.arcadownloader.core.MegaCrypto
import io.github.arcadownloader.core.MegaException
import io.github.arcadownloader.core.Telegram
import io.github.arcadownloader.core.UrlExtractor
import io.github.arcadownloader.data.ArchiveImage
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveState
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.CloudConfig
import io.github.arcadownloader.data.MegaAccount
import io.github.arcadownloader.data.PostEntity
import io.github.arcadownloader.save.Thumbnails
import android.util.Log
import kotlinx.coroutines.delay
import java.io.File

/** 설정이 안 돼 있거나 로그인이 끊김: 다시 시도해도 안 됨 (파일은 폰에 보관) */
class CloudNotReadyException(message: String) : Exception(message)

data class CloudUploadResult(val uploaded: Int, val openUrl: String?, val location: String, val archiveId: Long = 0)

/**
 * 텔레그램 + 메가 저장.
 * - 사진 → 텔레그램 비공개 채널 (원본 파일, 10개씩 앨범)
 * - 영상·기타 파일 → MEGA "아카 다운로더/<제목>/" (메가 로그인 안 했으면 50MB 이하는 텔레그램으로)
 * 올린 파일은 보관함 기록(archive_images.driveFileId = "tg:<메시지번호>" / "mega:<핸들>")에 남겨
 * 중간에 끊겨도 다시 저장하면 빠진 것만 올린다.
 */
class CloudUploader(
    private val context: Context,
    private val progress: suspend (label: String, done: Int, total: Int, text: String) -> Unit,
) {
    private val app = context.applicationContext as ArcaApp
    private val archive = app.database.archiveDao()

    private enum class Dest { TELEGRAM, MEGA }

    suspend fun upload(post: PostEntity, title: String, files: List<File>): CloudUploadResult {
        val config = readyConfig()
        files.forEach { destination(it, config) }
        val record = archive.findUploading(post.id)?.takeIf { it.storage == ArchiveStorage.CLOUD } ?: create(post, title, files)
        return uploadRecord(record, title, post.url, files)
    }

    /** 텔레그램 연결 확인 */
    suspend fun readyConfig(): CloudConfig {
        val config = app.settings.cloudConfig()
        if (!config.telegramReady) {
            throw CloudNotReadyException("텔레그램이 연결되지 않았어요. 설정 > 텔레그램 + 메가 에서 봇을 연결해 주세요")
        }
        return config
    }

    /** 이미 만든 보관함 기록(state UPLOADING)에 맞춰 올리기. 다 올리면 DONE */
    suspend fun uploadRecord(record: ArchivePost, title: String, url: String, files: List<File>): CloudUploadResult {
        val config = readyConfig()
        val dest = files.associate { it.name to destination(it, config) }
        val images = archive.images(record.id)
        val byName = files.associateBy { it.name }
        val total = images.size
        var done = images.count { it.driveFileId != null }

        // 1) 텔레그램 (사진)
        val tgItems = images.filter { it.driveFileId == null && dest[it.fileName] == Dest.TELEGRAM && byName[it.fileName] != null }
        if (tgItems.isNotEmpty()) {
            val tg = TelegramClient(app.http, config.telegramToken!!)
            val chatId = config.telegramChatId!!
            // 10개씩, 그리고 한 번에 보내는 합계가 45MB 를 넘지 않게 (넘으면 텔레그램이 413 으로 거부)
            val groups = Telegram.groups(tgItems, { byName.getValue(it.fileName).length() })
            // 묶음 번호는 이번에 올리는 것 기준 (이어 올릴 때는 남은 것만)
            groups.forEachIndexed { gi, group ->
                progress("텔레그램 업로드 중", done, total, title)
                val caption = Telegram.caption(title, url, gi + 1, groups.size)
                val sent = try {
                    tg.sendDocuments(chatId, group.map { byName.getValue(it.fileName) }, caption)
                } catch (e: TelegramException) {
                    // 묶음 전송이 거부되면(Bad Request, 너무 큼) 한 장씩 보내 보기
                    if ((e.code != 400 && e.code != 413) || group.size == 1) throw e
                    Log.w(TAG, "묶음 전송 실패 → 한 장씩: ${e.message}")
                    group.mapIndexed { i, img ->
                        if (i > 0) delay(Telegram.pauseAfter(1))
                        try {
                            tg.sendDocuments(chatId, listOf(byName.getValue(img.fileName)), if (i == 0) caption else null).first()
                        } catch (e2: TelegramException) {
                            throw TelegramException("${img.fileName}: ${e2.message}", e2.retryable, e2.code)
                        }
                    }
                }
                group.forEachIndexed { i, img ->
                    sent.getOrNull(i)?.let { (msg, fileId) -> archive.setUploaded(img.id, "tg:$msg" + (fileId?.let { ":$it" } ?: "")) }
                }
                done += group.size
                if (archive.get(record.id)?.location == null && sent.isNotEmpty()) {
                    archive.setLocation(record.id, Telegram.messageLink(chatId, sent.first().first))
                }
                if (gi < groups.lastIndex) delay(Telegram.pauseAfter(group.size))
            }
        }

        // 2) MEGA (영상·기타)
        val megaItems = images.filter { it.driveFileId == null && dest[it.fileName] == Dest.MEGA && byName[it.fileName] != null }
        if (megaItems.isNotEmpty()) {
            val mega = MegaRouter(config.megaAccounts.ifEmpty {
                throw CloudNotReadyException("메가에 로그인되지 않았어요. 설정 > 텔레그램 + 메가 에서 로그인해 주세요")
            }, archive.get(record.id)!!, title)
            for (img in megaItems) {
                val f = byName.getValue(img.fileName)
                progress("메가 업로드 중", done, total, "$title · ${f.name}")
                val ref = mega.upload(f) { acc, bytes ->
                    val pct = (bytes * 100 / f.length().coerceAtLeast(1)).toInt()
                    progress("메가 업로드 중", done, total, "$title · ${f.name} $pct% · $acc")
                }
                archive.setUploaded(img.id, ref)
                done++
            }
        }
        progress("업로드 완료", total, total, title)

        archive.setState(record.id, ArchiveState.DONE)
        val saved = archive.get(record.id)!!
        val openUrl = saved.location ?: saved.driveFolderId?.let { Mega.folderUrl(it) }
        val where = buildList {
            if (images.any { dest[it.fileName] == Dest.TELEGRAM }) add("텔레그램 ${config.telegramChatTitle ?: "채널"}")
            if (images.any { dest[it.fileName] == Dest.MEGA }) add("메가 ${FOLDER_NAME}/$title")
        }.joinToString(" · ")
        return CloudUploadResult(files.size, openUrl, where, record.id)
    }

    /** 사진은 텔레그램, 나머지는 메가. 메가가 없으면 50MB 이하만 텔레그램으로 */
    private fun destination(f: File, config: CloudConfig): Dest {
        val small = f.length() <= Telegram.MAX_UPLOAD
        if (FileNames.isImage(f.name) && small) return Dest.TELEGRAM
        if (config.megaReady) return Dest.MEGA
        if (small) return Dest.TELEGRAM
        throw CloudNotReadyException("50MB 넘는 파일(${f.name})은 메가로만 올릴 수 있어요. 설정 > 텔레그램 + 메가 에서 메가에 로그인해 주세요")
    }

    /**
     * 메가 여러 계정 돌려 쓰기: 위 계정부터, 남은 공간(파일 크기 + 여유 100MB)이 있는 계정에 올림.
     * 올리다 가득 차면(-17) 다음 계정으로. 글 폴더는 계정마다 하나씩 만듦.
     */
    private inner class MegaRouter(private val accounts: List<MegaAccount>, private val record: ArchivePost, private val title: String) {
        private val free = mutableMapOf<String, Long>()
        private val skip = mutableSetOf<String>()
        private val expired = mutableListOf<String>()
        private val folders = mutableMapOf<String, String>().apply {
            val email = record.accountEmail
            val folder = record.driveFolderId
            if (email != null && folder != null) put(email, folder)
        }

        private fun client(acc: MegaAccount) = MegaClient(app.http, acc.sid, MegaCrypto.b64decode(acc.masterKey))

        /** 올리고 보관함 기록용 "mega:<핸들>:<키>:<이메일>" 을 돌려줌 */
        suspend fun upload(f: File, onProgress: suspend (String, Long) -> Unit): String {
            while (true) {
                val acc = pick(f.length())
                val mega = client(acc)
                try {
                    val folder = folders[acc.email] ?: postFolder(mega, acc).also { h ->
                        folders[acc.email] = h
                        if (record.driveFolderId == null) {
                            archive.setFolder(record.id, h)
                            archive.setAccountEmail(record.id, acc.email)
                        }
                    }
                    val (handle, nodeKey) = mega.upload(f, folder) { bytes -> onProgress(acc.email, bytes) }
                    free[acc.email] = (free[acc.email] ?: 0L) - f.length()
                    return "mega:$handle:${MegaCrypto.b64encode(nodeKey)}:${acc.email}"
                } catch (e: MegaException) {
                    when {
                        e.code == -17 -> { Log.w(TAG, "메가 ${acc.email} 가득 참 → 다음 계정"); skip += acc.email }
                        Mega.sessionExpired(e.code) -> { skip += acc.email; expired += acc.email }
                        else -> throw e
                    }
                }
            }
        }

        private suspend fun pick(size: Long): MegaAccount {
            for (acc in accounts) {
                if (acc.email in skip) continue
                val room = free[acc.email] ?: try {
                    val (used, total) = client(acc).quota()
                    app.settings.setMegaQuota(acc.email, used, total)
                    (total - used).also { free[acc.email] = it }
                } catch (e: MegaException) {
                    if (Mega.sessionExpired(e.code)) { skip += acc.email; expired += acc.email; continue }
                    throw e
                }
                if (room >= size + MEGA_MARGIN) return acc
                skip += acc.email
            }
            if (expired.isNotEmpty() && expired.size == accounts.size) {
                throw CloudNotReadyException("메가 로그인이 만료됐어요 (${expired.joinToString()}). 설정에서 다시 로그인해 주세요")
            }
            throw CloudNotReadyException(
                "메가 계정이 모두 가득 찼어요" + (if (expired.isNotEmpty()) " (로그인 만료: ${expired.joinToString()})" else "") +
                    ". 계정을 추가하거나 공간을 비운 뒤 다시 저장해 주세요. 파일은 폰에 보관 중이에요"
            )
        }

        /** "아카 다운로더" 폴더 아래 글 폴더. 저장해 둔 상위 폴더가 지워졌으면 다시 찾기/만들기 */
        private suspend fun postFolder(mega: MegaClient, acc: MegaAccount): String {
            acc.root?.let { root ->
                try {
                    return mega.createFolder(title, root)
                } catch (e: MegaException) {
                    if (Mega.sessionExpired(e.code) || Mega.retryable(e.code) || e.code == -17) throw e
                    app.settings.setMegaRoot(acc.email, null)
                }
            }
            val root = mega.ensureTopFolder(FOLDER_NAME)
            app.settings.setMegaRoot(acc.email, root)
            return mega.createFolder(title, root)
        }
    }

    private suspend fun create(post: PostEntity, title: String, files: List<File>): ArchivePost {
        val thumbDir = Thumbnails.dir(context, post.id)
        val thumbs = files.mapIndexed { i, f ->
            progress("썸네일 만드는 중", i, files.size, title)
            if (FileNames.isImage(f.name)) Thumbnails.create(context, f, Thumbnails.fileFor(thumbDir, f.name)) else null
        }
        val id = archive.insert(
            ArchivePost(
                sourcePostId = post.id,
                postUrl = post.url,
                title = title,
                channel = UrlExtractor.channelOf(post.url),
                storage = ArchiveStorage.CLOUD,
                state = ArchiveState.UPLOADING,
                imageCount = files.size,
                totalBytes = files.sumOf { it.length() },
            )
        )
        archive.insertImages(files.mapIndexed { i, f ->
            ArchiveImage(archiveId = id, idx = i + 1, fileName = f.name, thumbPath = thumbs[i]?.path, size = f.length())
        })
        return archive.get(id)!!
    }

    companion object {
        const val FOLDER_NAME = "아카 다운로더"
        private const val TAG = "CloudUploader"
        /** 계정을 넘길 때 남겨 둘 여유 공간 */
        private const val MEGA_MARGIN = 100L * 1024 * 1024
    }
}
