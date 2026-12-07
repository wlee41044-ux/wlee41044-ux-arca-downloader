package io.github.arcadownloader.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 안경 모드(임시 역식): 그림 속 글자를 폰 안에서 읽고(ML Kit) 구글 번역 엔진으로 한국어로 바꿈.
 * 언어는 글자 덩어리마다 자동 감지 (일본어·중국어·영어 등이 섞여 있어도 됨). 결과는 메모리에만 (저장 안 함).
 */
class PageTranslator(private val scope: CoroutineScope) {
    /** 글자 덩어리: 그림 비율(0~1) 위치 + 번역문 */
    data class Block(val l: Float, val t: Float, val r: Float, val b: Float, val text: String, val vertical: Boolean)

    sealed interface State {
        data class Working(val message: String) : State
        /** [aspect] = 그림 가로/세로 */
        data class Done(val aspect: Float, val blocks: List<Block>) : State
        data class Failed(val message: String) : State
    }

    /** 파일 경로 → 상태 */
    val states = mutableStateMapOf<String, State>()

    private val ja = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    private val zh = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    private val langId = LanguageIdentification.getClient()
    private val translators = mutableMapOf<String, Translator>()
    /** 한 번에 한 쪽씩 (메모리·모델 받기) */
    private val lock = Mutex()

    fun request(file: File) {
        val key = file.path
        if (states[key].let { it is State.Working || it is State.Done }) return
        states[key] = State.Working("글자 찾는 중")
        scope.launch {
            states[key] = try {
                lock.withLock { translate(file) { states[key] = State.Working(it) } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                states.remove(key)
                throw e
            } catch (e: Exception) {
                State.Failed("번역 실패: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun translate(file: File, progress: (String) -> Unit): State {
        val bmp = withContext(Dispatchers.IO) { decode(file) } ?: return State.Failed("그림을 못 읽었어요")
        val image = InputImage.fromBitmap(bmp, 0)
        var text = ja.process(image).await()
        val all = text.text
        val pageLang = identify(all)
        // 가나가 없고 중국어로 보이면 중국어 모델로 다시 읽음 (간체 등)
        if (all.none { it in '぀'..'ヿ' } && pageLang?.startsWith("zh") == true) text = zh.process(image).await()
        val out = mutableListOf<Block>()
        for (block in text.textBlocks) {
            val box = block.boundingBox ?: continue
            val src = joinLines(block)
            if (src.none { it.isLetter() }) continue
            val lang = identify(src) ?: pageLang ?: continue
            if (lang == "ko") continue
            val code = TranslateLanguage.fromLanguageTag(lang) ?: continue
            if (code == TranslateLanguage.KOREAN) continue
            val tr = translators.getOrPut(code) {
                Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(code).setTargetLanguage(TranslateLanguage.KOREAN).build())
            }
            progress("번역 데이터 확인 중 (처음엔 언어마다 약 30MB 받음)")
            tr.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            progress("번역 중")
            val ko = tr.translate(src).await()
            out += Block(
                box.left.toFloat() / bmp.width, box.top.toFloat() / bmp.height,
                box.right.toFloat() / bmp.width, box.bottom.toFloat() / bmp.height,
                ko, vertical = box.height() > box.width() * 1.6f,
            )
        }
        val aspect = bmp.width.toFloat() / bmp.height
        bmp.recycle()
        return State.Done(aspect, out)
    }

    /** 언어 코드 (모르면 null) */
    private suspend fun identify(s: String): String? {
        if (s.isBlank()) return null
        return langId.identifyLanguage(s).await().takeIf { it != "und" }
    }

    /** 줄을 이음: 한자·가나는 붙이고, 나머지는 띄어씀 */
    private fun joinLines(block: Text.TextBlock): String {
        val lines = block.lines.map { it.text.trim() }.filter { it.isNotEmpty() }
        val cjk = lines.joinToString("").count { it in '぀'..'ヿ' || it in '一'..'鿿' } > lines.joinToString("").length / 3
        return lines.joinToString(if (cjk) "" else " ")
    }

    /** 긴 변 2400px, 아주 긴 웹툰은 폭 1200px 까지 줄여 읽음 */
    private fun decode(file: File): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= 1200 && maxOf(o.outWidth, o.outHeight) / sample > 2400) sample *= 2
        while (o.outWidth.toLong() * o.outHeight / (sample.toLong() * sample) > 24_000_000L) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun close() {
        ja.close()
        zh.close()
        langId.close()
        translators.values.forEach { it.close() }
    }
}
