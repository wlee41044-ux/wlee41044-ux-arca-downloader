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

    // v5: 말풍선 안 글자만 센 언어별 글자 수 (v4 는 쪽 전체를 세서 효과음·워터마크 때문에 틀림 → 버림)
    private fun store(app: ArcaApp) = File(app.filesDir, "lang-scan5.json").also {
        for (old in listOf("lang-scan.json", "lang-scan2.json", "lang-scan3.json", "lang-scan4.json")) File(app.filesDir, old).delete()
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
        // 표지·끝(번역 정보·광고)은 피하고 고르게 5장
        val picks = listOf(0.2, 0.35, 0.5, 0.65, 0.8).map { (pages.size * it).toInt().coerceIn(0, pages.lastIndex) }.distinct()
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
                val c = readPage(file, recognizer, japanese) ?: continue
                hangul += c.ko; foreign += c.cjk; latin += c.latin
            } finally {
                if (own == null) file.delete()
            }
            if (hangul >= 60 && hangul > (foreign + latin) * 4) break // 확실히 한국어
        }
        work.listFiles()?.forEach { it.deleteRecursively() }
        return Counts(hangul, foreign, latin)
    }

    /**
     * 한 쪽을 두 번 읽음 (확대·축소): ① 축소 = 읽을 부분 전체를 너비 1080px 로 (큰 글씨·효과음),
     * ② 확대 = 원본 해상도로 조각조각(작은 원본은 2배로 키움) (작은 대사·작은 글씨). 언어마다 더 많이 읽힌 쪽을 씀.
     */
    private suspend fun readPage(
        file: File, recognizer: com.google.mlkit.vision.text.TextRecognizer, japanese: com.google.mlkit.vision.text.TextRecognizer,
    ): Counts? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, b)
        val w = b.outWidth
        val h = b.outHeight
        if (w <= 0 || h <= 0) return null
        // 긴 웹툰은 가운데 부분(가로의 3배 높이)만
        val top = if (h > w * 3) (h - w * 3) / 2 else 0
        val area = Rect(0, top, w, minOf(h, top + w * 3))
        @Suppress("DEPRECATION")
        val dec = runCatching { if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(file.path) else BitmapRegionDecoder.newInstance(file.path, false) }.getOrNull()
        try {
            /** [edges] = 이 그림의 왼·위·오른·아래 가장자리가 쪽의 가장자리인지 (여백 글자 빼기용) */
            suspend fun read(bmp: Bitmap, edges: BooleanArray): Counts {
                try {
                    val input = InputImage.fromBitmap(bmp, 0)
                    val ko = recognizer.process(input).await()
                    val jpText = japanese.process(input).await()
                    // 말풍선 안 글자만 셈 (그림 위 효과음·간판·워터마크·쪽 번호는 뺌)
                    val bubble = { r: Rect? -> r != null && inBubble(bmp, r, edges) }
                    // 일본어·중국어 글자(가나·한자)는 일본어 인식으로 셈. 한국어 인식은 이런 글자를 엉뚱한 한글로 읽기도 함
                    val jp = jpText.textBlocks.filter { bubble(it.boundingBox) }.sumOf { b -> b.text.count { isKanaOrHan(it) } }
                    return Counts(koreanScore(ko, bubble), jp, latinScore(ko, bubble))
                } finally { bmp.recycle() }
            }
            fun region(r: Rect, sample: Int): Bitmap? =
                (dec?.decodeRegion(r, BitmapFactory.Options().apply { inSampleSize = sample }))
                    ?: BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.let { full ->
                        // 영역 읽기를 못 하는 형식(GIF 등): 통째로 읽어 잘라냄
                        val s = sample.toFloat()
                        val cut = Bitmap.createBitmap(full, (r.left / s).toInt(), (r.top / s).toInt(),
                            ((r.width() / s).toInt()).coerceAtMost(full.width - (r.left / s).toInt()).coerceAtLeast(1),
                            ((r.height() / s).toInt()).coerceAtMost(full.height - (r.top / s).toInt()).coerceAtLeast(1))
                        if (cut !== full) full.recycle()
                        cut
                    }
            fun scaled(bmp: Bitmap, factor: Float): Bitmap {
                if (factor in 0.95f..1.05f) return bmp
                val out = Bitmap.createScaledBitmap(bmp, (bmp.width * factor).toInt().coerceAtLeast(1), (bmp.height * factor).toInt().coerceAtLeast(1), true)
                if (out !== bmp) bmp.recycle()
                return out
            }
            // ① 축소: 전체를 너비 1080
            var sample = 1
            while (area.width() / (sample * 2) >= 1080) sample *= 2
            val small = region(area, sample)?.let { scaled(it, 1080f / it.width) }?.let { read(it, booleanArrayOf(true, area.top == 0, true, area.bottom == h)) } ?: Counts()
            // ② 확대: 원본 해상도 조각(약 900px, 10% 겹침). 원본이 작으면(너비 1200 미만) 2배로 키워 읽음
            val zoom = if (w < 1200) 2f else 1f
            val tile = 900
            val step = (tile * 0.9f).toInt()
            var big = Counts()
            var y = area.top
            while (y < area.bottom) {
                var x = 0
                while (x < w) {
                    val r = Rect(x, y, minOf(w, x + tile), minOf(area.bottom, y + tile))
                    if (r.width() > 40 && r.height() > 40) {
                        region(r, 1)?.let { scaled(it, zoom) }?.let { read(it, booleanArrayOf(r.left == 0, r.top == 0, r.right == w, r.bottom == h)) }?.let { c ->
                            big = Counts(big.ko + c.ko, big.cjk + c.cjk, big.latin + c.latin)
                        }
                    }
                    if (x + tile >= w) break
                    x += step
                }
                if (y + tile >= area.bottom) break
                y += step
            }
            return Counts(maxOf(small.ko, big.ko), maxOf(small.cjk, big.cjk), maxOf(small.latin, big.latin))
        } finally {
            dec?.recycle()
        }
    }

    /** 영어 등 로마자 (영어 만화). 확신도 0.7 이상 줄에서 2글자 이상 낱말만 */
    private fun latinScore(t: com.google.mlkit.vision.text.Text, bubble: (Rect?) -> Boolean): Int {
        var n = 0
        for (block in t.textBlocks.filter { bubble(it.boundingBox) }) for (line in block.lines) {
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
    private fun koreanScore(t: com.google.mlkit.vision.text.Text, bubble: (Rect?) -> Boolean): Int {
        var n = 0
        for (block in t.textBlocks.filter { bubble(it.boundingBox) }) for (line in block.lines) {
            if (line.confidence < 0.7f) continue
            val s = line.text.filter { !it.isWhitespace() }
            if (s.isEmpty()) continue
            val h = s.count(::isHangul)
            if (h * 2 < s.length) continue
            n += line.elements.filter { e -> e.text.count(::isHangul) >= 2 }.sumOf { e -> e.text.count(::isHangul) }
        }
        return n
    }

    /**
     * 글자 덩어리가 말풍선 안인지: 글자 상자를 조금 넓힌 테두리를 둘러 점을 찍어 보고,
     * 80% 이상이 고르게 밝은 무채색(흰 말풍선)이거나 고르게 어두우면(검은 말풍선) 말풍선 안으로 봄.
     * 쪽 가장자리(2%)에 붙은 글자(여백의 워터마크·쪽 번호)는 뺌.
     */
    private fun inBubble(bmp: Bitmap, r: Rect, edges: BooleanArray): Boolean {
        val bw = bmp.width
        val bh = bmp.height
        val mx = bw * 0.02f
        val my = bh * 0.02f
        if ((edges[0] && r.left < mx) || (edges[1] && r.top < my) || (edges[2] && r.right > bw - mx) || (edges[3] && r.bottom > bh - my)) return false
        val pad = maxOf(4f, minOf(r.width(), r.height()) * 0.35f)
        val l = r.left - pad
        val t = r.top - pad
        val rr = r.right + pad
        val b = r.bottom + pad
        var light = 0
        var dark = 0
        var n = 0
        fun px(x: Float, y: Float) {
            val ix = x.toInt()
            val iy = y.toInt()
            if (ix < 0 || iy < 0 || ix >= bw || iy >= bh) return
            val c = bmp.getPixel(ix, iy)
            val red = android.graphics.Color.red(c)
            val green = android.graphics.Color.green(c)
            val blue = android.graphics.Color.blue(c)
            val mxc = maxOf(red, green, blue)
            val mnc = minOf(red, green, blue)
            val lum = (red * 299 + green * 587 + blue * 114) / 1000
            n++
            if (lum > 200 && mxc - mnc < 40) light++ else if (lum < 50) dark++
        }
        val steps = 24
        for (i in 0..steps) {
            val f = i / steps.toFloat()
            px(l + (rr - l) * f, t); px(l + (rr - l) * f, b)
            px(l, t + (b - t) * f); px(rr, t + (b - t) * f)
        }
        if (n < 20) return false
        return light >= n * 0.8f || dark >= n * 0.8f
    }
}
