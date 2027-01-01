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
class AutoReader(private val models: AutoModels, private val fixed: Source?) : AutoCloseable {
    /** 정해진 언어 (아직 모르면 null) */
    var source: Source? = fixed
        private set
    private val samples = mutableListOf<String>()
    private val opened = mutableMapOf<Source, TextRecognizer>()

    private fun client(s: Source) = opened.getOrPut(if (s == Source.ZH) Source.ZH else Source.JA) {
        TextRecognition.getClient(if (s == Source.ZH) ChineseTextRecognizerOptions.Builder().build() else JapaneseTextRecognizerOptions.Builder().build())
    }

    /** 이 쪽을 읽을 언어. 자동이면 큰 글자 덩어리 몇 개를 읽어 봄 */
    suspend fun languageOf(page: Bitmap, items: List<AutoTypeset.Item>): Source {
        source?.let { return it }
        for (i in items.sortedByDescending { it.text.area }.take(8)) {
            val c = crop(page, i.text)
            try { samples += mlkit(c, Source.JA) } finally { if (c !== page) c.recycle() }
        }
        return MachineTranslate.detect(samples)?.also { source = it } ?: Source.JA // 글자가 너무 적으면 다음 쪽에서 다시 봄
    }

    suspend fun read(page: Bitmap, text: AutoTypeset.Box, from: Source): String {
        val c = crop(page, text)
        try { return if (from == Source.JA) models.read(c) else mlkit(c, from) } finally { if (c !== page) c.recycle() }
    }

    private fun crop(page: Bitmap, t: AutoTypeset.Box): Bitmap {
        val pad = maxOf(3f, minOf(t.w, t.h) * 0.06f)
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

    override fun close() { opened.values.forEach { it.close() } }
}
