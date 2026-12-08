package io.github.arcadownloader.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.FileNames
import io.github.arcadownloader.data.ArchivePost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * 한국어 없는 만화 찾기: 책마다 가운데쯤 쪽 3장을 폰 안 글자 인식(ML Kit, 무료·인터넷 없이)으로 읽어
 * 언어별 글자 수를 셈. 한국어가 1등이 아니면 번역할 책 → 한꺼번에 ZIP 만들기.
 * 결과는 filesDir/lang-scan4.json 에 남겨 다음엔 새 책만 검사.
 */
object LangScan {
    private const val TAG = "LangScan"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /**
     * 책 하나의 검사 결과: 믿을 만한 한글 / 가나·한자(일본어·중국어) / 로마자(영어) 글자 수.
     * [video] = 영상 글이라 뺌, [failed] = 검사 못 함(저장 안 함 → 다음에 다시).
     */
    data class Counts(val ko: Int = 0, val cjk: Int = 0, val latin: Int = 0, val video: Boolean = false, val failed: Boolean = false) {
        /** 번역할 책 = 한국어가 1등이 아닌 책 (글자가 거의 없으면 번역할 책으로 봄) */
        val needsTranslation: Boolean get() = !video && !failed && (ko + cjk + latin < 10 || ko < cjk || ko < latin)
        val koShare: Int get() = (ko + cjk + latin).let { if (it == 0) 0 else ko * 100 / it }
    }

    data class State(
        val done: Int = 0,
        val total: Int = 0,
        val current: String = "",
        val finished: Boolean = false,
        val results: Map<Long, Counts> = emptyMap(),
        /** 이번에 새로 검사한 책 */
        val scanned: Set<Long> = emptySet(),
    )

    val state = MutableStateFlow<State?>(null)
    private var job: Job? = null

    // v4: 언어별 글자 수를 그대로 저장 (기준이 바뀌어도 다시 검사하지 않게). 예전 판(한 숫자)은 버림
    private fun store(app: ArcaApp) = File(app.filesDir, "lang-scan4.json").also {
        for (old in listOf("lang-scan.json", "lang-scan2.json", "lang-scan3.json")) File(app.filesDir, old).delete()
    }

