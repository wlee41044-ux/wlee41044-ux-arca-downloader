package io.github.arcadownloader.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * 만화 인쇄소: 그림을 모두 파랑·분홍·노랑 세 잉크로만 찍음.
 * 파랑과 분홍이 겹친 남색이 선과 글자 색이고, 옅은 색은 망점으로 냄.
 */
internal object Inks {
    val blue = Color(0xFF2D5BD7)
    val pink = Color(0xFFFF4F8B)
    val yellow = Color(0xFFFFD828)
    val line = Color(0xFF2B1B6B)

    /** 판마다 농도 칸(빨강·초록·파랑)을 읽어 흰색 ~ 잉크 색으로. 곱하기로 겹치면 잉크가 섞인 색이 됨 */
    val plates = listOf(blue, pink, yellow).mapIndexed { from, ink ->
        val m = FloatArray(20)
        listOf(ink.red, ink.green, ink.blue).forEachIndexed { row, c -> m[row * 5 + from] = c - 1f; m[row * 5 + 4] = 255f }
        m[19] = 255f
        ColorFilter.colorMatrix(ColorMatrix(m))
    }
}

/** 그림 하나와 그걸 반씩 줄인 것들 (작게 그려도 망점이 뭉개지지 않게) */
internal class Art(private val sizes: List<ImageBitmap>) {
    val width = sizes[0].width
    val height = sizes[0].height

    /** 원래 크기의 [k] 배로 그릴 때 쓸 그림: 그릴 크기보다 작지 않은 것 중 가장 작은 것 */
    fun near(k: Float): ImageBitmap {
        var i = 0
        while (i < sizes.lastIndex && k * (2 shl i) <= 1.2f) i++
        return sizes[i]
    }

    companion object {
        /** [px] = 그림(ARGB), [smaller] = 반씩 줄인 것을 몇 장 더 둘지 */
        fun of(px: IntArray, w: Int, h: Int, smaller: Int = 0): Art {
            val all = mutableListOf(imageOf(px, w, h)); var p = px; var a = w; var b = h
            repeat(smaller) { p = half(p, a, b); a /= 2; b /= 2; all += imageOf(p, a, b) }
            return Art(all)
        }

        /** 앱에 든 판 그림(파랑·분홍·노랑 판을 세로로 쌓은 흑백)을 한 장으로: 빨강 칸 = 파랑 잉크, 초록 칸 = 분홍, 파랑 칸 = 노랑 */
        fun stacked(px: IntArray, w: Int, h: Int): IntArray {
            val n = w * h
            return IntArray(n) { (255 shl 24) or ((px[it] and 255) shl 16) or ((px[it + n] and 255) shl 8) or (px[it + 2 * n] and 255) }
        }

        private fun half(px: IntArray, w: Int, h: Int): IntArray {
            val a = w / 2; val b = h / 2
            return IntArray(a * b) { i ->
                val x = i % a * 2; val y = i / a * 2
                var alpha = 0; var r = 0; var g = 0; var u = 0
                for (q in intArrayOf(px[y * w + x], px[y * w + x + 1], px[y * w + w + x], px[y * w + w + x + 1])) {
                    val o = q ushr 24
                    alpha += o; r += (q shr 16 and 255) * o; g += (q shr 8 and 255) * o; u += (q and 255) * o
                }
                if (alpha == 0) 0 else ((alpha / 4) shl 24) or ((r / alpha) shl 16) or ((g / alpha) shl 8) or (u / alpha)
            }
        }
    }
}

/** 판이 살짝 어긋나는 방향 (파랑·분홍·노랑) */
private val slips = floatArrayOf(0.35f, 0.9f, 1f, -0.75f, -1f, -0.35f)

/**
 * 잉크 판을 차례로 찍음. 그림의 왼쪽 위가 [at] 에 오고 [k] 배로 커짐 (종이 색은 먼저 칠해 두고, 넘치는 곳은 부르는 쪽에서 잘라 냄).
 * [slip] = 판이 어긋난 거리(px), [feed] = 판마다 옆에서 밀려 들어오는 중이면 남은 거리(px), [draft] = 밑그림(파랑 판)만
 */
