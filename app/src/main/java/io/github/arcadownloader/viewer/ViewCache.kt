package io.github.arcadownloader.viewer

import android.content.Context
import io.github.arcadownloader.core.DriveQuota
import io.github.arcadownloader.core.ViewerLogic
import java.io.File

/** 뷰어용 원본 임시 저장소: cacheDir/view/<보관함 글 ID>/ (갤러리/다운로드 폴더에는 절대 저장하지 않음) */
object ViewCache {
    private const val TOUCH = ".last"

    fun root(context: Context) = File(context.cacheDir, "view")
    fun dir(context: Context, archiveId: Long) = File(root(context), archiveId.toString())

    fun delete(context: Context, archiveId: Long) {
        dir(context, archiveId).deleteRecursively()
    }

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
