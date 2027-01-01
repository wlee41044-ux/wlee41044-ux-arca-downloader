package io.github.arcadownloader.viewer

import android.graphics.Bitmap
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import io.github.arcadownloader.core.AutoTypeset
import io.github.arcadownloader.core.MachineTranslate
import io.github.arcadownloader.core.MachineTranslate.Source
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import java.io.IOException

/** 글자 읽기: 일본어는 만화 전용 모델, 중국어·영어는 ML Kit. 언어를 모르면([fixed] = null) 첫 쪽들의 글자로 알아봄 */
class AutoReader(private val models: AutoModels, private val fixed: Source?, private val tess: AutoTess) : AutoCloseable {
    /** 가장 최근에 알아본 언어 (아직 모르면 null). 자동이면 쪽마다 새로 알아봄 — 표지만 일본어이고 본문은 태국어로 역식된 책도 있어서 */
    var source: Source? = fixed
        private set
    private val manga = mutableListOf<String>()
    private val chinese = mutableListOf<String>()
    private val latin = mutableListOf<String>()
    private val rus = mutableListOf<Pair<String, Int>>()
    private val tha = mutableListOf<Pair<String, Int>>()
    /** Tesseract 를 못 받았으면 러시아어·태국어 알아보기는 건너뜀 */
    private var tessOk = true
    /** 러시아어·태국어 알아보기를 못 한 까닭 (한 번 알림) */
    var tessError: String? = null
        private set
    /** 영어로 정했는데 읽은 글이 깨져 보임 → 원문 언어를 직접 고르라고 알림 */
    val doubtfulEnglish get() = source == Source.EN && MachineTranslate.garbledLatin(latin)
    private val opened = mutableMapOf<Source, TextRecognizer>()

    private fun client(s: Source) = opened.getOrPut(if (s == Source.ZH) Source.ZH else Source.JA) {
        TextRecognition.getClient(if (s == Source.ZH) ChineseTextRecognizerOptions.Builder().build() else JapaneseTextRecognizerOptions.Builder().build())
    }

    /** 이 쪽을 읽을 언어. 자동이면 큰 글자 덩어리 몇 개를 세 가지 인식으로 읽어 보고 정함 */
    suspend fun languageOf(page: Bitmap, items: List<AutoTypeset.Item>): Source {
        fixed?.let { return it }
        manga.clear(); chinese.clear(); latin.clear(); rus.clear(); tha.clear()
        for (i in items.sortedByDescending { it.text.area }.take(5)) {
            val c = crop(page, i.text, 0.06f)
            try {
                manga += models.read(c).first
                chinese += mlkit(c, Source.ZH)
                latin += process(c, Source.EN)
                if (tessOk) try {
                    rus += tess.read(c, "rus")
                    tha += tess.read(c, "tha")
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("AutoReader", "Tesseract 못 씀", e); tessOk = false; tessError = e.message?.take(80) ?: e.javaClass.simpleName
                }
            } finally { if (c !== page) c.recycle() }
        }
        // 글자 덩어리가 너무 적은 쪽(효과음만 있는 쪽 등)은 앞 쪽 언어를 따름
        val letters = (chinese + latin).sumOf { t -> t.count(Char::isLetter) } + tha.sumOf { it.first.count(Char::isLetter) }
        if (manga.size < 2 || letters < 6) source?.let { return it }
        val guess = MachineTranslate.otherScript(latin, rus, tha, chinese) ?: MachineTranslate.decide(manga, chinese, latin)
        source = guess
        return guess
    }

    suspend fun read(page: Bitmap, text: AutoTypeset.Box, from: Source): String {
        suspend fun <T> cut(pad: Float, f: suspend (Bitmap) -> T): T { val c = crop(page, text, pad); try { return f(c) } finally { if (c !== page) c.recycle() } }
        if (from == Source.RU || from == Source.TH) return cut(0.06f) { tess.read(it, if (from == Source.RU) "rus" else "tha").first }
        if (from != Source.JA) return cut(0.06f) { mlkit(it, from) }
        // 확신이 낮으면 여백을 달리해 다시 읽고 가장 확실한 것을 씀
        var best = cut(0.06f) { models.read(it) }
        for (pad in listOf(0.18f, 0f)) if (best.second < 0.75f || best.first.isBlank()) {
            val again = cut(pad) { models.read(it) }
            if (again.first.isNotBlank() && (best.first.isBlank() || again.second > best.second)) best = again
        }
        return best.first
    }

    private fun crop(page: Bitmap, t: AutoTypeset.Box, margin: Float): Bitmap {
        val pad = if (margin == 0f) 0f else maxOf(3f, minOf(t.w, t.h) * margin)
        val x = (t.l - pad).toInt().coerceIn(0, page.width - 1)
        val y = (t.t - pad).toInt().coerceIn(0, page.height - 1)
        return Bitmap.createBitmap(page, x, y, (t.w + 2 * pad).toInt().coerceIn(1, page.width - x), (t.h + 2 * pad).toInt().coerceIn(1, page.height - y))
    }

    /** ML Kit 은 세로쓰기에 약해서, 세로면 가로로 늘어놓은 것도 읽어 글자가 더 많이 나온 쪽을 씀 */
    private suspend fun mlkit(crop: Bitmap, s: Source): String {
        val plain = process(crop, s)
        if (s == Source.EN) return MachineTranslate.clean(plain.replace("-\n", ""))
        val px = IntArray(crop.width * crop.height)
        crop.getPixels(px, 0, crop.width, 0, 0, crop.width, crop.height)
        val flat = AutoTypeset.horizontal(AutoTypeset.Pixels(crop.width, crop.height, px))?.let { h ->
            val b = Bitmap.createBitmap(h.d, h.w, h.h, Bitmap.Config.ARGB_8888)
            try { process(b, s) } finally { b.recycle() }
        }
        fun letters(t: String) = t.count(Char::isLetter)
        val best = if (flat != null && letters(flat) >= letters(plain)) flat else plain
        // 중국어·일본어는 줄이 바뀌어도 붙여 씀
        return if (best.any { it in '\u3040'..'\u9FFF' }) best.replace(Regex("\\s+"), "") else MachineTranslate.clean(best)
    }

    private suspend fun process(src: Bitmap, s: Source): String {
        val k = (96f / minOf(src.width, src.height)).coerceIn(if (maxOf(src.width, src.height) < 700) 2f else 1f, 6f)
        val big = if (k > 1f) Bitmap.createScaledBitmap(src, (src.width * k).toInt(), (src.height * k).toInt(), true) else src
        try {
            val image = InputImage.fromBitmap(big, 0)
            // 처음 쓰는 언어는 Play 서비스가 모델을 받는 동안 잠깐 못 씀 → 기다렸다 다시
            repeat(24) {
                try { return client(s).process(image).await().text } catch (e: MlKitException) {
                    if (e.errorCode != MlKitException.UNAVAILABLE) throw e
                    delay(5000)
                }
            }
            throw IOException("${s.label} 글자 인식 모델을 아직 못 받았어요. 잠시 뒤 다시 해 주세요")
        } finally { if (big !== src) big.recycle() }
    }

    override fun close() { opened.values.forEach { it.close() }; tess.close() }
}
