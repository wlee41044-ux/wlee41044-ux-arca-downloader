package io.github.arcadownloader.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.Bubble
import io.github.arcadownloader.core.MangaTranslate
import io.github.arcadownloader.core.TrProvider
import io.github.arcadownloader.core.TrContext
import android.os.Build
import kotlinx.coroutines.CancellationException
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

/** 서버가 바쁨·닿지 않음 (다른 AI 로 넘김) */
class TranslateBusy(message: String) : IOException(message)

/** 역식 결과: 원본 그림 크기(비율 계산용) + 말풍선 */
data class PageTranslation(val width: Int, val height: Int, val bubbles: List<Bubble>)

/** 번역 칸에 보여 줄 기록 (filesDir/translations/a<글>/log.txt, 최근 60줄). 키·주소 같은 값은 절대 안 적음 */
object TranslateLog {
    private fun file(context: Context, archiveId: Long) = File(context.filesDir, "translations/a$archiveId/log.txt")

    @Synchronized
    fun add(context: Context, archiveId: Long, line: String) {
        val f = file(context, archiveId)
        f.parentFile?.mkdirs()
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.KOREA).format(java.util.Date())
        val lines = (if (f.isFile) f.readLines() else emptyList()) + "$time  $line"
        f.writeText(lines.takeLast(60).joinToString("\n"))
    }

    fun read(context: Context, archiveId: Long): List<String> =
        file(context, archiveId).takeIf { it.isFile }?.readLines().orEmpty()
}

/**
 * 만화 역식: 쪽 그림을 줄여(긴 변 1280px JPEG) AI 에 보내고, 결과는 filesDir/translations/a<글>/<쪽ID>.json 에 저장해 다시 안 보냄.
 * AI 는 설정에서 키를 넣은 것들 (Gemini · Mistral · OpenRouter · 내 PC). 먼저 쓸 AI 가 바쁘거나(5xx·시간 초과) 한도(429)면
 * 키가 있는 다음 AI 로 넘김. 한 번에 하나씩만. 키는 로그·오류 문구에 넣지 않음 (헤더로만).
 */
object PageTranslator {
    private val lock = Mutex()

    private fun cacheFile(context: Context, archiveId: Long, imageId: Long) =
        File(context.filesDir, "translations/a$archiveId/$imageId.json")

    fun cached(context: Context, archiveId: Long, imageId: Long): PageTranslation? =
        cacheFile(context, archiveId, imageId).takeIf { it.isFile }?.readText()
            ?.let(MangaTranslate::fromCache)?.let { (w, h, b) -> PageTranslation(w, h, b) }

    fun clear(context: Context, archiveId: Long) = File(context.filesDir, "translations/a$archiveId").deleteRecursively()

    /** 쓸 순서: 먼저 쓸 AI, 그다음 키가 있는 나머지 */
    private suspend fun order(app: ArcaApp): List<TrProvider> {
        val have = app.settings.trWithKeys.first()
        val first = app.settings.trFirst.first()
        return (listOf(first) + TrProvider.entries).distinct().filter { it in have }
    }

    /** 식자한 그림 (번역본으로 볼 때 원본 대신 보여 줌) */
    fun rendered(context: Context, archiveId: Long, imageId: Long): File? =
        File(context.filesDir, "translations/a$archiveId/$imageId.jpg").takeIf { it.isFile }

    private fun namesFile(context: Context, archiveId: Long) = File(context.filesDir, "translations/a$archiveId/names.json")

