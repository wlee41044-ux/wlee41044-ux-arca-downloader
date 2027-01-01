package io.github.arcadownloader.core

import io.github.arcadownloader.core.AutoTypeset.Box
import io.github.arcadownloader.core.AutoTypeset.Item
import io.github.arcadownloader.core.MachineTranslate.Source
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 글자 읽기 모델 하나가 맡는 문자 */
enum class Script {
    CJK, LATIN, CYRILLIC, THAI, KOREAN, ARABIC, DEVANAGARI, GREEK, TAMIL, TELUGU,
    /** 로마자지만 성조 글자를 로마자 모델이 몰라 따로 읽음 */
    VIETNAMESE;

    /** 이 문자의 글자인지 */
    fun owns(c: Char): Boolean = when (this) {
        CJK -> isKana(c) || isHan(c)
        LATIN, VIETNAMESE -> c in 'a'..'z' || c in 'A'..'Z' || (c in '\u00C0'..'\u024F' && c != '×' && c != '÷') || c in '\u1E00'..'\u1EFF'
        CYRILLIC -> c in '\u0400'..'\u052F'
        THAI -> c in '\u0E01'..'\u0E5B'
        KOREAN -> c in '\uAC00'..'\uD7A3' || c in '\u3131'..'\u318E'
        ARABIC -> c in '\u0620'..'\u06D3' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'
        DEVANAGARI -> c in '\u0900'..'\u097F'
        GREEK -> c in '\u0370'..'\u03FF' || c in '\u1F00'..'\u1FFF'
        TAMIL -> c in '\u0B80'..'\u0BFF'
        TELUGU -> c in '\u0C00'..'\u0C7F'
    }

    /** 모델이 아는 글자들. 0번은 빈칸(CTC), 맨 뒤는 띄어쓰기 */
    val vocab: List<String> by lazy {
        val name = name.lowercase()
        val text = Script::class.java.getResourceAsStream("/ocr/$name.txt")?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("글자표가 없어요: $name")
        listOf("") + text.split('\n') + " "
    }

    companion object {
        fun isKana(c: Char) = c in '\u3041'..'\u3096' || c in '\u30A1'..'\u30FA'
        fun isHan(c: Char) = c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF' || c == '々'
    }
}

/** 쪽 그림. [read] = (x, y, 너비, 높이) 자리의 ARGB 픽셀 */
class Picture(val w: Int, val h: Int, val read: (Int, Int, Int, Int) -> IntArray)

/** 자동 역식에서 글자 줄 찾기·읽기의 계산 부분 (모델 돌리는 것만 빼고 전부 여기 — 폰 없이 실제 쪽으로 시험할 수 있게) */
object PageText {
    data class Area(val x: Int, val y: Int, val w: Int, val h: Int)

    /** 읽은 줄 하나와 확신도(0~1) */
    data class Read(val text: String, val conf: Float)

    /** 모델 입력: 파랑·초록·빨강 차례의 [w]×[h] 세 장 */
    class Input(val data: FloatArray, val w: Int, val h: Int)

    // ---- 모델 입력 만들기 ----

    private class Weights(src: Int, dst: Int) {
        val from = IntArray(dst)
        val w = arrayOfNulls<FloatArray>(dst)
        init {
            val scale = src / dst.toFloat()
            val reach = max(1f, scale)
            for (d in 0 until dst) {
                val c = (d + 0.5f) * scale - 0.5f
                val lo = ceil(c - reach).toInt().coerceIn(0, src - 1)
                val hi = floor(c + reach).toInt().coerceIn(lo, src - 1)
                val a = FloatArray(hi - lo + 1) { max(1e-4f, 1 - abs(lo + it - c) / reach) }
                val sum = a.sum()
                from[d] = lo
                w[d] = FloatArray(a.size) { a[it] / sum }
            }
        }
    }

