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
        var model = app.settings.geminiModel.first()
        withContext(Dispatchers.IO) {
            val (w, h, jpeg) = shrink(file)
            val b64 = android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)
            var thinking = true
            val client = app.http.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
            var text: String? = null
            for (attempt in 0..2) {
                val body = MangaTranslate.requestBody(b64, "image/jpeg", thinking)
                val req = Request.Builder().url(MangaTranslate.url(model))
                    .header("x-goog-api-key", key)
                    .post(body.toRequestBody("application/json".toMediaType()))
                    .build()
                val (code, t) = client.newCall(req).await().use { r -> r.code to r.body?.string() }
                if (code in 200..299) { text = t.orEmpty(); break }
                // 생각 설정을 모르는 모델(예전 모델)이면 빼고 다시
                if (code == 400 && thinking && t?.contains("thinking", ignoreCase = true) == true) { thinking = false; continue }
                // 모델이 없어졌으면(구글이 옛 모델을 내림) 지금 쓸 수 있는 Flash 를 찾아 저장하고 한 번 더
                if (code == 404 && attempt < 2) {
                    val found = findModel(client, key)
                    if (found != null && found != model) {
                        model = found
                        app.settings.setGemini(null, found)
                        continue
                    }
                }
                val msg = MangaTranslate.errorMessage(code, t)
                throw when {
                    code == 429 -> TranslateRateLimit(msg)
                    code == 401 || code == 403 || (code == 400 && msg.contains("키")) || code == 404 -> TranslateKeyError(msg)
                    else -> IOException(msg)
                }
            }
            val bubbles = MangaTranslate.parse(text ?: throw IOException("응답 없음"))
            val out = cacheFile(app, archiveId, imageId)
            out.parentFile?.mkdirs()
            out.writeText(MangaTranslate.toCache(w, h, bubbles))
            PageTranslation(w, h, bubbles)
        }
    }

    /** 키로 쓸 수 있는 모델 목록에서 역식용 Flash 고르기 */
    private suspend fun findModel(client: okhttp3.OkHttpClient, key: String): String? = runCatching {
        val req = Request.Builder().url(MangaTranslate.MODELS_URL).header("x-goog-api-key", key).build()
        client.newCall(req).await().use { r -> if (r.isSuccessful) MangaTranslate.pickModel(r.body?.string().orEmpty()) else null }
    }.getOrNull()

    /** 설정의 [자동으로 찾기] */
    suspend fun autoModel(app: ArcaApp): String? {
        val key = app.settings.geminiKey() ?: return null
        return withContext(Dispatchers.IO) { findModel(app.http, key) }?.also { app.settings.setGemini(null, it) }
    }

    /** 원본 크기와, 긴 변 1600px 이하로 줄인 JPEG */
    private fun shrink(file: File): Triple<Int, Int, ByteArray> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) throw IOException("그림을 읽을 수 없어요")
        var sample = 1
        while (maxOf(w, h) / (sample * 2) >= 1280) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IOException("그림을 읽을 수 없어요")
        val scale = 1280f / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        sized.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (sized !== bmp) sized.recycle()
        bmp.recycle()
        return Triple(w, h, out.toByteArray())
    }
}
