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
        if (io.github.arcadownloader.core.FileNames.isVideo(source.name)) return createVideo(source, dest)
        if (!io.github.arcadownloader.core.FileNames.isImage(source.name)) return null
        val request = ImageRequest.Builder(context)
            .data(source)
            .size(SIZE)
            .scale(Scale.FIT)
            .allowHardware(false)
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
        return write(result.drawable.toBitmap(), dest)
    }

    /** 영상: 볼 만한 장면 하나 (전체의 30% 쯤, 검은 화면이면 다른 곳) */
    private suspend fun createVideo(source: File, dest: File): File? = withContext(Dispatchers.IO) {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(source.absolutePath)
            val duration = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var pick: Bitmap? = null
            for (ms in io.github.arcadownloader.core.VideoThumb.candidates(duration)) {
                val frame = r.getFrameAtTime(ms * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                val scaled = scale(frame)
                if (pick == null) pick = scaled
                if (!io.github.arcadownloader.core.VideoThumb.isBlank(luma(scaled))) { pick = scaled; break }
            }
            pick?.let { write(it, dest) }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    private fun scale(b: Bitmap): Bitmap {
        val k = SIZE.toFloat() / maxOf(b.width, b.height)
        if (k >= 1f) return b
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
    }

    /** 평균 밝기 (가로세로 16칸만 봄) */
    private fun luma(b: Bitmap): Double {
        var sum = 0.0
        var n = 0
        for (yi in 0 until 16) for (xi in 0 until 16) {
            val c = b.getPixel(xi * (b.width - 1) / 15, yi * (b.height - 1) / 15)
            sum += 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
            n++
        }
        return sum / n
    }

    private suspend fun write(bmp: Bitmap, dest: File): File? {
        return withContext(Dispatchers.IO) {
            runCatching {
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