    /** 그림 [area] 를 [dw]×[dh] 로 (크게 줄여도 얇은 획이 사라지지 않게 평균을 냄). 값 = (0~255 / 255 − [mean]) / [std]. 큰 그림도 조금씩 읽어 메모리를 아낌 */
    fun tensor(p: Picture, area: Area, dw: Int, dh: Int, mean: FloatArray, std: FloatArray): Input {
        val wx = Weights(area.w, dw)
        val wy = Weights(area.h, dh)
        val out = FloatArray(dw * dh * 3)
        // 원본 줄마다 어느 결과 줄에 얼마나 들어가는지
        val to = Array(area.h) { mutableListOf<Pair<Int, Float>>() }
        for (d in 0 until dh) wy.w[d]!!.forEachIndexed { i, v -> to[wy.from[d] + i] += d to v }
        val row = FloatArray(dw * 3)
        var y = 0
        while (y < area.h) {
            val n = min(128, area.h - y)
            val px = p.read(area.x, area.y + y, area.w, n)
            for (k in 0 until n) {
                val goes = to[y + k]
                if (goes.isEmpty()) continue
                for (x in 0 until dw) {
                    val ws = wx.w[x]!!
                    var b = 0f; var g = 0f; var r = 0f
                    val s = k * area.w + wx.from[x]
                    for (i in ws.indices) {
                        val c = px[s + i]
                        b += (c and 255) * ws[i]; g += (c shr 8 and 255) * ws[i]; r += (c shr 16 and 255) * ws[i]
                    }
                    row[x] = b; row[dw + x] = g; row[2 * dw + x] = r
                }
                for ((d, v) in goes) for (c in 0..2) {
                    val o = (c * dh + d) * dw
                    for (x in 0 until dw) out[o + x] += row[c * dw + x] * v
                }
            }
            y += n
        }
        for (c in 0..2) for (i in c * dw * dh until (c + 1) * dw * dh) out[i] = (out[i] / 255f - mean[c]) / std[c]
        return Input(out, dw, dh)
    }

    // ---- 글자 줄 찾기 (DB: 점마다 글자일 확률) ----

    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /** 나눠 볼 자리들. 보통 쪽·펼침면은 통째로, 아주 길거나 넓은 그림(웹툰)은 조금씩 겹치게 잘라서 */
    fun areas(w: Int, h: Int): List<Area> {
        val s = min(w, h)
        val long = max(w, h)
        if (long <= s * 2.2f) return listOf(Area(0, 0, w, h))
        val size = (s * 1.5f).toInt()
        val n = ceil((long - size) / (size * 0.8f)).toInt() + 1
        return (0 until n).map { i ->
            val o = ((long - size).toLong() * i / max(1, n - 1)).toInt()
            if (h > w) Area(0, o, w, size) else Area(o, 0, size, h)
        }
    }

    fun linesInput(p: Picture, a: Area, long: Int = 1600): Input {
        val k = long / max(a.w, a.h).toFloat()
        fun side(v: Int) = max(32, (v * k / 32).roundToInt() * 32)
        return tensor(p, a, side(a.w), side(a.h), MEAN, STD)
    }

