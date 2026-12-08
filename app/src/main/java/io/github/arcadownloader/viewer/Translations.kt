package io.github.arcadownloader.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * 번역본(다른 AI 앱에서 번역해 가져와 적용한 쪽 그림): filesDir/translations/a<글>/<쪽ID>.jpg
 * 번역본의 썸네일: <쪽ID>.t.jpg (표지·목록 썸네일도 번역본으로 보이게)
 */
object Translations {
    /** 앱 시작 때 정함 (Context 없이 썸네일을 찾으려고) */
    @Volatile private var root: File? = null

    /** 번역본을 적용·지울 때마다 늘어남 → 보관함 목록 썸네일 새로 고침 */
    val version = MutableStateFlow(0)

    fun init(context: Context) { root = File(context.filesDir, "translations") }

    fun dir(context: Context, archiveId: Long) = File(context.filesDir, "translations/a$archiveId")

    fun rendered(context: Context, archiveId: Long, imageId: Long): File? =
        File(dir(context, archiveId), "$imageId.jpg").takeIf { it.isFile }

    /** 번역본 썸네일 (없으면 null) */
    fun thumb(archiveId: Long, imageId: Long): File? =
        root?.let { File(it, "a$archiveId/$imageId.t.jpg") }?.takeIf { it.isFile }

    /** 적용한 번역본으로 썸네일 만들기 (긴 변 480px) */
    fun makeThumb(context: Context, archiveId: Long, imageId: Long) {
        val src = rendered(context, archiveId, imageId) ?: return
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, b)
        if (b.outWidth <= 0 || b.outHeight <= 0) return
        var sample = 1
        while (maxOf(b.outWidth, b.outHeight) / (sample * 2) >= 480) sample *= 2
        val bmp = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
        val scale = 480f / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        File(dir(context, archiveId), "$imageId.t.jpg").outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (sized !== bmp) sized.recycle()
        bmp.recycle()
    }

    fun clear(context: Context, archiveId: Long) {
        dir(context, archiveId).deleteRecursively()
        version.value++
    }

    /** 책마다 번역본이 있는 쪽 수 */
    fun counts(context: Context): Map<Long, Int> =
        File(context.filesDir, "translations").listFiles()?.mapNotNull { d ->
            d.name.removePrefix("a").toLongOrNull()?.let { id ->
                id to (d.list()?.count { n -> n.endsWith(".jpg") && n.removeSuffix(".jpg").all(Char::isDigit) } ?: 0)
            }
        }?.toMap().orEmpty()
}
