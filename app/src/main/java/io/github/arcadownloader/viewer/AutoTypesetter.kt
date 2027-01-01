package io.github.arcadownloader.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import io.github.arcadownloader.core.AutoTypeset
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** 번역할 대사 하나: 자리 + 원문 + 번역 (번역이 비면 원본 그대로 둠) */
data class AutoLine(val item: AutoTypeset.Item, val source: String, val ko: String = "")

/** 원문을 지우고 한국어를 그려 넣음 (바탕·자리 계산은 core AutoTypeset) */
object AutoTypesetter {
    private const val MAX_PIXELS = 30_000_000L

    fun load(file: File): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) throw IOException("그림을 읽을 수 없어요")
        var sample = 1
        while (o.outWidth.toLong() * o.outHeight / (sample.toLong() * sample) > MAX_PIXELS) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample; inMutable = true; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: throw IOException("그림을 읽을 수 없어요")
    }

    /** 그려 넣은 대사 수 */
    fun render(context: Context, page: Bitmap, lines: List<AutoLine>, artText: Boolean, round: Boolean): Int {
        val face = Typeface.createFromAsset(context.assets, if (round) "fonts/jua.ttf" else "fonts/nanum.ttf")
        val canvas = Canvas(page)
        // 먼저 모두 지우고 그다음 씀 (붙어 있는 말풍선끼리 새 글자를 지우지 않게)
        val jobs = lines.filter { it.ko.isNotBlank() }.mapNotNull { line ->
            val t = line.item.text
            val b = line.item.bubble ?: t
            val m = max(12f, max(b.w, b.h) * 0.12f)
            val x = max(0f, min(b.l, t.l) - m).toInt()
            val y = max(0f, min(b.t, t.t) - m).toInt()
            val w = min(page.width.toFloat(), max(b.r, t.r) + m).toInt() - x
            val h = min(page.height.toFloat(), max(b.b, t.b) + m).toInt() - y
            if (w < 8 || h < 8) return@mapNotNull null
            val px = IntArray(w * h)
            page.getPixels(px, 0, w, x, y, w, h)
            val p = AutoTypeset.Pixels(w, h, px)
            val e = AutoTypeset.erase(p, t.copy(l = t.l - x, t = t.t - y, r = t.r - x, b = t.b - y), line.item.bubble != null, line.item.shared, page.width, artText)
                ?: return@mapNotNull null
            page.setPixels(px, 0, w, x, y, w, h)
            val l = e.layout
            Triple(line.ko, e, l.copy(l = l.l + x, t = l.t + y, r = l.r + x, b = l.b + y))
        }
        for ((ko, e, box) in jobs) write(canvas, ko, e, box, face, page.width)
        return jobs.size
    }

    private fun write(canvas: Canvas, ko: String, e: AutoTypeset.Erased, box: AutoTypeset.Box, face: Typeface, pageWidth: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textAlign = Paint.Align.CENTER; textSize = 100f }
        val fit = AutoTypeset.fit(ko, box.w, box.h, pageWidth * 0.045f) { paint.measureText(it) / 100f }
        paint.textSize = fit.size
        val fm = paint.fontMetrics
        val shift = -(fm.ascent + fm.descent) / 2
        val step = fit.size * AutoTypeset.LINE
        val fore = if (e.darkBackground) Color.WHITE else Color.rgb(16, 16, 16)
        fit.lines.forEachIndexed { i, s ->
            val y = box.cy + (i - (fit.lines.size - 1) / 2f) * step + shift
            if (e.outline) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = fit.size * 0.22f
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = if (e.darkBackground) Color.BLACK else Color.WHITE
                canvas.drawText(s, box.cx, y, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = fore
            canvas.drawText(s, box.cx, y, paint)
        }
    }
}