internal fun DrawScope.plates(art: Art, at: Offset, k: Float, slip: Float = 0f, draft: Boolean = false, feed: ((Int) -> Float)? = null) {
    val b = art.near(k); val z = k * art.width / b.width
    for (i in 0..(if (draft) 0 else 2)) withTransform({
        translate(at.x + slips[i * 2] * slip + (feed?.invoke(i) ?: 0f), at.y + slips[i * 2 + 1] * slip)
        scale(z, z, Offset.Zero)
    }) { drawImage(b, colorFilter = Inks.plates[i], blendMode = BlendMode.Modulate) }
}

/** 보통 그림(아이콘·효과음)을 [size] 너비로 */
internal fun DrawScope.picture(art: Art, at: Offset, size: Float, filter: ColorFilter? = null, alpha: Float = 1f) {
    val k = size / art.width; val b = art.near(k); val z = size / b.width
    withTransform({ translate(at.x, at.y); scale(z, z, Offset.Zero) }) { drawImage(b, colorFilter = filter, alpha = alpha) }
}

/** 그림 창고. 아직 안 풀렸으면 null (풀리면 다시 그려짐) */
internal interface ArtShelf {
    fun plates(key: String): Art?
    fun picture(key: String): Art?
}

internal val LocalArt = staticCompositionLocalOf<ArtShelf> { error("그림 창고가 없음") }

// ---- 만화 쪽을 세 잉크로 나눠 찍기 ----

/** 45° 로 놓인 둥근 망점 한 벌([n]×[n], 이어 붙일 수 있음). 값 = 농도가 이보다 크면 잉크가 묻음. 농도만큼의 넓이가 딱 칠해지게 차례를 매김 */
private fun screen(n: Int): FloatArray {
    val raw = FloatArray(n * n) { i ->
        val x = i % n + 0.5; val y = i / n + 0.5
        (cos(2 * Math.PI * (x + y) / n) + cos(2 * Math.PI * (x - y) / n)).toFloat()
    }
    val order = raw.indices.sortedByDescending { raw[it] }
    return FloatArray(n * n).also { out -> order.forEachIndexed { rank, i -> out[i] = (rank + 0.5f) / out.size } }
}

