package io.github.arcadownloader.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * 번역본(다른 AI 앱에서 번역해 가져와 적용한 쪽 그림): filesDir/translations/a<글>/<쪽ID>.jpg
 * 자동 역식의 대사 기록(다시 식자용): <쪽ID>.auto (JSON)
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

    /** 책 나누기: 옮긴 쪽의 번역본·썸네일·원래 파일 기록을 새 책으로 */
    fun moveImages(context: Context, from: Long, to: Long, imageIds: Collection<Long>) {
        Cleaned.move(context, from, to, imageIds.toSet())
        val src = dir(context, from)
        if (!src.isDirectory) return
        val ids = imageIds.toSet()
        val dst = dir(context, to)
        for (id in ids) for (suffix in listOf(".jpg", ".t.jpg", ".auto")) {
            val f = File(src, "$id$suffix")
            if (f.isFile) { dst.mkdirs(); if (!f.renameTo(File(dst, f.name))) { f.copyTo(File(dst, f.name), true); f.delete() } }
        }
        val orig = File(src, "originals.txt")
        if (orig.isFile) {
            val (moved, kept) = orig.readLines().filter { it.isNotBlank() }.partition { it.substringBefore('\t').toLongOrNull() in ids }
            if (moved.isNotEmpty()) {
                dst.mkdirs()
                File(dst, "originals.txt").appendText(moved.joinToString("\n", postfix = "\n"))
                if (kept.isEmpty()) orig.delete() else orig.writeText(kept.joinToString("\n", postfix = "\n"))
            }
        }
        version.value++
    }

    fun clear(context: Context, archiveId: Long) {
        dir(context, archiveId).deleteRecursively()
        version.value++
    }

    // ---- 텔레그램으로 바꾼 쪽: 원본 대신 번역본을 텔레그램에 올려 그 쪽의 파일로 씀 (폰에는 썸네일만) ----
    // originals.txt 한 줄 = "<쪽ID>\t<원래 ref>\t<원래 크기>" ([번역 지우기] 때 되돌리기용)

    private fun originalsFile(context: Context, archiveId: Long) = File(dir(context, archiveId), "originals.txt")

    fun originals(context: Context, archiveId: Long): Map<Long, Pair<String, Long>> =
        originalsFile(context, archiveId).takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { l ->
            val p = l.split('\t')
            if (p.size < 3) null else (p[0].toLongOrNull() ?: return@mapNotNull null) to (p[1] to (p[2].toLongOrNull() ?: 0L))
        }.toMap()

    fun rememberOriginal(context: Context, archiveId: Long, imageId: Long, ref: String, size: Long) {
        if (imageId in originals(context, archiveId)) return
        dir(context, archiveId).mkdirs()
        originalsFile(context, archiveId).appendText("$imageId\t$ref\t$size\n")
    }

    /** 한 쪽만 원본으로: 번역본 그림·썸네일과 원래 파일 기록을 지움 (대사 기록 .auto 는 남겨 다시 식자할 수 있게) */
    fun clearPage(context: Context, archiveId: Long, imageId: Long) {
        for (suffix in listOf(".jpg", ".t.jpg")) File(dir(context, archiveId), "$imageId$suffix").delete()
        val f = originalsFile(context, archiveId)
        if (f.isFile) {
            val kept = f.readLines().filter { it.isNotBlank() && it.substringBefore('\t').toLongOrNull() != imageId }
            if (kept.isEmpty()) f.delete() else f.writeText(kept.joinToString("\n", postfix = "\n"))
        }
        version.value++
    }

    /** 폰에만 있는(아직 안 올린) 번역본 쪽 ID */
    fun localIds(context: Context, archiveId: Long): List<Long> =
        dir(context, archiveId).list()?.filter { it.endsWith(".jpg") && it.removeSuffix(".jpg").all(Char::isDigit) }
            ?.map { it.removeSuffix(".jpg").toLong() }.orEmpty()

    /** 책마다 번역본이 있는 쪽 수 (폰에 있는 것 + 텔레그램으로 바꾼 것) */
    fun counts(context: Context): Map<Long, Int> =
        File(context.filesDir, "translations").listFiles()?.mapNotNull { d ->
            d.name.removePrefix("a").toLongOrNull()?.let { id -> id to (localIds(context, id) + originals(context, id).keys).toSet().size }
        }?.toMap().orEmpty()
}
