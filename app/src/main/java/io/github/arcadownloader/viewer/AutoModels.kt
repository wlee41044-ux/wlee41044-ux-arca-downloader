package io.github.arcadownloader.viewer

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.AutoTypeset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.coroutines.coroutineContext

/** 폰 안에서 도는 모델: 말풍선·글자 찾기(ascon-bubble)와 만화 글자 읽기(manga-ocr 2025). 둘 다 Apache-2.0. 처음 한 번 받아 둠 */
class AutoModels private constructor(private val detector: OrtSession, private val encoder: OrtSession, private val decoder: OrtSession, private val vocab: List<String>) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()

    /** 쪽에서 말풍선과 글자 자리 찾기 */
    fun detect(page: Bitmap): List<AutoTypeset.Box> {
        val found = mutableListOf<AutoTypeset.Box>()
        val input = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(input)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val px = IntArray(SIDE * SIDE)
        try {
            for (t in AutoTypeset.tiles(page.width, page.height)) {
                val scale = t.size / SIDE.toFloat()
                canvas.drawColor(Color.rgb(114, 114, 114))
                val src = Rect(t.x, t.y, minOf(page.width, t.x + t.size), minOf(page.height, t.y + t.size))
                val cut = Bitmap.createBitmap(page, src.left, src.top, src.width(), src.height())
                val small = shrink(cut, SIDE)
                if (small !== cut && cut !== page) cut.recycle()
                canvas.drawBitmap(small, null, RectF(0f, 0f, src.width() / scale, src.height() / scale), paint)
                if (small !== page) small.recycle()
                input.getPixels(px, 0, SIDE, 0, 0, SIDE, SIDE)
                val n = SIDE * SIDE
                val f = FloatArray(n * 3)
                for (i in 0 until n) { // BGR, 0~255
                    f[i] = Color.blue(px[i]).toFloat(); f[n + i] = Color.green(px[i]).toFloat(); f[2 * n + i] = Color.red(px[i]).toFloat()
                }
                OnnxTensor.createTensor(env, FloatBuffer.wrap(f), longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { x ->
                    detector.run(mapOf(detector.inputNames.first() to x)).use { r -> found += AutoTypeset.decode(floats(r), t, scale, page.width, page.height) }
                }
            }
        } finally { input.recycle() }
        val merged = AutoTypeset.merge(found)
        // 찾은 글자 상자가 말풍선 안 글자를 다 덮도록 넓힘 (세로줄 일부만 잡으면 나머지 원문이 남음)
        val grown = HashMap<AutoTypeset.Box, AutoTypeset.Box>()
        for (it in AutoTypeset.items(merged).filter { it.bubble != null }.groupBy { it.bubble!! }) {
            val b = it.key
            val c = AutoTypesetter.crop(page, b, maxOf(12f, maxOf(b.w, b.h) * 0.12f)) ?: continue
            val texts = it.value.map { i -> i.text }
            runCatching { AutoTypeset.cover(c.pixels, c.local(b), texts.map(c::local), page.width, c.edges).map(c::global) }
                .onSuccess { g -> texts.zip(g).forEach { (o, n) -> grown[o] = n } }
        }
        val boxes = merged.map { grown[it] ?: it }
        // 말풍선은 찾았는데 글자를 못 찾은 곳: 안쪽 먹 자리를 글자로 봄
        val extra = AutoTypeset.emptyBubbles(boxes).mapNotNull { b ->
            val c = AutoTypesetter.crop(page, b, maxOf(12f, maxOf(b.w, b.h) * 0.12f)) ?: return@mapNotNull null
            AutoTypeset.ink(c.pixels, c.local(b), page.width, c.edges)?.let(c::global)?.copy(cls = AutoTypeset.TEXT_IN_BUBBLE, score = 0.25f)
        }
        return boxes + extra
    }

    /** 글자 한 덩어리 읽기 (세로·가로 모두). 읽은 글자와 확신도(0~1) */
    fun read(crop: Bitmap): Pair<String, Float> {
        var logSum = 0.0
        var steps = 0
        val small = Bitmap.createScaledBitmap(crop, OCR, OCR, true)
        val n = OCR * OCR
        val px = IntArray(n)
        small.getPixels(px, 0, OCR, 0, 0, OCR, OCR)
        if (small !== crop) small.recycle()
        val f = FloatArray(n * 3)
        for (i in 0 until n) {
            val c = px[i]
            val v = (Color.red(c) * 0.299f + Color.green(c) * 0.587f + Color.blue(c) * 0.114f) / 127.5f - 1f
            f[i] = v; f[n + i] = v; f[2 * n + i] = v
        }
        val ids = mutableListOf(2L)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(f), longArrayOf(1, 3, OCR.toLong(), OCR.toLong())).use { x ->
            encoder.run(mapOf(encoder.inputNames.first() to x)).use { enc ->
                val hidden = enc[0] as OnnxTensor
                while (ids.size < 200) {
                    val next = OnnxTensor.createTensor(env, LongBuffer.wrap(ids.toLongArray()), longArrayOf(1, ids.size.toLong())).use { idt ->
                        decoder.run(mapOf("input_ids" to idt, "encoder_hidden_states" to hidden)).use { r ->
                            val l = floats(r)
                            val size = l.size / ids.size
                            AutoTypeset.nextToken(l, l.size - size, size, ids).also { logSum += kotlin.math.ln(AutoTypeset.probability(l, l.size - size, size, it).toDouble() + 1e-9); steps++ }
                        }
                    }
                    if (next == 3L) break
                    ids += next
                }
            }
        }
        return AutoTypeset.detokenize(ids, vocab) to (if (steps == 0) 0f else kotlin.math.exp(logSum / steps).toFloat())
    }

    private fun floats(r: OrtSession.Result): FloatArray {
        val b = (r[0] as OnnxTensor).floatBuffer
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    override fun close() { detector.close(); encoder.close(); decoder.close() }

    companion object {
        private const val SIDE = 448
        private const val OCR = 224
        const val DOWNLOAD_MB = 147

        private class Item(val name: String, val url: String, val min: Long)

        private val files = listOf(
            Item("bubble.onnx", "https://huggingface.co/drmzero/ascon-bubble/resolve/main/ascon-bubble-tiny-int8.onnx", 4_000_000),
            Item("vocab.txt", "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/vocab.txt", 10_000),
            Item("encoder.onnx", "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/encoder_model.onnx", 15_000_000),
            Item("decoder.onnx", "https://huggingface.co/l0wgear/manga-ocr-2025-onnx/resolve/main/decoder_model.onnx", 80_000_000),
        )

        private fun dir(app: ArcaApp) = File(app.filesDir, "auto-models")
        fun ready(app: ArcaApp) = files.all { File(dir(app), it.name).length() >= it.min }

        /** 없는 것만 받아서 엶 */
        suspend fun open(app: ArcaApp, onProgress: (String) -> Unit): AutoModels = withContext(Dispatchers.IO) {
            val d = dir(app).apply { mkdirs() }
            for (f in files) {
                val target = File(d, f.name)
                if (target.length() >= f.min) continue
                val part = File(d, f.name + ".part")
                app.http.newCall(okhttp3.Request.Builder().url(f.url).build()).execute().use { r ->
                    val body = r.body
                    if (!r.isSuccessful || body == null) throw IOException("글자 읽기 모델을 못 받았어요 (HTTP ${r.code})")
                    val total = body.contentLength()
                    var got = 0L
                    part.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(128 * 1024)
                            var shown = -1L
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                if (got shr 20 != shown) { shown = got shr 20; onProgress("처음 한 번 모델 받는 중… ${f.name} ${shown}MB" + if (total > 0) "/${total shr 20}MB" else "") }
                            }
                        }
                    }
                    if (got < f.min || (total > 0 && got != total)) { part.delete(); throw IOException("모델을 받다가 끊겼어요. 다시 해 주세요") }
                }
                if (!part.renameTo(target)) throw IOException("모델 저장 실패")
            }
            onProgress("모델 여는 중…")
            val env = OrtEnvironment.getEnvironment()
            fun session(name: String) = try {
                OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(4); env.createSession(File(d, name).path, o) }
            } catch (e: Exception) {
                // 파일이 깨졌으면 지워서 다음에 다시 받게
                File(d, name).delete()
                throw IOException("모델을 열지 못했어요. 다시 하면 새로 받아요 (${e.message?.take(80)})")
            }
            val opened = mutableListOf<OrtSession>()
            try {
                for (n in listOf("bubble.onnx", "encoder.onnx", "decoder.onnx")) opened += session(n)
                AutoModels(opened[0], opened[1], opened[2], File(d, "vocab.txt").readLines())
            } catch (e: Exception) {
                opened.forEach { runCatching { it.close() } }
                throw e
            }
        }

        /** 크게 줄일 때 글자가 뭉개지지 않게 절반씩 */
        private fun shrink(src: Bitmap, side: Int): Bitmap {
            var b = src
            while (maxOf(b.width, b.height) > side * 2) {
                val n = Bitmap.createScaledBitmap(b, maxOf(1, b.width / 2), maxOf(1, b.height / 2), true)
                if (b !== src) b.recycle()
                b = n
            }
            return b
        }
    }
}