private fun ramp(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/**
 * 그림([src], [sw]×[sh])의 위쪽을 [w]×[h] 에 너비를 맞춰 세 잉크 판으로 찍음. 선과 글자처럼 진한 곳은 망점 없이, 나머지는 망점([dot] px 간격)으로.
 * 작은 그림을 키우면 가장자리가 번져 망점이 톱니처럼 나므로, 번진 자리는 둘레의 가장 어두운 색이나 밝은 색 중 가까운 쪽으로 붙여 또렷하게 함.
 * [draft] = 밑그림: 밝기만 남겨 파랑 한 판으로
 */
internal fun printPage(src: IntArray, sw: Int, sh: Int, w: Int, h: Int, dot: Float, draft: Boolean = false): IntArray {
    val n = (dot * 1.4142f).roundToInt().coerceAtLeast(4); val tile = screen(n); val gain = n * 0.42f
    val out = IntArray(w * h); val k = sw.toFloat() / w; val used = minOf(sh, (h * k).toInt() + 3)
    val bright = FloatArray(sw * used) { light(src[it]) }
    // 점마다 둘레 3×3 에서 가장 어두운 점과 밝은 점
    val dark = IntArray(sw * used); val pale = IntArray(sw * used)
    for (y in 0 until used) for (x in 0 until sw) {
        var lo = y * sw + x; var hi = lo
        for (j in maxOf(0, y - 1)..minOf(used - 1, y + 1)) for (i in maxOf(0, x - 1)..minOf(sw - 1, x + 1)) { val q = j * sw + i; if (bright[q] < bright[lo]) lo = q; if (bright[q] > bright[hi]) hi = q }
        dark[y * sw + x] = lo; pale[y * sw + x] = hi
    }
    val crisp = maxOf(1.5f, 1.3f / k)
    val c = FloatArray(3)
    for (y in 0 until h) {
        if ((y + 0.5f) * k > sh) break   // 그림이 짧으면 아래는 빈 종이
        val fy = ((y + 0.5f) * k - 0.5f).coerceIn(0f, used - 1f); val y0 = fy.toInt(); val y1 = minOf(y0 + 1, used - 1); val v = fy - y0
        for (x in 0 until w) {
            val fx = ((x + 0.5f) * k - 0.5f).coerceIn(0f, sw - 1f); val x0 = fx.toInt(); val x1 = minOf(x0 + 1, sw - 1); val u = fx - x0
            val a = y0 * sw + x0; val b = y0 * sw + x1; val d = y1 * sw + x0; val e = y1 * sw + x1
            val p = (1 - u) * (1 - v); val q = u * (1 - v); val r = (1 - u) * v; val s = u * v
            val near = (if (v < 0.5f) y0 else y1) * sw + if (u < 0.5f) x0 else x1
            val lo = dark[near]; val hi = pale[near]; val gap = bright[hi] - bright[lo]
            if (gap > 0.2f) {
                val t = ((bright[a] * p + bright[b] * q + bright[d] * r + bright[e] * s - bright[lo]) / gap - 0.5f) * crisp + 0.5f
                if (t <= 0f) split(src[lo], c) else if (t >= 1f) split(src[hi], c) else { split(src[lo], c); val g0 = c[0]; val g1 = c[1]; val g2 = c[2]; split(src[hi], c); c[0] = g0 + (c[0] - g0) * t; c[1] = g1 + (c[1] - g1) * t; c[2] = g2 + (c[2] - g2) * t }
            } else for (i in 0..2) { val m = 16 - i * 8; c[i] = ((src[a] shr m and 255) * p + (src[b] shr m and 255) * q + (src[d] shr m and 255) * r + (src[e] shr m and 255) * s) / 255f }
            val red = c[0]; val green = c[1]; val blue = c[2]
            val light = red * 0.3f + green * 0.59f + blue * 0.11f; val solid = ramp(0.40f, 0.26f, light); val limit = tile[y % n * n + x % n]
            val bb: Float; val pp: Float; val yy: Float
            if (draft) { bb = maxOf(solid, ink(1 - light, limit, gain)); pp = 0f; yy = 0f } else {
                // 색기를 잉크로: 흰색에서 모자란 빛 = 잉크. 파랑 잉크에는 분홍 기운이 이미 들어 있어서 그만큼 덜 찍음
                val top = maxOf(red, green, blue); val grey = 1 - top
                val cyan = top - red; val rose = top - green; val sun = top - blue
                bb = maxOf(solid, ink(grey + cyan * 1.05f, limit, gain))
                pp = maxOf(solid, ink(grey * 0.95f + maxOf(0f, rose * 1.05f - cyan * 0.5f), limit, gain))
                yy = ink(maxOf(0f, sun * 1.1f - solid), limit, gain)
            }
            out[y * w + x] = (255 shl 24) or ((bb * 255).toInt() shl 16) or ((pp * 255).toInt() shl 8) or (yy * 255).toInt()
        }
    }
    return out
}

private fun light(p: Int) = ((p shr 16 and 255) * 0.3f + (p shr 8 and 255) * 0.59f + (p and 255) * 0.11f) / 255f

private fun split(p: Int, to: FloatArray) { to[0] = (p shr 16 and 255) / 255f; to[1] = (p shr 8 and 255) / 255f; to[2] = (p and 255) / 255f }

/** 농도 [tone] 을 망점 하나의 문턱값 [limit] 과 견줘 잉크가 묻은 만큼(0~1) */
private fun ink(tone: Float, limit: Float, gain: Float): Float { val t = (tone - 0.05f) / 0.88f; return if (t <= 0f) 0f else if (t >= 1f) 1f else ((t - limit) * gain + 0.5f).coerceIn(0f, 1f) }