    /** 확률 그림 [prob] → 쪽 좌표의 글자 줄 상자 */
    fun lines(prob: FloatArray, w: Int, h: Int, a: Area, pageW: Int, pageH: Int): List<Box> {
        val seen = BooleanArray(w * h)
        val q = IntArray(w * h)
        val kx = a.w / w.toFloat()
        val ky = a.h / h.toFloat()
        val out = mutableListOf<Box>()
        for (s in prob.indices) {
            if (seen[s] || prob[s] <= 0.15f) continue
            var i0 = 0; var n = 0
            var l = w; var t = h; var r = 0; var b = 0
            var sum = 0.0
            seen[s] = true; q[n++] = s
            while (i0 < n) {
                val i = q[i0++]
                val x = i % w
                val y = i / w
                sum += prob[i]
                l = min(l, x); r = max(r, x + 1); t = min(t, y); b = max(b, y + 1)
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (!seen[j] && prob[j] > 0.15f) { seen[j] = true; q[n++] = j }
                }
            }
            val score = (sum / n).toFloat()
            if (min(r - l, b - t) < 3 || score < 0.25f) continue
            // 모델은 줄을 실제보다 가늘게 찾으므로 그만큼 넓힘
            val d = (r - l) * (b - t) * 1.4f / (2f * (r - l + b - t))
            val skew = tilt(q, n, w, kx, ky, b - t)
            val cut = (l == 0 && a.x > 0) || (t == 0 && a.y > 0) || (r == w && a.x + a.w < pageW) || (b == h && a.y + a.h < pageH)
            val box = Box(
                (a.x + (l - d) * kx).coerceIn(0f, pageW.toFloat()), (a.y + (t - d) * ky).coerceIn(0f, pageH.toFloat()),
                (a.x + (r + d) * kx).coerceIn(0f, pageW.toFloat()), (a.y + (b + d) * ky).coerceIn(0f, pageH.toFloat()), AutoTypeset.TEXT_FREE, score, cut, skew,
            )
            if (box.w >= 4 && box.h >= 4) out += box
        }
        return out
    }

    /** 글자 점들([q] 의 앞 [n] 개)이 비스듬하면 가장 꼭 맞는 기운 상자. 거의 똑바르면 null */
    private fun tilt(q: IntArray, n: Int, w: Int, kx: Float, ky: Float, rows: Int): AutoTypeset.Tilt? {
        // 가장자리 점만 (줄마다 왼쪽·오른쪽 끝)
        val lo = HashMap<Int, Int>(rows * 2)
        val hi = HashMap<Int, Int>(rows * 2)
        for (k in 0 until n) { val x = q[k] % w; val y = q[k] / w; lo[y] = min(lo[y] ?: x, x); hi[y] = max(hi[y] ?: x, x) }
        val xs = FloatArray(lo.size * 4)
        val ys = FloatArray(lo.size * 4)
        var i = 0
        for ((y, a) in lo) { val b = hi.getValue(y) + 1; for ((x, yy) in listOf(a to y, a to y + 1, b to y, b to y + 1)) { xs[i] = x * kx; ys[i] = yy * ky; i++ } }
        fun size(a: Float): Pair<Float, Float> {
            val c = kotlin.math.cos(a); val s = kotlin.math.sin(a)
            var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            for (k in xs.indices) { val x = xs[k] * c + ys[k] * s; val y = ys[k] * c - xs[k] * s; x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
            return (x1 - x0) to (y1 - y0)
        }
        val flat = size(0f)
        if (max(flat.first, flat.second) < min(flat.first, flat.second) * 1.2f) return null
        var best = 0
        var area = flat.first * flat.second
        for (d in -35..35) { val (a, b) = size(d * RAD); if (a * b < area) { area = a * b; best = d } }
        val (a, b) = size(best * RAD)
        if (abs(best) < 4 || area > flat.first * flat.second * 0.82f || max(a, b) < min(a, b) * 1.6f) return null
        val grow = a * b * 1.4f / (a + b)
        return AutoTypeset.Tilt(best * RAD, a + grow, b + grow)
    }

    private const val RAD = (Math.PI / 180).toFloat()

    /** 겹치게 잘라 본 자리에서 두 번 찾은 줄 정리 (안 잘린 것, 긴 것 먼저) */
    fun distinct(lines: List<Box>): List<Box> {
        val out = mutableListOf<Box>()
        for (b in lines.sortedWith(compareBy<Box> { it.cut }.thenByDescending { it.area })) if (out.none { it.inter(b) > min(it.area, b.area) * 0.5f }) out += b
        return out
    }

    // ---- 줄 → 대사 덩어리 ----

    private fun wide(b: Box) = b.tilt?.w ?: b.w
    private fun tall(b: Box) = b.tilt?.h ?: b.h
    fun vertical(b: Box) = tall(b) > wide(b) * 1.3f
    fun flat(b: Box) = wide(b) > tall(b) * 1.3f

    /** 줄이 나란히 붙어 한 대사를 이루는지. [loose] = 같은 말풍선 안이면 줄 간격을 너그럽게 */
    private fun near(a: Box, b: Box, loose: Boolean): Boolean {
        val up = if (vertical(a) || vertical(b)) !(flat(a) || flat(b)) else false
        if ((vertical(a) && flat(b)) || (flat(a) && vertical(b))) return false
        val t1 = if (up) wide(a) else tall(a)
        val t2 = if (up) wide(b) else tall(b)
        val t = min(t1, t2)
        if (max(t1, t2) > t * (if (loose) 2.6f else 1.9f)) return false
        val gapX = max(a.l, b.l) - min(a.r, b.r)
        val gapY = max(a.t, b.t) - min(a.b, b.b)
        val side = if (up) gapX else gapY // 줄과 줄 사이
        val along = if (up) gapY else gapX // 글이 흐르는 방향
        // 나란한 줄: 사이가 좁고 흐르는 방향으로 겹침
        if (side < t * (if (loose) 1.6f else 0.8f) && -along > min(if (up) a.h else a.w, if (up) b.h else b.w) * 0.25f) return true
        // 한 줄이 두 토막 난 것
        return -side > t * 0.5f && along < t * (if (loose) 1.6f else 0.9f)
    }

    /**
     * 찾은 줄 [lines] 을 말풍선([boxes] 의 BUBBLE)별로 모아 대사 덩어리로. 말풍선 찾기 모델이 본 글자 상자는 어디까지가 한 덩어리인지·대사인지 알려 주는 참고로만 씀
     * (그 모델은 얼굴·배경을 글자로 보거나 세로줄 몇 개를 빠뜨려서, 글자가 있는지는 줄 찾기를 믿음).
     */
    fun group(boxes: List<Box>, lines: List<Box>): List<Item> {
        // 한 말풍선을 두 번 찾은 것(크게 겹침)은 글자 줄을 더 많이 담은 쪽만
        val bubbles = mutableListOf<Box>()
        for (b in boxes.filter { it.cls == AutoTypeset.BUBBLE }.sortedByDescending { b -> lines.sumOf { b.inter(it).toDouble() } + b.score }) if (bubbles.none { it.inter(b) > min(it.area, b.area) * 0.55f }) bubbles += b
        val hints = boxes.filter { it.cls != AutoTypeset.BUBBLE }
        fun far(b: Box, l: Box): Float { val x = (l.cx - b.cx) / (b.w / 2); val y = (l.cy - b.cy) / (b.h / 2); return x * x + y * y }
        // 겹친 말풍선이면 가운데에 더 가까운 쪽
        val home = lines.associateWith { l -> bubbles.filter { it.inter(l) > l.area * 0.6f }.minByOrNull { far(it, l) } }
        fun hint(l: Box) = hints.filter { it.inter(l) > l.area * 0.6f }.minByOrNull { it.area }
        val out = mutableListOf<Item>()
        for ((bubble, mine) in lines.groupBy { home[it] }) {
            val clusters = mutableListOf<MutableList<Box>>()
            // 후리가나는 본문 줄을 따라감
            val ruby = ruby(mine)
            val left = mine.filter { it !in ruby }.toMutableList()
            while (left.isNotEmpty()) {
                val c = mutableListOf(left.removeAt(0))
                var i = 0
                while (i < c.size) {
                    val a = c[i++]
                    val ha = hint(a)
                    val join = left.filter { b ->
                        val hb = hint(b)
                        // 글자 상자 둘이 뚜렷이 떨어져 있으면 다른 대사
                        val apart = ha != null && hb != null && ha !== hb && ha.inter(hb) < min(ha.area, hb.area) * 0.2f && !AutoTypeset.beside(ha, hb)
                        !apart && near(a, b, bubble != null)
                    }
                    left.removeAll { b -> join.any { it === b } }
                    c += join
                }
                clusters += c
            }
            for (c in clusters) {
                for ((small, host) in ruby) if (c.any { it === host }) c += small
                val sorted = sort(c)
                val cls = if (bubble != null || c.any { hint(it)?.cls == AutoTypeset.TEXT_IN_BUBBLE }) AutoTypeset.TEXT_IN_BUBBLE else AutoTypeset.TEXT_FREE
                out += Item(Box(c.minOf { it.l }, c.minOf { it.t }, c.maxOf { it.r }, c.maxOf { it.b }, cls, c.maxOf { it.score }), bubble, clusters.size > 1, sorted)
            }
        }
        return out
    }

    /** 세로줄 덩어리인지 (긴 줄이 많은 쪽) */
    fun upright(lines: List<Box>) = lines.sumOf { (if (vertical(it)) it.h else if (flat(it)) -it.w else 0f).toDouble() } > 0

    /** 읽는 차례로: 세로쓰기는 오른쪽 줄부터, 가로쓰기는 윗줄부터([rtl] 문자면 한 줄 안에서 오른쪽부터) */
    fun sort(lines: List<Box>, rtl: Boolean = false): List<Box> {
        val up = upright(lines)
        val rows = mutableListOf<MutableList<Box>>()
        for (l in lines.sortedBy { if (up) -it.cx else it.cy }) {
            val last = rows.lastOrNull()
            val same = last != null && last.any { o -> if (up) abs(o.cx - l.cx) < min(o.w, l.w) * 0.5f && max(o.t, l.t) >= min(o.b, l.b) - l.w * 0.5f else abs(o.cy - l.cy) < min(o.h, l.h) * 0.5f && max(o.l, l.l) >= min(o.r, l.r) - l.h * 0.5f }
            if (same) last!! += l else rows += mutableListOf(l)
        }
        return rows.flatMap { r -> r.sortedBy { if (up) it.t else if (rtl) -it.r else it.l } }
    }

    /** 후리가나 → 본문 줄: 더 굵은 세로줄 바로 오른쪽(가로쓰기면 바로 위)에 붙은 가는 줄. 지우기는 해도 읽지는 않음 */
    fun ruby(lines: List<Box>): Map<Box, Box> = lines.mapNotNull { a ->
        lines.filter { b ->
            b !== a && if (vertical(b)) a.w < b.w * 0.68f && a.l > b.cx && a.l - b.r < b.w * 0.5f && a.t > b.t - b.w * 0.6f && a.b < b.b + b.w * 0.6f
            else flat(b) && a.h < b.h * 0.68f && a.b < b.cy && b.t - a.b < b.h * 0.5f && a.l > b.l - b.h * 0.6f && a.r < b.r + b.h * 0.6f
        }.minByOrNull { b -> if (vertical(b)) abs(a.l - b.r) else abs(b.t - a.b) }?.let { a to it }
    }.toMap()

    // ---- 줄 읽기 ----

    private val HALF = floatArrayOf(0.5f, 0.5f, 0.5f)
    const val HEIGHT = 48

    /** 줄 하나 → 높이 48 입력. [turn] 이면 세로줄을 왼쪽으로 눕힘. 위아래 여백은 조금 잘라 냄(줄 상자가 넉넉해서) */
    fun lineInput(p: Picture, b: Box, turn: Boolean, minWidth: Int): Input {
        b.tilt?.let { return straight(p, b, it, turn, minWidth) }
        val trim = (if (turn) b.w else b.h) * 0.06f
        val x = (if (turn) b.l + trim else b.l).toInt().coerceIn(0, p.w - 1)
        val y = (if (turn) b.t else b.t + trim).toInt().coerceIn(0, p.h - 1)
        val w = ((if (turn) b.r - trim else b.r).toInt() - x).coerceIn(1, p.w - x)
        val h = ((if (turn) b.b else b.b - trim).toInt() - y).coerceIn(1, p.h - y)
        val px = p.read(x, y, w, h)
        return strip(px, w, h, turn, minWidth)
    }

    /** 기운 줄을 똑바로 펴서 */
    private fun straight(p: Picture, b: Box, k: AutoTypeset.Tilt, turn: Boolean, minWidth: Int): Input {
        val trim = (if (turn) k.w else k.h) * 0.06f
        val w = (k.w - if (turn) 2 * trim else 0f).roundToInt().coerceAtLeast(2)
        val h = (k.h - if (turn) 0f else 2 * trim).roundToInt().coerceAtLeast(2)
        val c = kotlin.math.cos(k.angle)
        val s = kotlin.math.sin(k.angle)
        val rx = (abs(w * c) + abs(h * s)) / 2 + 2
        val ry = (abs(w * s) + abs(h * c)) / 2 + 2
        val x = (b.cx - rx).toInt().coerceIn(0, p.w - 1)
        val y = (b.cy - ry).toInt().coerceIn(0, p.h - 1)
        val pw = (2 * rx).toInt().coerceIn(1, p.w - x)
        val ph = (2 * ry).toInt().coerceIn(1, p.h - y)
        val src = p.read(x, y, pw, ph)
        val out = IntArray(w * h)
        for (j in 0 until h) for (i in 0 until w) {
            val u = i + 0.5f - w / 2f
            val v = j + 0.5f - h / 2f
            val fx = (b.cx + u * c - v * s - x - 0.5f).coerceIn(0f, pw - 1f)
            val fy = (b.cy + u * s + v * c - y - 0.5f).coerceIn(0f, ph - 1f)
            val x0 = fx.toInt(); val y0 = fy.toInt()
            val x1 = min(pw - 1, x0 + 1); val y1 = min(ph - 1, y0 + 1)
            val a = fx - x0; val d = fy - y0
            fun mix(sh: Int) = ((src[y0 * pw + x0] shr sh and 255) * (1 - a) + (src[y0 * pw + x1] shr sh and 255) * a) * (1 - d) + ((src[y1 * pw + x0] shr sh and 255) * (1 - a) + (src[y1 * pw + x1] shr sh and 255) * a) * d
            out[j * w + i] = (255 shl 24) or (mix(16).roundToInt() shl 16) or (mix(8).roundToInt() shl 8) or mix(0).roundToInt()
        }
        return strip(out, w, h, turn, minWidth)
    }

    private fun strip(px: IntArray, w: Int, h: Int, turn: Boolean, minWidth: Int): Input {
        val line = if (!turn) Picture(w, h, part(px, w)) else Picture(h, w, part(IntArray(w * h) { i -> val nx = i % h; val ny = i / h; px[nx * w + (w - 1 - ny)] }, h))
        val dw = (HEIGHT * line.w / line.h.toFloat()).roundToInt().coerceIn(16, 2400)
        val t = tensor(line, Area(0, 0, line.w, line.h), dw, HEIGHT, HALF, HALF)
        if (dw >= minWidth) return t
        val wide = FloatArray(minWidth * HEIGHT * 3)
        for (r in 0 until HEIGHT * 3) System.arraycopy(t.data, r * dw, wide, r * minWidth, dw)
        return Input(wide, minWidth, HEIGHT)
    }

    private fun part(px: IntArray, stride: Int): (Int, Int, Int, Int) -> IntArray = { x, y, w, h -> if (x == 0 && y == 0 && w * h == px.size) px else IntArray(w * h) { px[(y + it / w) * stride + x + it % w] } }

    /** CTC 결과(칸마다 글자별 확률) → 글 */
    fun decode(probs: FloatArray, script: Script): Read {
        val v = script.vocab
        val size = v.size
        if (probs.size % size != 0) error("글자표와 모델이 안 맞아요 ($script ${probs.size} / $size)")
        val s = StringBuilder()
        var last = 0
        var sum = 0.0
        var n = 0
        for (t in 0 until probs.size / size) {
            val o = t * size
            var best = 0
            for (i in 1 until size) if (probs[o + i] > probs[o + best]) best = i
            if (best != 0 && best != last) { s.append(v[best]); sum += probs[o + best]; n++ }
            last = best
        }
        val text = if (script == Script.ARABIC) logical(s.toString()) else s.toString()
        return Read(text.trim(), if (n == 0) 0f else (sum / n).toFloat())
    }

    /** 아랍어 모델은 보이는 차례(왼쪽→오른쪽)로 읽으므로 읽는 차례로 뒤집음. 숫자·로마자 토막은 그대로 */
    private fun logical(s: String): String {
        val parts = mutableListOf<String>()
        val run = StringBuilder()
        for (c in s) {
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in " :*./%+-") { run.append(c); continue }
            if (run.isNotEmpty()) { parts += run.toString(); run.clear() }
            parts += c.toString()
        }
        if (run.isNotEmpty()) parts += run.toString()
        return parts.reversed().joinToString("")
    }

    /** 이 문자의 글자가 몇 개, 전체 글자 중 얼마, 평균 확신 */
    data class Evidence(val own: Int, val all: Int, val conf: Float) {
        val share get() = if (all == 0) 0f else own / all.toFloat()
        fun sure(min: Int, conf: Float) = own >= min && share >= 0.6f && this.conf >= conf
        val score get() = own * share * max(0f, conf - 0.4f)
    }

    fun evidence(script: Script, reads: List<Read>): Evidence {
        var own = 0
        var all = 0
        var sum = 0.0
        for (r in reads) for (c in r.text) if (c.isLetter() || script.owns(c)) { all++; if (script.owns(c)) { own++; sum += r.conf } }
        return Evidence(own, all, if (own == 0) 0f else (sum / own).toFloat())
    }

    // ---- 읽은 글 다듬기 ----

    /** 모양이 같아 로마자·숫자로 잘못 읽히는 키릴 글자 */
    private val LOOK = "AА BВ CС EЕ HН KК MМ OО PР TТ XХ YУ aа cс eе oо pр xх yу kк mм tт nп uи hн rг bь gд dд DД LЛ lл vу wш NИ RЯ sя SЯ UИ úй 0О 3З 6б 4ч ЄЕ єе һн Ԁд ԁд ΔД ΛЛ λл ҺН"
        .split(' ').associate { it[0] to it[1] }

    /** 러시아어 줄에 섞인 로마자 모양을 키릴 글자로 (CUEHA → СЦЕНА 처럼 완전히는 못 해도 「3A」 → 「ЗА」, 「bl」 → 「ы」) */
    fun cyrillic(s: String, ukrainian: Boolean = false): String {
        if (s.none(Script.CYRILLIC::owns)) return s
        return Regex("\\S+").replace(s) { m ->
            val word = m.value
            val cyr = word.count(Script.CYRILLIC::owns)
            val letters = word.count(Char::isLetter)
            if (letters == 0 || (cyr == 0 && letters > 3)) return@replace word
            val w = word.replace("bl", "ы").replace("Ьl", "Ы").replace("ЬI", "Ы").replace("bI", "ы").replace("ьl", "ы").replace("b|", "ы")
            buildString { for (c in w) append(if (ukrainian && c in "Єє") c else LOOK[c] ?: c) }
        }
    }

    /** 여러 줄을 한 대사로. 붙여 쓰는 언어는 그대로, 아니면 띄어서 (줄 끝 하이픈은 이음) */
    fun join(lines: List<String>, from: Source): String {
        if (!from.spaced) return lines.joinToString("").replace(Regex("\\s+"), "").replace(Regex("[.．・·]{2,}|…+"), "…")
        val s = StringBuilder()
        for (l in lines.map(MachineTranslate::clean).filter { it.isNotEmpty() }) {
            val split = s.length >= 2 && s.last() in "-‐­" && s[s.length - 2].isLetter() && l.first().isLetter()
            if (split) s.setLength(s.length - 1) else if (s.isNotEmpty() && from != Source.TH) s.append(' ')
            s.append(l)
        }
        val text = s.toString().let { if (from.script == Script.CYRILLIC) cyrillic(it, from == Source.UK) else it }
        return sentence(text, from)
    }

    /** 만화는 대문자로만 쓰거나(영어) 대소문자를 섞어 읽는 일(러시아어)이 많음 → 보통 문장처럼. 그래야 번역기가 이름·약자로 잘못 보지 않음 */
    fun sentence(s: String, from: Source): String {
        if (from.script != Script.LATIN && from.script != Script.CYRILLIC && from.script != Script.GREEK) return s
        val up = s.count(Char::isUpperCase)
        val low = s.count(Char::isLowerCase)
        // 낱말 가운데 대문자가 끼어 있는지 (хОчУ)
        val mixed = Regex("\\p{L}+").findAll(s).count { m -> m.value.drop(1).any(Char::isUpperCase) && m.value.any(Char::isLowerCase) }
        if (up + low < 4 || (up <= low && mixed == 0)) return s
        if (up <= low && mixed * 3 < Regex("\\p{L}+").findAll(s).count() && from != Source.RU && from != Source.UK) return s
        val b = StringBuilder(s.lowercase())
        var start = true
        for (i in b.indices) {
            val c = b[i]
            if (c.isLetter()) { if (start) b[i] = c.uppercaseChar(); start = false } else if (c in ".!?…") start = true
        }
        return if (from == Source.EN) Regex("\\bi(?=\\b|['’])").replace(b.toString(), "I") else b.toString()
    }

    /** 못 읽었지만 글자가 있긴 한 것 같은지 (「……」 나 점 몇 개는 아님) */
    fun wordy(s: String, conf: Float) = conf >= 0.3f && s.count(Char::isLetter) >= 2

    /** 그림 위에 적혔지만 효과음이 아니라 말인지 (「たのむよっ」는 말, 「ドン」「グイ」「CRASH」는 효과음) */
    fun aside(s: String, from: MachineTranslate.Source): Boolean {
        val l = s.filter(Char::isLetter)
        if (Regex("(.{1,3}?)\\1+[っッ]?").matches(l)) return false
        return if (from.spaced) s.trim().split(' ').count { w -> w.count(Char::isLetter) >= 2 } >= 3
        else l.length >= 4 && l.any { it in 'ぁ'..'ゖ' || Script.isHan(it) }
    }

    /** 번역할 것이 있는지: 「……」「！？」, 소리 하나뿐인 「ッ」「ー」, 글자 하나뿐인 「M」 은 원본 그대로 둠 */
    fun worthTranslating(s: String): Boolean {
        val l = s.filter { it.isLetter() && it !in "ッっツーｗwWｯ" }
        return l.any { Script.CJK.owns(it) } || l.length >= 2
    }
}
