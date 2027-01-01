package io.github.arcadownloader.viewer

import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import io.github.arcadownloader.ArcaApp
import io.github.arcadownloader.core.MachineTranslate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 러시아어(키릴)·태국어 글자 읽기: ML Kit 이 못 읽는 글자라 Tesseract(폰 안, 무료).
 * 언어 파일(tessdata_fast, 1~4MB)은 처음 쓸 때 한 번 받아 filesDir/tess/tessdata 에 둠.
 */
class AutoTess(private val app: ArcaApp) : AutoCloseable {
    private val apis = mutableMapOf<String, TessBaseAPI>()
    private val root = File(app.filesDir, "tess")

    private suspend fun api(lang: String): TessBaseAPI = apis[lang] ?: run {
        val file = File(root, "tessdata/$lang.traineddata")
        if (file.length() < MIN) download(lang, file)
        val api = TessBaseAPI()
        if (!api.init(root.path, lang)) { api.recycle(); file.delete(); throw IOException("$lang 글자 읽기 파일을 열지 못했어요. 다시 하면 새로 받아요") }
        api.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
        apis[lang] = api
        api
    }

    private suspend fun download(lang: String, target: File) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        app.http.newCall(okhttp3.Request.Builder().url("https://github.com/tesseract-ocr/tessdata_fast/raw/main/$lang.traineddata").build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) throw IOException("$lang 글자 읽기 파일을 못 받았어요 (HTTP ${r.code})")
            part.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }
        }
        if (part.length() < MIN || !part.renameTo(target)) { part.delete(); throw IOException("$lang 글자 읽기 파일을 받다가 끊겼어요") }
    }

    /** 글자와 확신(0~100). 작은 조각은 키워서 읽음. 러시아어는 줄 끝 하이픈으로 끊긴 낱말을 이음 */
    suspend fun read(crop: Bitmap, lang: String): Pair<String, Int> {
        val api = api(lang)
        return withContext(Dispatchers.Default) {
            val k = (120f / minOf(crop.width, crop.height)).coerceIn(1f, 5f)
            val big = if (k > 1f) Bitmap.createScaledBitmap(crop, (crop.width * k).toInt(), (crop.height * k).toInt(), true) else crop
            try {
                synchronized(api) {
                    api.setImage(big)
                    val text = api.getUTF8Text().orEmpty()
                    val conf = api.meanConfidence()
                    api.clear()
                    MachineTranslate.clean(text.replace(Regex("-\\s*\\n\\s*"), "")) to conf
                }
            } finally { if (big !== crop) big.recycle() }
        }
    }

    override fun close() { apis.values.forEach { runCatching { it.recycle() } }; apis.clear() }

    private companion object { const val MIN = 300_000L }
}