    /** 책마다 모은 이름 표기 (원문 → 한국어). 쪽마다 같은 이름을 같게 쓰려고 */
    private fun loadNames(context: Context, archiveId: Long): Map<String, String> = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(namesFile(context, archiveId).readText()) as kotlinx.serialization.json.JsonObject
        o.mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
    }.getOrDefault(emptyMap())

    private fun saveNames(context: Context, archiveId: Long, names: Map<String, String>) {
        val f = namesFile(context, archiveId)
        f.parentFile?.mkdirs()
        f.writeText(kotlinx.serialization.json.JsonObject(names.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString())
    }

    /**
     * 한 쪽 역식 + 식자. [ctx] = 책 제목·앞 쪽 대사(이름 표기는 여기서 붙임).
     * [onNote] 로 "Gemini 바빠서 Mistral 로" 같은 기록을, [onWaiting] 으로 지금 기다리는 AI 이름을 알림.
     */
    suspend fun translate(
        app: ArcaApp, archiveId: Long, imageId: Long, file: File, ctx: TrContext = TrContext(),
        onNote: (String) -> Unit = {}, onWaiting: (String) -> Unit = {},
    ): PageTranslation = lock.withLock {
        withContext(Dispatchers.IO) { cached(app, archiveId, imageId) }?.let { return@withLock it }
        val providers = order(app)
        if (providers.isEmpty()) throw TranslateKeyError("설정 → 만화 역식에서 AI 키를 넣어 주세요")
        withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) throw IOException("그림을 읽을 수 없어요")
            val tiles = MangaTranslate.tiles(w, h)
            val names = loadNames(app, archiveId).toMutableMap()
            val all = mutableListOf<Bubble>()
            for ((ti, tile) in tiles.withIndex()) {
                val jpeg = crop(file, w, tile)
                val b64 = android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)
                val prompt = MangaTranslate.prompt(ctx.copy(names = names, previous = ctx.previous + all, part = ti, parts = tiles.size))
                val (bubbles, found) = ask(app, providers, b64, prompt, if (tiles.size > 1) "${ti + 1}/${tiles.size}조각 " else "", onNote, onWaiting)
                for ((k, v) in found) if (k !in names) names[k] = v
                all += if (tiles.size > 1) bubbles.mapNotNull { MangaTranslate.fromTile(it, tile, h) } else bubbles
            }
            if (names.isNotEmpty()) saveNames(app, archiveId, names.entries.toList().takeLast(200).associate { it.key to it.value })
            // 식자한 그림 먼저, 그다음 결과(결과가 있으면 다 된 쪽으로 봄)
            Typesetter.render(file, all, File(app.filesDir, "translations/a$archiveId/$imageId.jpg"))
            val out = cacheFile(app, archiveId, imageId)
            out.parentFile?.mkdirs()
            out.writeText(MangaTranslate.toCache(w, h, all))
            PageTranslation(w, h, all)
        }
    }

    /** AI 들에게 차례로 물어봄 (바쁘면 다음 AI) */
    private suspend fun ask(
        app: ArcaApp, providers: List<TrProvider>, b64: String, prompt: String, label: String,
        onNote: (String) -> Unit, onWaiting: (String) -> Unit,
    ): Pair<List<Bubble>, Map<String, String>> {
        val errors = mutableListOf<IOException>()
        for ((i, p) in providers.withIndex()) {
            onWaiting(short(p))
            try {
                val r = when (p) {
                    TrProvider.GEMINI -> gemini(app, b64, prompt, onNote)
                    TrProvider.MISTRAL -> openAi(app, p, MangaTranslate.MISTRAL_URL, app.settings.trKey(p), MangaTranslate.MISTRAL_MODEL, b64, prompt, true)
                    TrProvider.OPENROUTER -> openRouter(app, b64, prompt, onNote)
                    TrProvider.LOCAL -> local(app, b64, prompt)
                }
                if (i > 0) onNote("$label${short(p)}(으)로 역식했어요")
                return r
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                val err = when (e) {
                    is TranslateRateLimit, is TranslateKeyError, is TranslateBusy -> e
                    is java.net.SocketTimeoutException -> TranslateBusy("${short(p)} 응답이 너무 늦어요")
                    is java.net.ConnectException, is java.net.UnknownHostException, is java.net.NoRouteToHostException ->
                        TranslateBusy(if (p == TrProvider.LOCAL) "내 PC 에 닿지 않아요 (같은 와이파이·PC 켜짐·OLLAMA_HOST 확인)" else "${short(p)} 에 닿지 않아요")
                    else -> e
                }
                errors += err
                val next = providers.getOrNull(i + 1)
                if (next != null) onNote("$label${err.message} → ${short(next)}(으)로 넘겨요")
            }
        }
        val msg = errors.joinToString(" / ") { it.message ?: it.javaClass.simpleName }
        throw when {
            errors.all { it is TranslateKeyError } -> TranslateKeyError(msg)
            errors.any { it is TranslateRateLimit || it is TranslateBusy } -> TranslateRateLimit(msg)
            else -> IOException(msg)
        }
    }

    /** 조각(긴 웹툰은 위에서부터 잘라서)을 긴 변 1600px 이하 JPEG 로 */
    private fun crop(file: File, width: Int, tile: io.github.arcadownloader.core.Tile): ByteArray {
        val th = tile.end - tile.start
        var sample = 1
        while (maxOf(width, th) / (sample * 2) >= LONG_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        @Suppress("DEPRECATION")
        val bmp = (if (Build.VERSION.SDK_INT >= 31) android.graphics.BitmapRegionDecoder.newInstance(file.path)
            else android.graphics.BitmapRegionDecoder.newInstance(file.path, false))
            ?.let { dec -> try { dec.decodeRegion(android.graphics.Rect(0, tile.start, width, tile.end), opts) } finally { dec.recycle() } }
            ?: BitmapFactory.decodeFile(file.path, opts) // 영역 읽기를 못 하는 형식(GIF 등)은 통째로
            ?: throw IOException("그림을 읽을 수 없어요")
        val scale = LONG_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        sized.compress(Bitmap.CompressFormat.JPEG, 88, out)
        if (sized !== bmp) sized.recycle()
        bmp.recycle()
        return out.toByteArray()
    }

    private const val LONG_SIDE = 1600

    fun short(p: TrProvider) = when (p) {
        TrProvider.GEMINI -> "Gemini"
        TrProvider.MISTRAL -> "Mistral"
        TrProvider.OPENROUTER -> "OpenRouter"
        TrProvider.LOCAL -> "내 PC"
    }

    private fun client(app: ArcaApp, readSec: Long) = app.http.newBuilder().readTimeout(readSec, TimeUnit.SECONDS).build()

    private suspend fun gemini(app: ArcaApp, b64: String, prompt: String, onNote: (String) -> Unit): Pair<List<Bubble>, Map<String, String>> {
        val key = app.settings.trKey(TrProvider.GEMINI) ?: throw TranslateKeyError("Gemini 키 없음")
        var model = app.settings.geminiModel.first()
        var thinking = true
        var triedLite = false
        val client = client(app, 180)
        for (attempt in 0..3) {
            val body = MangaTranslate.requestBody(b64, "image/jpeg", thinking, prompt)
            val req = Request.Builder().url(MangaTranslate.url(model))
                .header("x-goog-api-key", key)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val (code, t) = client.newCall(req).await().use { r -> r.code to r.body?.string() }
            if (code in 200..299) return MangaTranslate.parseGeminiResult(t.orEmpty())
            // 생각 설정을 모르는 모델(예전 모델)이면 빼고 다시
            if (code == 400 && thinking && t?.contains("thinking", ignoreCase = true) == true) { thinking = false; continue }
            // 모델이 없어졌으면(구글이 옛 모델을 내림) 지금 쓸 수 있는 Flash 를 찾아 저장하고 한 번 더
            if (code == 404 && attempt < 3) {
                val found = findModel(client, key)
                if (found != null && found != model) {
                    model = found
                    app.settings.setGemini(null, found)
                    continue
                }
            }
            // 바쁘거나 한도면 가벼운 Flash-Lite 로 한 번 (한도가 따로라 될 때가 많음)
            if ((code == 429 || code in 500..599) && !triedLite && model != MangaTranslate.GEMINI_LITE) {
                triedLite = true
                onNote("Gemini ${if (code == 429) "한도" else "바쁨($code)"} → Flash-Lite 로 다시")
                model = MangaTranslate.GEMINI_LITE
                thinking = true
                continue
            }
            val msg = MangaTranslate.errorMessage(code, t)
            throw when {
                code == 429 -> TranslateRateLimit(msg)
                code in 500..599 -> TranslateBusy(msg)
                code == 401 || code == 403 || (code == 400 && msg.contains("키")) || code == 404 -> TranslateKeyError(msg)
                else -> IOException(msg)
            }
        }
        throw TranslateBusy("Gemini 응답 없음")
    }

    /** OpenAI 방식 (Mistral · OpenRouter · 내 PC). json 모드를 모르는 곳이면 빼고 한 번 더 */
    private suspend fun openAi(
        app: ArcaApp, p: TrProvider, url: String, key: String?, model: String, b64: String, prompt: String, jsonMode: Boolean,
        readSec: Long = 180,
    ): Pair<List<Bubble>, Map<String, String>> {
        if (p != TrProvider.LOCAL && key == null) throw TranslateKeyError("${short(p)} 키 없음")
        val client = client(app, readSec)
        var json = jsonMode
        for (attempt in 0..1) {
            val body = MangaTranslate.openAiBody(model, b64, "image/jpeg", json, prompt)
            val req = Request.Builder().url(url).apply {
                if (key != null && p != TrProvider.LOCAL) header("Authorization", "Bearer $key")
                if (p == TrProvider.OPENROUTER) header("X-Title", "Arca Downloader")
            }.post(body.toRequestBody("application/json".toMediaType())).build()
            val (code, t) = client.newCall(req).await().use { r -> r.code to r.body?.string() }
            if (code in 200..299) return MangaTranslate.parseOpenAiResult(t.orEmpty())
            if (code == 400 && json && t?.contains("response_format", ignoreCase = true) == true) { json = false; continue }
            val msg = MangaTranslate.openAiError(short(p), code, t)
            throw when {
                code == 429 || code == 402 -> TranslateRateLimit(msg)
                code in 500..599 -> TranslateBusy(msg)
                code == 401 || code == 403 || code == 404 -> TranslateKeyError(msg)
                else -> IOException(msg)
            }
        }
        throw IOException("${short(p)} 응답 없음")
    }

    private suspend fun openRouter(app: ArcaApp, b64: String, prompt: String, onNote: (String) -> Unit): Pair<List<Bubble>, Map<String, String>> {
        val key = app.settings.trKey(TrProvider.OPENROUTER) ?: throw TranslateKeyError("OpenRouter 키 없음")
        val model = app.settings.openRouterModel.first() ?: pickOpenRouter(app)?.also { onNote("OpenRouter 무료 모델: $it") }
            ?: throw TranslateKeyError("OpenRouter 에서 그림 읽는 무료 모델을 못 찾았어요")
        return try {
            openAi(app, TrProvider.OPENROUTER, MangaTranslate.OPENROUTER_URL, key, model, b64, prompt, true)
        } catch (e: TranslateKeyError) {
            // 무료 모델은 자주 바뀜 → 없어졌으면 다시 골라서 한 번 더
            val again = pickOpenRouter(app)?.takeIf { it != model } ?: throw e
            onNote("OpenRouter 모델 바꿈: $again")
            openAi(app, TrProvider.OPENROUTER, MangaTranslate.OPENROUTER_URL, key, again, b64, prompt, true)
        }
    }

    private suspend fun pickOpenRouter(app: ArcaApp): String? = runCatching {
        val req = Request.Builder().url(MangaTranslate.OPENROUTER_MODELS).build()
        app.http.newCall(req).await().use { r -> if (r.isSuccessful) MangaTranslate.pickOpenRouterModel(r.body?.string().orEmpty()) else null }
    }.getOrNull()?.also { app.settings.setOpenRouterModel(it) }

    private suspend fun local(app: ArcaApp, b64: String, prompt: String): Pair<List<Bubble>, Map<String, String>> {
        val url = app.settings.trKey(TrProvider.LOCAL)?.let(MangaTranslate::localUrl) ?: throw TranslateKeyError("내 PC 주소 없음")
        // PC 에서 돌리는 모델은 느릴 수 있어 넉넉히 기다림. 키 없음
        return openAi(app, TrProvider.LOCAL, url, null, app.settings.localModel.first(), b64, prompt, false, readSec = 600)
    }

    /** 키로 쓸 수 있는 모델 목록에서 역식용 Flash 고르기 */
    private suspend fun findModel(client: okhttp3.OkHttpClient, key: String): String? = runCatching {
        val req = Request.Builder().url(MangaTranslate.MODELS_URL).header("x-goog-api-key", key).build()
        client.newCall(req).await().use { r -> if (r.isSuccessful) MangaTranslate.pickModel(r.body?.string().orEmpty()) else null }
    }.getOrNull()

    /** 설정의 [자동으로 찾기] */
    suspend fun autoModel(app: ArcaApp): String? {
        val key = app.settings.trKey(TrProvider.GEMINI) ?: return null
        return withContext(Dispatchers.IO) { findModel(app.http, key) }?.also { app.settings.setGemini(null, it) }
    }
}
