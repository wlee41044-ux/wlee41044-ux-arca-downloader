package io.github.arcadownloader.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.Bubble
import io.github.arcadownloader.core.MangaTranslate
import io.github.arcadownloader.download.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 무료 사용량 초과 (잠시 뒤 다시) */
class TranslateRateLimit(message: String) : IOException(message)

/** 키·모델 문제 (다시 해도 안 됨) */
class TranslateKeyError(message: String) : IOException(message)

/** 역식 결과: 원본 그림 크기(비율 계산용) + 말풍선 */
data class PageTranslation(val width: Int, val height: Int, val bubbles: List<Bubble>)

/**
 * 만화 역식: 쪽 그림을 줄여(긴 변 1600px JPEG) Gemini 에 보내고, 결과는 filesDir/translations/a<글>/<쪽ID>.json 에 저장해 다시 안 보냄.
 * 무료 사용량(분당 몇 번)이 작아서 한 번에 하나씩만. API 키는 로그·오류 문구에 넣지 않음 (헤더 x-goog-api-key 로만).
 */
object PageTranslator {
    private val lock = Mutex()

    private fun cacheFile(context: Context, archiveId: Long, imageId: Long) =
        File(context.filesDir, "translations/a$archiveId/$imageId.json")

    fun cached(context: Context, archiveId: Long, imageId: Long): PageTranslation? =
        cacheFile(context, archiveId, imageId).takeIf { it.isFile }?.readText()
            ?.let(MangaTranslate::fromCache)?.let { (w, h, b) -> PageTranslation(w, h, b) }

    fun clear(context: Context, archiveId: Long) = File(context.filesDir, "translations/a$archiveId").deleteRecursively()

    suspend fun translate(app: ArcaApp, archiveId: Long, imageId: Long, file: File): PageTranslation = lock.withLock {
        withContext(Dispatchers.IO) { cached(app, archiveId, imageId) }?.let { return@withLock it }
        val key = app.settings.geminiKey() ?: throw TranslateKeyError("설정에서 Gemini API 키를 넣어 주세요")
        val model = app.settings.geminiModel.first()
        withContext(Dispatchers.IO) {
            val (w, h, jpeg) = shrink(file)
            val body = MangaTranslate.requestBody(android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP), "image/jpeg")
            val req = Request.Builder().url(MangaTranslate.url(model))
                .header("x-goog-api-key", key)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val client = app.http.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
            val text = client.newCall(req).await().use { r ->
                val t = r.body?.string()
                if (!r.isSuccessful) {
                    val msg = MangaTranslate.errorMessage(r.code, t)
                    throw when {
                        r.code == 429 -> TranslateRateLimit(msg)
                        r.code == 401 || r.code == 403 || (r.code == 400 && msg.contains("키")) || r.code == 404 -> TranslateKeyError(msg)
                        else -> IOException(msg)
                    }
                }
                t.orEmpty()
            }
            val bubbles = MangaTranslate.parse(text)
            val out = cacheFile(app, archiveId, imageId)
            out.parentFile?.mkdirs()
            out.writeText(MangaTranslate.toCache(w, h, bubbles))
            PageTranslation(w, h, bubbles)
        }
    }

    /** 원본 크기와, 긴 변 1600px 이하로 줄인 JPEG */
    private fun shrink(file: File): Triple<Int, Int, ByteArray> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) throw IOException("그림을 읽을 수 없어요")
        var sample = 1
        while (maxOf(w, h) / (sample * 2) >= 1600) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("그림을 읽을 수 없어요")
        val scale = 1600f / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        sized.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (sized !== bmp) sized.recycle()
        bmp.recycle()
        return Triple(w, h, out.toByteArray())
    }
}
