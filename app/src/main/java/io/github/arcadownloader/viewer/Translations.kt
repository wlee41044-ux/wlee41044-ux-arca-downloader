package io.github.arcadownloader.viewer

import android.content.Context
import java.io.File

/** 번역본(다른 AI 앱에서 번역해 가져와 적용한 쪽 그림): filesDir/translations/a<글>/<쪽ID>.jpg */
object Translations {
    fun dir(context: Context, archiveId: Long) = File(context.filesDir, "translations/a$archiveId")

    fun rendered(context: Context, archiveId: Long, imageId: Long): File? =
        File(dir(context, archiveId), "$imageId.jpg").takeIf { it.isFile }

    fun clear(context: Context, archiveId: Long) = dir(context, archiveId).deleteRecursively()

    /** 책마다 번역본이 있는 쪽 수 */
    fun counts(context: Context): Map<Long, Int> =
        File(context.filesDir, "translations").listFiles()?.mapNotNull { d ->
            d.name.removePrefix("a").toLongOrNull()?.let { id ->
                id to (d.list()?.count { n -> n.endsWith(".jpg") && n.removeSuffix(".jpg").all(Char::isDigit) } ?: 0)
            }
        }?.toMap().orEmpty()
}
