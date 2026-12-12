package io.github.arcadownloader.viewer

import android.content.Context
import io.github.arcadownloader.core.DriveQuota
import io.github.arcadownloader.core.ViewerLogic
import java.io.File

/** 뷰어용 원본 임시 저장소: cacheDir/view/<보관함 글 ID>/ (갤러리/다운로드 폴더에는 절대 저장하지 않음) */
object ViewCache {
    private const val TOUCH = ".last"

    fun root(context: Context) = File(context.cacheDir, "view")

    /** 이 글의 원본이 있는 곳: 폰에 받아 둔 책이면 filesDir/offline/<ID> (지워지지 않음), 아니면 임시 저장소 */
    fun dir(context: Context, archiveId: Long) =
        if (isOffline(context, archiveId)) offlineDir(context, archiveId) else File(root(context), archiveId.toString())

    private fun cacheDir(context: Context, archiveId: Long) = File(root(context), archiveId.toString())
    private fun offlineDir(context: Context, archiveId: Long) = File(context.filesDir, "offline/$archiveId")

    /**
     * 글 원본 지우기. [keepOffline] 이면 폰에 받아 둔 책은 그대로 둠 (뷰어 임시 저장소를 0MB 로 했을 때 등).
     * 보관함에서 글을 지우는 경우엔 받아 둔 것도 지우고 목록에서 뺌.
     */
    fun delete(context: Context, archiveId: Long, keepOffline: Boolean = false) {
        if (keepOffline && isOffline(context, archiveId)) return
        setOffline(context, listOf(archiveId), false, move = false)
        cacheDir(context, archiveId).deleteRecursively()
        offlineDir(context, archiveId).deleteRecursively()
    }

    // ---- 폰에 받아 두기 (인터넷 없이 고화질로 보기). filesDir/offline.txt = 책 ID 한 줄씩 ----
    private val offlineLock = Any()
    @Volatile private var offline: Set<Long>? = null

    private fun offlineList(context: Context) = File(context.filesDir, "offline.txt")

    fun offlineIds(context: Context): Set<Long> = offline ?: synchronized(offlineLock) {
        offline ?: offlineList(context).takeIf { it.isFile }?.readLines().orEmpty()
            .mapNotNull { it.trim().toLongOrNull() }.toSet().also { offline = it }
    }

    fun isOffline(context: Context, archiveId: Long) = archiveId in offlineIds(context)

    /** 받아 두기 켜기/끄기. 이미 임시 저장소에 받은 쪽은 옮겨서 다시 안 받음 (끌 때는 임시 저장소로 돌려놓음) */
    fun setOffline(context: Context, ids: Collection<Long>, on: Boolean, move: Boolean = true) = synchronized(offlineLock) {
        val cur = offlineIds(context)
        val next = if (on) cur + ids else cur - ids.toSet()
        if (next == cur) return@synchronized
        for (id in ids) {
            if (on == (id in cur)) continue
            val from = if (on) cacheDir(context, id) else offlineDir(context, id)
            val to = if (on) offlineDir(context, id) else cacheDir(context, id)
            if (move && from.isDirectory) {
                to.parentFile?.mkdirs()
                if (to.exists()) to.deleteRecursively()
                if (!from.renameTo(to)) { from.copyRecursively(to, overwrite = true); from.deleteRecursively() }
            }
        }
        offlineList(context).writeText(next.joinToString("\n"))
        offline = next
    }

    /** 받아 둔 책들이 차지하는 크기 */
    fun offlineBytes(context: Context): Long =
        File(context.filesDir, "offline").walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** 이 글을 방금 봤다고 기록 (오래 안 본 글부터 지울 때 사용) */
    fun touch(context: Context, archiveId: Long) {
        val d = dir(context, archiveId)
        d.mkdirs()
        File(d, TOUCH).writeText(System.currentTimeMillis().toString())
    }

    /**
     * 용량(limitMb)을 넘으면 오래 안 본 글부터 삭제. 받다 만 .part 파일도 정리.
     * keep 은 지금 열려 있는 글.
     */
    fun trim(context: Context, limitMb: Int, keep: Set<Long> = emptySet()) {
        val dirs = root(context).listFiles()?.filter { it.isDirectory } ?: return
        val entries = dirs.mapNotNull { d ->
            val id = d.name.toLongOrNull() ?: run { d.deleteRecursively(); return@mapNotNull null }
            if (id !in keep) d.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
            val last = File(d, TOUCH).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: d.lastModified()
            ViewerLogic.CacheEntry(id, d.walkBottomUp().filter { it.isFile }.sumOf { it.length() }, last)
        }
        for (id in ViewerLogic.evict(entries, limitMb * DriveQuota.MB, keep)) delete(context, id)
    }
}
