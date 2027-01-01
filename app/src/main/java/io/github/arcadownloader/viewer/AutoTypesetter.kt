package io.github.arcadownloader.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import io.github.arcadownloader.core.AutoTypeset
import io.github.arcadownloader.core.MachineTranslate
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** 번역할 대사 하나: 자리 + 원문 + 번역 (번역이 비면 원본 그대로 둠) */
data class AutoLine(
    val item: AutoTypeset.Item, val source: String, val ko: String = "", /** 그림에 그려 넣었는지 */ val drawn: Boolean = false, /** 그림 위 글자여도 넣기 */ val force: Boolean = false,
    /** 이 대사의 언어 (예전 버전 기록이면 null) */ val from: MachineTranslate.Source? = null, /** 말풍선 밖에 적힌 말(효과음 아님) */ val aside: Boolean = false,
) {
    /** 대사(말풍선 안 글자)인지. 아니면 나레이션·그림 위 글자 */
    val dialogue get() = item.bubble != null || item.text.cls == AutoTypeset.TEXT_IN_BUBBLE
}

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

    /** 쪽에서 잘라 낸 조각과 좌표 바꾸기 */
    class Crop(val x: Int, val y: Int, val pixels: AutoTypeset.Pixels, val edges: AutoTypeset.Edges) {
        fun local(b: AutoTypeset.Box) = b.copy(l = b.l - x, t = b.t - y, r = b.r - x, b = b.b - y)
        fun global(b: AutoTypeset.Box) = b.copy(l = b.l + x, t = b.t + y, r = b.r + x, b = b.b + y)
    }

    fun crop(page: Bitmap, b: AutoTypeset.Box, margin: Float): Crop? {
        val x = max(0f, b.l - margin).toInt()
        val y = max(0f, b.t - margin).toInt()
        val w = min(page.width.toFloat(), b.r + margin).toInt() - x
        val h = min(page.height.toFloat(), b.b + margin).toInt() - y
        if (w < 8 || h < 8) return null
        val px = IntArray(w * h)
        page.getPixels(px, 0, w, x, y, w, h)
        return Crop(x, y, AutoTypeset.Pixels(w, h, px), AutoTypeset.Edges(x == 0, y == 0, x + w == page.width, y + h == page.height))
    }

    /** 그려 넣고, 어느 대사를 넣었는지 표시해 돌려줌 */
    fun render(context: Context, page: Bitmap, lines: List<AutoLine>, artText: Boolean, round: Boolean): List<AutoLine> {
        val face = Typeface.createFromAsset(context.assets, if (round) "fonts/jua.ttf" else "fonts/nanum.ttf")
        val canvas = Canvas(page)
        // 먼저 모두 지우고 그다음 씀 (붙어 있는 말풍선끼리 새 글자를 지우지 않게)
        class Job(val index: Int, val e: AutoTypeset.Erased, val box: AutoTypeset.Box)
        val jobs = lines.withIndex().filter { it.value.ko.isNotBlank() }.mapNotNull { (i, line) ->
            val t = line.item.text
            val b = line.item.bubble
            val around = if (b == null) t else t.copy(l = min(b.l, t.l), t = min(b.t, t.t), r = max(b.r, t.r), b = max(b.b, t.b))
            // 말풍선 상자를 못 찾은 대사는 넓게 잘라 말풍선 테두리를 직접 찾음
            val margin = if (b == null && line.dialogue) max(t.w, t.h) * 0.9f else max(12f, max(around.w, around.h) * 0.12f)
            val c = crop(page, around, margin) ?: return@mapNotNull null
            val e = AutoTypeset.erase(c.pixels, c.local(t), line.dialogue, line.item.shared || b == null, page.width, artText || line.force, c.edges, line.item.lines.map(c::local), line.aside) ?: return@mapNotNull null
            page.setPixels(c.pixels.d, 0, c.pixels.w, c.x, c.y, c.pixels.w, c.pixels.h)
            Job(i, e, c.global(e.layout))
        }
        // 앉힐 자리끼리 겹치면 나눠서 글이 포개지지 않게
        val places = AutoTypeset.separate(jobs.map { it.box })
        for ((j, box) in jobs.zip(places)) write(canvas, lines[j.index].ko, j.e, box, face, page.width)
        val drawn = jobs.map { it.index }.toSet()
        return lines.mapIndexed { i, l -> l.copy(drawn = i in drawn) }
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
