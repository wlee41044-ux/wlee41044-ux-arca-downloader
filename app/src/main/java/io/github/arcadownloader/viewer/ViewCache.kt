package io.github.arcadownloader.viewer

import android.content.Context
import java.io.File

/** 뷰어용 원본 임시 저장소: cacheDir/view/<보관함 글 ID>/ (갤러리/다운로드 폴더에는 절대 저장하지 않음) */
object ViewCache {
    fun root(context: Context) = File(context.cacheDir, "view")
    fun dir(context: Context, archiveId: Long) = File(root(context), archiveId.toString())

    fun delete(context: Context, archiveId: Long) {
        dir(context, archiveId).deleteRecursively()
    }
}
