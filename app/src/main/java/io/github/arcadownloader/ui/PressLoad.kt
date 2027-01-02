package io.github.arcadownloader.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import io.github.arcadownloader.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** 점 배열을 그림으로 */
internal fun imageOf(px: IntArray, w: Int, h: Int): ImageBitmap = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()

/** 그림 이름 → 앱에 든 파일 */
private val FILES = mapOf(
    "ink_carton" to R.drawable.ink_carton, "ink_clock" to R.drawable.ink_clock, "ink_gear" to R.drawable.ink_gear, "ink_info" to R.drawable.ink_info, "ink_key" to R.drawable.ink_key,
    "ink_keys" to R.drawable.ink_keys, "ink_mega" to R.drawable.ink_mega, "ink_photo" to R.drawable.ink_photo, "ink_plane" to R.drawable.ink_plane, "ink_save" to R.drawable.ink_save,
    "ink_speed" to R.drawable.ink_speed, "press_ai" to R.drawable.press_ai, "press_auto" to R.drawable.press_auto, "press_done" to R.drawable.press_done, "press_grain" to R.drawable.press_grain,
    "press_mark" to R.drawable.press_mark, "press_receive" to R.drawable.press_receive, "press_scan" to R.drawable.press_scan, "press_upload" to R.drawable.press_upload, "sound_chak" to R.drawable.sound_chak,
    "sound_jjan" to R.drawable.sound_jjan, "sound_ssok" to R.drawable.sound_ssok, "stamp_done" to R.drawable.stamp_done, "tab_read_color" to R.drawable.tab_read_color, "tab_read_line" to R.drawable.tab_read_line,
    "tab_set_color" to R.drawable.tab_set_color, "tab_set_line" to R.drawable.tab_set_line, "tab_work_color" to R.drawable.tab_work_color, "tab_work_line" to R.drawable.tab_work_line,
)

/** 앱에 든 그림을 뒤에서 풀어 둠. 처음 찾으면 풀기 시작하고 null, 다 풀리면 그걸 쓰는 화면이 다시 그려짐 */
internal class AppArt(private val context: Context) : ArtShelf {
    private val got = mutableStateMapOf<String, Art>()
    private val asked = HashSet<String>()
    /** 큰 그림을 한꺼번에 풀면 메모리가 모자랄 수 있어서 둘씩 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(2))

    override fun plates(key: String) = find(key) { px, w, h -> Art.of(Art.stacked(px, w, h / 3), w, h / 3, 2) }
    override fun picture(key: String) = find(key) { px, w, h -> Art.of(px, w, h, 2) }

    private fun find(key: String, make: (IntArray, Int, Int) -> Art): Art? {
        got[key]?.let { return it }
        val first = synchronized(asked) { asked.add(key) }
        if (first) work.launch {
            runCatching {
                val b = BitmapFactory.decodeResource(context.resources, FILES.getValue(key), BitmapFactory.Options().apply { inScaled = false })
                val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                make(px, b.width, b.height).also { b.recycle() }
            }.onSuccess { got[key] = it }.onFailure { synchronized(asked) { asked.remove(key) } }
        }
        return null
    }

    companion object {
        @Volatile private var one: AppArt? = null
        fun of(context: Context) = one ?: synchronized(this) { one ?: AppArt(context.applicationContext).also { one = it } }
    }
}

/** 폰에 있는 쪽 그림을 [w]×[h] 크기의 잉크 판으로. 오래 걸리니 뒤에서 부를 것. 못 읽으면 null */
internal fun printFile(file: File?, w: Int, h: Int, dot: Float, draft: Boolean = false): Art? {
    if (file?.isFile != true || w <= 0 || h <= 0) return null
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, o)
    if (o.outWidth <= 0) return null
    var s = 1
    while (o.outWidth / (s * 2) >= w * 0.75f) s *= 2
    return printBitmap(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null, w, h, dot, draft)
}

internal fun printBitmap(b: Bitmap, w: Int, h: Int, dot: Float, draft: Boolean = false): Art {
    val used = minOf(b.height, (h.toLong() * b.width / w).toInt() + 3)
    val px = IntArray(b.width * used); b.getPixels(px, 0, b.width, 0, 0, b.width, used); val wide = b.width; b.recycle()
    return Art.of(printPage(px, wide, used, w, h, dot, draft), w, h)
}

/** 상태 막대의 시계·배터리 색: [white] = 뒤가 어두워서 흰색으로. 이 화면을 나가면 원래대로 */
@Composable
internal fun StatusIcons(white: Boolean) {
    val view = LocalView.current; val night = isSystemInDarkTheme()
    DisposableEffect(view, white, night) {
        var c: Context? = view.context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        val bars = (c as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = !white
        onDispose { bars?.isAppearanceLightStatusBars = !night }
    }
}
