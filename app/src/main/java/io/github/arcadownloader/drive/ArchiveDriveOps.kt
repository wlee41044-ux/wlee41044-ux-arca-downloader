package io.github.arcadownloader.drive

import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchivePost
import io.github.arcadownloader.data.ArchiveStorage
import io.github.arcadownloader.data.DriveAccount

/**
 * 보관함에서 이름 바꾸기 / 분류 이동을 드라이브에도 똑같이 반영.
 * 드라이브 구조: 아카 다운로더/<제목>/  →  분류하면 아카 다운로더/<분류>/<제목>/
 */
class ArchiveDriveOps(private val app: ArcaApp) {
    private val accounts = app.database.accountDao()

    private suspend fun account(post: ArchivePost): DriveAccount? =
        post.accountId?.let { accounts.get(it) } ?: post.accountEmail?.let { accounts.byEmail(it) }

    private fun api(email: String) = DriveApi(app, app.http, email)

    /** 계정의 "아카 다운로더" 폴더 */
    private suspend fun root(acc: DriveAccount, api: DriveApi): String {
        acc.rootFolderId?.let { if (api.exists(it)) return it }
        val id = api.findFolder(DriveApi.ROOT_FOLDER_NAME, "root") ?: api.createFolder(DriveApi.ROOT_FOLDER_NAME, "root")
        accounts.setRootFolder(acc.id, id)
        return id
    }

    /** 글 제목 바꾸기: 드라이브 폴더 이름(ZIP 이면 ZIP 파일 이름도) */
    suspend fun rename(post: ArchivePost, title: String) {
        if (!ArchiveStorage.isDrive(post.storage)) return
        val email = post.accountEmail ?: return
        val name = FileNames.albumName(title)
        val api = api(email)
        post.driveFolderId?.let { api.rename(it, name) }
        if (post.storage == ArchiveStorage.DRIVE_ZIP) post.driveZipFileId?.let { api.rename(it, "$name.zip") }
    }

    /** 글을 분류 폴더로 옮기기 (categoryName = null 이면 "아카 다운로더" 바로 아래로) */
    suspend fun move(post: ArchivePost, categoryName: String?) {
        if (!ArchiveStorage.isDrive(post.storage)) return
        val folder = post.driveFolderId ?: return
        val email = post.accountEmail ?: return
        val acc = account(post) ?: throw DriveAuthException("다시 로그인 필요 ($email)")
        val api = api(email)
        val root = root(acc, api)
        val target = if (categoryName == null) root else categoryFolder(api, root, categoryName, create = true)!!
        api.move(folder, target)
    }

    /**
     * 책 나누기: 원래 책 폴더 옆(같은 분류 폴더 안)에 새 제목 폴더를 만들고 [fileIds] 를 옮김 → 새 폴더 ID.
     * 중간에 실패하면 옮긴 것을 되돌리고 새 폴더를 지운 뒤 예외를 그대로 던짐.
     */
    suspend fun splitFolder(post: ArchivePost, newTitle: String, fileIds: List<String>): String {
        val folder = post.driveFolderId ?: throw java.io.IOException("드라이브 폴더 정보가 없어요")
        val email = post.accountEmail ?: throw java.io.IOException("드라이브 계정 정보가 없어요")
        account(post) ?: throw DriveAuthException("다시 로그인 필요 ($email)")
        val api = api(email)
        val parent = api.parents(folder).firstOrNull() ?: throw java.io.IOException("드라이브 폴더 위치를 못 찾았어요")
        val target = api.createFolder(FileNames.albumName(newTitle), parent)
        val moved = mutableListOf<String>()
        try {
            for (id in fileIds) { api.move(id, target); moved += id }
        } catch (e: Exception) {
            runCatching { for (id in moved) api.move(id, folder) }
            runCatching { if (!api.hasChildren(target)) api.delete(target) }
            throw e
        }
        return target
    }

    private suspend fun categoryFolder(api: DriveApi, root: String, name: String, create: Boolean): String? {
        val clean = FileNames.albumName(name)
        return api.findFolder(clean, root) ?: if (create) api.createFolder(clean, root) else null
    }

    /** 분류 이름 바꾸기: 그 분류 폴더가 있는 계정마다 폴더 이름도 바꿈 */
    suspend fun renameCategory(emails: Collection<String>, oldName: String, newName: String) {
        for (email in emails) {
            val acc = accounts.byEmail(email) ?: continue
            val api = api(email)
            val root = root(acc, api)
            categoryFolder(api, root, oldName, create = false)?.let { api.rename(it, FileNames.albumName(newName)) }
        }
    }

    /** 분류 폴더가 비었으면 지움 (분류 삭제 후 글을 다 꺼낸 다음) */
    suspend fun deleteEmptyCategoryFolder(email: String, name: String) {
        val acc = accounts.byEmail(email) ?: return
        val api = api(email)
        val root = root(acc, api)
        val folder = categoryFolder(api, root, name, create = false) ?: return
        if (!api.hasChildren(folder)) api.delete(folder)
    }
}