    fun saved(app: ArcaApp): Map<Long, Counts> = runCatching {
        (Json.parseToJsonElement(store(app).readText()) as JsonObject).mapNotNull { (k, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            fun n(key: String) = o[key]?.jsonPrimitive?.intOrNull ?: 0
            k.toLongOrNull()?.let { it to Counts(n("ko"), n("cjk"), n("latin"), video = n("video") == 1) }
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun save(app: ArcaApp, m: Map<Long, Counts>) {
        store(app).writeText(JsonObject(m.filterValues { !it.failed }.mapKeys { it.key.toString() }.mapValues { (_, c) ->
            JsonObject(mapOf("ko" to JsonPrimitive(c.ko), "cjk" to JsonPrimitive(c.cjk), "latin" to JsonPrimitive(c.latin), "video" to JsonPrimitive(if (c.video) 1 else 0)))
        }).toString())
    }

    /** 한 번 검사한 책([saved])과 [skip](번역했거나 하는 중인 책)은 빼고 새 책만 검사 */
    fun start(app: ArcaApp, books: List<ArchivePost>, skip: Set<Long> = emptySet()) {
        job?.cancel()
        job = scope.launch {
            val result = saved(app).toMutableMap()
            val todo = books.filter { it.id !in result && it.id !in skip }
            var st = State(total = todo.size, results = result.toMap())
            state.value = st
            val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            val japanese = TextRecognition.getClient(com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions.Builder().build())
            val work = File(app.cacheDir, "lang-scan").apply { mkdirs() }
            try {
                for ((i, post) in todo.withIndex()) {
                    st = st.copy(done = i, current = post.title); state.value = st
                    val n = try { scanBook(app, post, recognizer, japanese, work) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        Log.w(TAG, "검사 실패 ${post.id}", e); Counts(failed = true)
                    }
                    result[post.id] = n
                    if (!n.failed) save(app, result)
                    st = st.copy(done = i + 1, results = result.toMap(), scanned = st.scanned + post.id); state.value = st
                }
                state.value = st.copy(finished = true, current = "")
            } finally {
                recognizer.close()
                japanese.close()
                work.deleteRecursively()
            }
        }
    }

    fun cancel() {
        job?.cancel()
        state.value = state.value?.copy(finished = true, current = "")
    }

    fun close() { if (state.value?.finished != false) state.value = null }

    private suspend fun scanBook(
        app: ArcaApp, post: ArchivePost, recognizer: com.google.mlkit.vision.text.TextRecognizer,
        japanese: com.google.mlkit.vision.text.TextRecognizer, work: File,
    ): Counts {
        val all = app.database.archiveDao().images(post.id).sortedBy { it.idx }
        // 영상 글(첫 파일이 영상 = 디스크 케이스, 또는 사진이 없음)은 검사하지 않음
        if (all.isEmpty() || FileNames.isVideo(all.first().fileName)) return Counts(video = true)
        val pages = all.filter { !FileNames.isVideo(it.fileName) }
        if (pages.isEmpty()) return Counts(video = true)
        // 표지·끝(번역 정보·광고)은 피하고 가운데쯤 3장
        val picks = listOf(0.3, 0.5, 0.7).map { (pages.size * it).toInt().coerceIn(0, pages.lastIndex) }.distinct()
        val fetch = PageFetch(app, post)
        val viewDir = ViewCache.dir(app, post.id)
        var hangul = 0
        var foreign = 0
        var latin = 0
        for (i in picks) {
            val img = pages[i]
            val own = File(viewDir, img.fileName).takeIf { it.isFile }
            val file = own ?: File(work, img.fileName).takeIf { it.isFile } ?: fetch.get(img, work)
            try {
                val bmp = load(file) ?: continue
                try {
                    val input = InputImage.fromBitmap(bmp, 0)
                    val ko = recognizer.process(input).await()
                    hangul += koreanScore(ko)
                    latin += latinScore(ko)
                    // 일본어·중국어 글자(가나·한자)를 일본어 인식으로 셈. 한국어 인식은 이런 글자를 엉뚱한 한글로 읽기도 함
                    foreign += japanese.process(input).await().text.count { isKanaOrHan(it) }
                } finally { bmp.recycle() }
            } finally {
                if (own == null) file.delete()
            }
            if (hangul >= 40 && hangul > (foreign + latin) * 4) break // 확실히 한국어
        }
        work.listFiles()?.forEach { it.deleteRecursively() }
        return Counts(hangul, foreign, latin)
    }

    /** 영어 등 로마자 (영어 만화). 확신도 0.7 이상 줄에서 2글자 이상 낱말만 */
    private fun latinScore(t: com.google.mlkit.vision.text.Text): Int {
        var n = 0
        for (block in t.textBlocks) for (line in block.lines) {
            if (line.confidence < 0.7f) continue
            n += line.elements.sumOf { e -> e.text.count { it in 'a'..'z' || it in 'A'..'Z' }.takeIf { it >= 2 } ?: 0 }
        }
        return n
    }

    private fun isHangul(c: Char) = c in '\uAC00'..'\uD7A3'
    private fun isKanaOrHan(c: Char) = c in '\u3040'..'\u30FF' || c in '\u4E00'..'\u9FFF'

    /**
     * 한국어 인식 결과 중 믿을 만한 한글만 셈: 줄의 확신도 0.7 이상, 한글이 2글자 넘게 이어진 낱말,
     * 줄 글자의 절반 이상이 한글 (그림 선·일본어를 한글로 잘못 읽은 조각 빼기)
     */
    private fun koreanScore(t: com.google.mlkit.vision.text.Text): Int {
        var n = 0
        for (block in t.textBlocks) for (line in block.lines) {
            if (line.confidence < 0.7f) continue
            val s = line.text.filter { !it.isWhitespace() }
            if (s.isEmpty()) continue
            val h = s.count(::isHangul)
            if (h * 2 < s.length) continue
            n += line.elements.filter { e -> e.text.count(::isHangul) >= 2 }.sumOf { e -> e.text.count(::isHangul) }
        }
        return n
    }

    /** 글자 인식용: 너비 1400px 이하, 긴 웹툰은 가운데 부분만 */
    private fun load(file: File): Bitmap? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, b)
        val w = b.outWidth
        val h = b.outHeight
        if (w <= 0 || h <= 0) return null
        var sample = 1
        while (w / (sample * 2) >= 1400) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val maxH = w * 3
        if (h > maxH) {
            @Suppress("DEPRECATION")
            val dec = runCatching { if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(file.path) else BitmapRegionDecoder.newInstance(file.path, false) }.getOrNull()
            if (dec != null) try {
                val top = (h - maxH) / 2
                return dec.decodeRegion(Rect(0, top, w, top + maxH), opts)
            } finally { dec.recycle() }
        }
        return BitmapFactory.decodeFile(file.path, opts)
    }
}
