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
import io.github.arcadownloader.core.PageReader
import io.github.arcadownloader.core.PageText
import io.github.arcadownloader.core.Picture
import io.github.arcadownloader.core.Script
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.security.MessageDigest

/** 모델을 못 받음: 쪽마다 헛돌거나 다른 언어로 잘못 읽지 않게 여기서 멈추고 알림 (다시 하면 이어서) */
class AutoModelError(message: String) : IOException(message)

/**
 * 폰 안에서 도는 모델 (모두 Apache-2.0): 말풍선 찾기(ascon-bubble), 글자 줄 찾기·줄 읽기(PP-OCR 계열).
 * 읽기 모델은 문자마다 따로라 **필요할 때 그것만** 받아 둠 (2~21MB). 무엇을 언제 읽을지는 core [PageReader].
 * 한 번에 한 쪽씩만 쓸 것 ([page] 에 지금 쪽을 넣음).
 */
class AutoModels(private val app: ArcaApp, /** 멈추기를 눌렀으면 예외를 던짐 */ private val check: () -> Unit, private val progress: (String) -> Unit) : PageReader.Engine, AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val dir = File(app.filesDir, "auto-models").apply { mkdirs() }
    /** 연 모델 (오래 안 쓴 것부터 닫음) */
    private val open = LinkedHashMap<Model, OrtSession>(8, 0.75f, true)

    var page: Bitmap? = null
    fun picture(b: Bitmap) = Picture(b.width, b.height) { x, y, w, h -> IntArray(w * h).also { b.getPixels(it, 0, w, x, y, w, h) } }

    init {
        // 예전 버전이 쓰던 것 정리 (manga-ocr 140MB, Tesseract 언어 파일)
        for (old in listOf("encoder.onnx", "decoder.onnx", "vocab.txt")) File(dir, old).delete()
        File(app.filesDir, "tess").deleteRecursively()
    }

    private fun session(m: Model): OrtSession = open[m] ?: run {
        val file = File(dir, m.file)
        if (file.length() != m.size) download(m, file)
        while (open.size >= 5) open.entries.iterator().let { it.next().value.close(); it.remove() }
        val s = try {
            OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(4); env.createSession(file.path, o) }
        } catch (e: Exception) {
            // 파일이 깨졌으면 지워서 다음에 다시 받게
            file.delete()
            throw AutoModelError("모델을 열지 못했어요. 다시 하면 새로 받아요 (${e.message?.take(80)})")
        }
        open[m] = s
        s
    }

    /** 끊기면 이어 받고, 다 받으면 내용이 맞는지(SHA-256) 확인 */
    private fun download(m: Model, target: File) {
        val part = File(dir, m.file + ".part")
        var reason = ""
        for (attempt in 0..4) {
            if (attempt > 0) pause(listOf(2, 5, 12, 25)[attempt - 1])
            check()
            try {
                if (part.length() > m.size) part.delete()
                val have = part.length()
                if (have < m.size) {
                    val req = okhttp3.Request.Builder().url("https://huggingface.co/${m.url}").apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                    app.http.newCall(req).execute().use { r ->
                        val body = r.body
                        if (!r.isSuccessful || body == null) throw IOException("HTTP ${r.code}")
                        val append = r.code == 206
                        var got = if (append) have else 0L
                        java.io.FileOutputStream(part, append).use { out ->
                            body.byteStream().use { input ->
                                val buf = ByteArray(128 * 1024)
                                var shown = -1L
                                while (true) {
                                    check()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                    got += n
                                    if (got shr 20 != shown) { shown = got shr 20; progress("${m.label} 받는 중 (처음 한 번)… $shown/${(m.size shr 20) + 1}MB") }
                                }
                            }
                        }
                    }
                }
                if (part.length() < m.size) throw IOException("받다가 끊겼어요")
                if (sha(part) != m.sha) { part.delete(); throw IOException("받은 파일이 깨졌어요") }
                if (!part.renameTo(target)) throw IOException("저장 실패")
                return
            } catch (e: IOException) { reason = e.message ?: e.javaClass.simpleName }
        }
        throw AutoModelError("${m.label}을 못 받았어요. 인터넷을 확인하고 다시 해 주세요 ($reason)")
    }

    private fun pause(sec: Int) = repeat(sec * 5) { check(); Thread.sleep(200) }

    private fun sha(f: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(1 shl 16); while (true) { val n = i.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    private fun run(m: Model, data: FloatArray, w: Int, h: Int): FloatArray {
        val s = session(m)
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, h.toLong(), w.toLong())).use { x ->
            s.run(mapOf(s.inputNames.first() to x)).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } }
        }
    }

    /** 가린 곳([hole]=1)을 둘레 그림에 맞춰 채움 (워터마크 지우기). RGB 0~1, 3×512×512 */
    fun fill(rgb: FloatArray, hole: FloatArray): FloatArray {
        check()
        val s = session(Model.FILL)
        val side = io.github.arcadownloader.core.Watermark.SIDE.toLong()
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(rgb + hole), longArrayOf(1, 4, side, side)).use { x ->
            s.run(mapOf(s.inputNames.first() to x)).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also { b.get(it) } } }
        }
    }

    override fun lines(x: PageText.Input) = run(Model.LINES, x.data, x.w, x.h)
    override fun read(script: Script, x: PageText.Input) = run(Model.entries.first { it.script == script }, x.data, x.w, x.h)

    /** 쪽에서 말풍선과 글자로 보이는 자리 찾기 */
    override fun boxes(p: Picture): List<AutoTypeset.Box> {
        val page = page ?: error("쪽이 없음")
        val found = mutableListOf<AutoTypeset.Box>()
        val input = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(input)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val px = IntArray(SIDE * SIDE)
        try {
            for (t in AutoTypeset.tiles(page.width, page.height)) {
                check()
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
                found += AutoTypeset.decode(run(Model.BUBBLE, f, SIDE, SIDE), t, scale, page.width, page.height)
            }
        } finally { input.recycle() }
        return AutoTypeset.merge(found)
    }

    override fun close() { open.values.forEach { runCatching { it.close() } }; open.clear() }

    /** 내용이 바뀌지 않게 저장소의 그 판(커밋)으로 고정. [url] 은 huggingface.co 뒤 */
    private enum class Model(val file: String, val label: String, val url: String, val size: Long, val sha: String, val script: Script? = null) {
        BUBBLE("bubble.onnx", "말풍선 찾기 모델", "drmzero/ascon-bubble/resolve/ea8c5749e09d744c1ef77ab0dfe9c6e275db2dab/ascon-bubble-tiny-int8.onnx", 5591095, "50801cf1f07cb3bdb72ef5cef946f7107004d1cddf099c3b08902e95f4038d64"),
        FILL("fill.onnx", "워터마크 지우기 모델", "Liiesl/lama-manga-onnx-quant/resolve/51d07e18caf9b1258585d3706fec8986ccbb8cfb/lama-manga_int8.onnx", 59809275, "502ce98fbd8d030501040d4505daea0616003266f4eb82b1d27fd4fca5b55f4a"),
        LINES("lines.onnx", "글자 줄 찾기 모델", "Kellenok/PP-OCRv6_manga/resolve/d65838996a00ef6b1c73ca3a700d7a8c5fbbef8a/det/manga_det.onnx", 1816958, "97c434ae8deaad83513fb132b605d5085a3af8ffac2cb15e2aa096815c206172"),
        CJK("rec-cjk.onnx", "일본어·중국어 읽기 모델", "Kellenok/PP-OCRv6_manga/resolve/d65838996a00ef6b1c73ca3a700d7a8c5fbbef8a/rec/manga_rec.onnx", 21334702, "5288bd221a9a047c6b7d1ff56bb98de8c875fb613df98ebe8754946448bda540", Script.CJK),
        LATIN("rec-latin.onnx", "영어·유럽어 읽기 모델", paddle("latin", "89d3a50e2c27e2e7cceeab0e944c25c807d5db4f"), 8042023, "7888113072263cb471b93f66dd5e2ad70548dc526fa1ace760d0d973dd121498", Script.LATIN),
        CYRILLIC("rec-cyrillic.onnx", "러시아어 읽기 모델", "metrika-labs/PP-OCRv6_small_rec_cyrillic_onnx/resolve/38d4ce346f2308f392bda631ace4046ad977fb67/inference.onnx", 12520635, "2a65cb1e61be839195045783d6d85413374232cbaa7c9713a0c163c0ebf76e53", Script.CYRILLIC),
        THAI("rec-thai.onnx", "태국어 읽기 모델", paddle("th", "1d4adbbafb1034a2fd6618498575b81ea7b69f69"), 7891015, "27618be66018f8598ac0a526a593f9f1cebf794e7eded93428e8fb016e537f5f", Script.THAI),
        KOREAN("rec-korean.onnx", "한국어인지 확인하는 모델", paddle("korean", "5c6f574b8e2230adf4287b33e736d71b9fabd28e"), 13418787, "92f0b7785e64fc9090106a241cf4c1eb97472824558272751b88a2a4476d3a08", Script.KOREAN),
        ARABIC("rec-arabic.onnx", "아랍어 읽기 모델", paddle("arabic", "14aaedcd75825982689ecf5cd64ab33ee083215a"), 7998947, "799113ebf267fbe742deb99eb36e8d42c9ddc5291ceacf92add41b4d52a59110", Script.ARABIC),
        DEVANAGARI("rec-devanagari.onnx", "힌디어 읽기 모델", paddle("devanagari", "251aec19e36739540d35e2cc943f6aa7503b98e5"), 7912311, "cb789212ce96c69d3e74728ae4309d179281d68cb3945d0616b67cafab41c986", Script.DEVANAGARI),
        GREEK("rec-greek.onnx", "그리스어 읽기 모델", paddle("el", "8152b89d2ee0e1d4c92decab75fe75e5e3d836b6"), 7808735, "2acf17fcaea2bc81b878e311e6263b8885f48bb03796f75f9f30ed3242bbaa6d", Script.GREEK),
        TAMIL("rec-tamil.onnx", "타밀어 읽기 모델", paddle("ta", "0db89798af0d5218fad9ea7ace0557526e9077f1"), 7885691, "c6d2b682d2a0ea4cb1fccdba295976f93fd439964d16cdc666cadef531accbee", Script.TAMIL),
        TELUGU("rec-telugu.onnx", "텔루구어 읽기 모델", paddle("te", "f1197c83430241c58c64b0952b3a80366d04eeba"), 7898759, "8238bfc46d4cffe720ed6706e3842802467343497428693ff2bfb4e6b3caa36b", Script.TELUGU),
        VIETNAMESE("rec-vietnamese.onnx", "베트남어 읽기 모델", "solpbc/solstone-ocr-vietnamese/resolve/5b5b945073b4f271a42494ca7e25d48c91400418/recognizer.onnx", 2311722, "9b6f27f4e6ead1fa266c43dbb20a375dc02deb1870c2fc4e1dc570bb6eaee530", Script.VIETNAMESE)
    }

    companion object {
        private const val SIDE = 448
        /** 처음에 꼭 받는 것(말풍선·줄·일본어/중국어). 다른 언어는 나올 때 2~13MB 더 */
        const val DOWNLOAD_MB = 29
        private fun paddle(lang: String, sha: String) = "PaddlePaddle/${lang}_PP-OCRv5_mobile_rec_onnx/resolve/$sha/inference.onnx"

        fun ready(app: ArcaApp) = listOf(Model.BUBBLE, Model.LINES, Model.CJK).all { File(app.filesDir, "auto-models/${it.file}").length() == it.size }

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
