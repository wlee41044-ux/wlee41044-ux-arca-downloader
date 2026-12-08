package io.github.arcadownloader.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import io.github.arcadownloader.core.Bubble
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * 식자: 원본 그림에서 원래 글자를 지우고(말풍선 바탕색으로 칠함) 그 말풍선 안에 한국어를 앉혀 새 그림으로 저장.
 * 화면 위에 상자를 덮는 방식보다 확대해도 깔끔하고, 말풍선 모양·크기에 맞춰 글자 크기를 고름.
 */
object Typesetter {
    /** 그릴 그림의 최대 픽셀 수 (RGB_565 라 2 바이트/픽셀 → 약 48MB) */
    private const val MAX_PIXELS = 24_000_000L

    fun render(src: File, bubbles: List<Bubble>, out: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("그림을 읽을 수 없어요")
        var sample = 1
        while (bounds.outWidth.toLong() * bounds.outHeight / (sample.toLong() * sample) > MAX_PIXELS) sample *= 2
        val bmp = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inMutable = true
            inPreferredConfig = Bitmap.Config.RGB_565
        }) ?: throw IOException("그림을 읽을 수 없어요")
        try {
            val canvas = Canvas(bmp)
            val w = bmp.width.toFloat()
            val h = bmp.height.toFloat()
            // 1) 먼저 모두 지우고 2) 글자를 씀 (말풍선이 붙어 있어도 서로 지우지 않게)
            val plans = bubbles.map { b -> plan(bmp, b, w, h) }
            for (p in plans) erase(canvas, p)
            for ((p, b) in plans.zip(bubbles)) write(canvas, p, b.translated, w)
            out.parentFile?.mkdirs()
            val tmp = File(out.path + ".part")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (!tmp.renameTo(out)) throw IOException("저장 실패")
        } finally {
            bmp.recycle()
        }
    }

    private class Plan(val text: RectF, val erase: RectF, val layout: RectF, val bg: Int, val plain: Boolean)

    private fun plan(bmp: Bitmap, b: Bubble, w: Float, h: Float): Plan {
        val text = RectF(b.left * w, b.top * h, b.right * w, b.bottom * h)
        val bubble = RectF(b.bLeft * w, b.bTop * h, b.bRight * w, b.bBottom * h)
        val hasBubble = bubble.width() > text.width() * 1.05f || bubble.height() > text.height() * 1.05f
        // 바탕색: 글자 자리 바로 바깥 테두리를 둘러 본 색 (말풍선이면 거의 흰색)
        val ring = RectF(text).apply { inset(-max(3f, text.width() * 0.06f), -max(3f, text.height() * 0.06f)) }
        if (hasBubble) ring.intersect(bubble)
        val (bg, uniform) = sampleRing(bmp, ring)
        // 지울 곳: 글자 자리를 조금 넓힘 (말풍선 밖으로는 안 나감)
        val pad = max(2f, min(text.width(), text.height()) * 0.08f)
        val erase = RectF(text).apply { inset(-pad, -pad) }
        if (hasBubble) erase.intersect(bubble)
        // 한국어를 앉힐 곳: 말풍선(둥근 모양 → 안쪽 사각형으로 줄임). 세로쓰기 일본어처럼 좁고 긴 자리는 말풍선 너비를 씀
        val layout = if (hasBubble) {
            RectF(bubble).apply { inset(bubble.width() * 0.14f, bubble.height() * 0.14f) }.let { inner ->
                if (inner.width() * inner.height() >= text.width() * text.height()) inner else RectF(text)
            }
        } else RectF(text).let { r ->
            // 말풍선을 모르면 너무 좁은 자리만 옆으로 조금 넓힘
            if (r.width() < r.height() * 0.6f) {
                val grow = (r.height() * 0.6f - r.width()) / 2f
                RectF(max(0f, r.left - grow), r.top, min(w, r.right + grow), r.bottom)
            } else r
        }
        return Plan(text, erase, layout, bg, uniform)
    }

    /** 테두리를 따라 점을 찍어 가장 흔한 색과, 그 색이 얼마나 고른지(말풍선처럼 한 가지 색인지) */
    private fun sampleRing(bmp: Bitmap, r: RectF): Pair<Int, Boolean> {
        val pts = mutableListOf<Int>()
        val n = 40
        fun px(x: Float, y: Float) {
            val ix = x.toInt().coerceIn(0, bmp.width - 1)
            val iy = y.toInt().coerceIn(0, bmp.height - 1)
            pts += bmp.getPixel(ix, iy)
        }
        for (i in 0..n) {
            val t = i / n.toFloat()
            px(r.left + t * r.width(), r.top); px(r.left + t * r.width(), r.bottom)
            px(r.left, r.top + t * r.height()); px(r.right, r.top + t * r.height())
        }
        // 밝기 순으로 가운데 값 근처의 색들의 평균
        val sorted = pts.sortedBy { lum(it) }
        val med = sorted[sorted.size / 2]
        val near = pts.filter { dist(it, med) < 40 }
        val avg = Color.rgb(near.map { Color.red(it) }.average().toInt(), near.map { Color.green(it) }.average().toInt(), near.map { Color.blue(it) }.average().toInt())
        return avg to (near.size >= pts.size * 0.7f)
    }

    private fun lum(c: Int) = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
    private fun dist(a: Int, b: Int) = maxOf(kotlin.math.abs(Color.red(a) - Color.red(b)), kotlin.math.abs(Color.green(a) - Color.green(b)), kotlin.math.abs(Color.blue(a) - Color.blue(b)))

    private fun erase(canvas: Canvas, p: Plan) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.bg; style = Paint.Style.FILL }
        val radius = min(p.erase.width(), p.erase.height()) * if (p.plain) 0.25f else 0.18f
        if (!p.plain) paint.alpha = 238 // 그림 위 글자: 거의 불투명한 바탕을 깔아 읽히게
        canvas.drawRoundRect(p.erase, radius, radius, paint)
    }

    private fun write(canvas: Canvas, p: Plan, ko: String, imageWidth: Float) {
        val dark = lum(p.bg) > 140
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = if (dark) Color.rgb(20, 20, 20) else Color.WHITE
        }
        val box = p.layout
        val width = max(1, box.width().toInt())
        // 가장 큰 글자 크기를 찾음 (말풍선 높이·그림 너비로 위 한도)
        var lo = max(6f, imageWidth / 120f)
        var hi = min(box.height() * 0.5f, imageWidth / 14f).coerceAtLeast(lo)
        var best: StaticLayout = layout(ko, paint.apply { textSize = lo }, width)
        repeat(12) {
            val mid = (lo + hi) / 2f
            val l = layout(ko, paint.apply { textSize = mid }, width)
            if (l.height <= box.height() && !brokeWord(l, ko)) { best = l; lo = mid } else hi = mid
        }
        paint.textSize = lo
        best = layout(ko, paint, width)
        val top = box.top + (box.height() - best.height) / 2f
        canvas.save()
        canvas.translate(box.left, top)
        if (!p.plain) {
            // 그림 위 글자: 바탕색 테두리를 둘러 읽기 쉽게
            val stroke = TextPaint(paint).apply {
                style = Paint.Style.STROKE
                strokeWidth = lo * 0.18f
                strokeJoin = Paint.Join.ROUND
                color = p.bg
            }
            layout(ko, stroke, width).draw(canvas)
        }
        best.draw(canvas)
        canvas.restore()
    }

    /** 한 낱말이 두 줄로 쪼개졌는지 (띄어쓰기 단위로 줄을 바꾸고 싶음) */
    private fun brokeWord(l: StaticLayout, text: String): Boolean {
        for (i in 0 until l.lineCount - 1) {
            val end = l.getLineEnd(i)
            if (end in 1 until text.length) {
                val before = text[end - 1]
                val after = text[end]
                if (!before.isWhitespace() && !after.isWhitespace() && before !in ",.!?…~·)" && after !in "(…") return true
            }
        }
        return false
    }

    private fun layout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 0.95f)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED)
            .apply {
                if (Build.VERSION.SDK_INT >= 33) {
                    // 한국어를 어절(띄어쓰기) 단위로 줄바꿈
                    setLineBreakConfig(
                        android.graphics.text.LineBreakConfig.Builder()
                            .setLineBreakWordStyle(android.graphics.text.LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE).build(),
                    )
                }
            }
            .build()
}
