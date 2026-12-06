package io.github.arcadownloader.save

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 보관함용 작은 썸네일 (긴 변 300px, webp) — 네트워크 없이 빠르게 보이게 앱 내부에 저장 */
object Thumbnails {
    const val SIZE = 300

    /** filesDir/thumbs/<글ID>/ */
    fun dir(context: Context, postId: Long) = File(context.filesDir, "thumbs/$postId")

    /** 썸네일 만들기. 실패하면 null (썸네일 없이도 저장은 계속) */
    suspend fun create(context: Context, source: File, dest: File): File? {
        if (dest.isFile && dest.length() > 0) return dest
        val request = ImageRequest.Builder(context)
            .data(source)
            .size(SIZE)
            .scale(Scale.FIT)
            .allowHardware(false)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val bmp = result.drawable.toBitmap()
                dest.parentFile?.mkdirs()
                val tmp = File(dest.path + ".tmp")
                tmp.outputStream().use { out ->
                    @Suppress("DEPRECATION")
                    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                    bmp.compress(format, 80, out)
                }
                tmp.renameTo(dest)
                dest
            }.getOrNull()
        }
    }

    /** 원본 파일 이름 → 썸네일 파일 */
    fun fileFor(dir: File, name: String) = File(dir, "$name.webp")
}
