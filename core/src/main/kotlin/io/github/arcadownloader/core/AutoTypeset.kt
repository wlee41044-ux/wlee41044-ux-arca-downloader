package io.github.arcadownloader.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 자동 역식(폰에서)의 계산 부분: 말풍선 찾기 결과 풀기, 읽는 순서, 원문 지우기, 글자 앉힐 자리·줄바꿈. 안드로이드 없이 테스트할 수 있게 여기 둠 */
object AutoTypeset {
    const val BUBBLE = 0
    const val TEXT_IN_BUBBLE = 1
    const val TEXT_FREE = 2

    data class Box(val l: Float, val t: Float, val r: Float, val b: Float, val cls: Int = TEXT_IN_BUBBLE, val score: Float = 1f, /** 조각 가장자리에 잘림 */ val cut: Boolean = false, /** 기울어진 글자 줄이면 똑바로 폈을 때의 모양 */ val tilt: Tilt? = null) {
        val w get() = r - l
        val h get() = b - t
        val cx get() = (l + r) / 2
        val cy get() = (t + b) / 2
        val area get() = max(0f, w) * max(0f, h)
        fun inter(o: Box) = max(0f, min(r, o.r) - max(l, o.l)) * max(0f, min(b, o.b) - max(t, o.t))
    }

    /** 기운 각도([angle] 라디안, 시계 방향)와 폈을 때의 너비·높이 (가운데는 상자 가운데) */
    data class Tilt(val angle: Float, val w: Float, val h: Float)

    /** 번역할 글자 한 덩어리와 그것이 든 말풍선(없으면 null) */
    data class Item(val text: Box, val bubble: Box?, /** 같은 말풍선에 다른 덩어리도 있음 */ val shared: Boolean = false, /** 글자 줄들 (지울 때 이 자리의 획만) */ val lines: List<Box> = emptyList())

    data class Tile(val x: Int, val y: Int, val size: Int)

    // ---- 말풍선 찾기 (YOLOX: 칸마다 cx, cy, w, h, objectness, 종류별 점수 3개) ----

    /** 쪽을 여러 배율로 훑음: 통째로(아주 길지 않으면) + 짧은 변 크기 조각 + 작은 글씨용 절반 남짓 조각 (모두 25% 넘게 겹침) */
    fun tiles(w: Int, h: Int): List<Tile> {
        val s = min(w, h)
        val long = max(w, h)
        val out = mutableListOf<Tile>()
        if (long <= s * 2) out += Tile(0, 0, long)
        for (size in listOf(s, (s * 0.58f).toInt())) {
            if (size < 200) continue
            fun steps(len: Int): List<Int> {
                if (len <= size) return listOf(0)
                val n = ceil((len - size) / (size * 0.72f)).toInt() + 1
                return (0 until n).map { ((len - size).toLong() * it / (n - 1)).toInt() }
            }
            for (y in steps(h)) for (x in steps(w)) out += Tile(x, y, size)
        }
        return out.distinct().ifEmpty { listOf(Tile(0, 0, long)) }
    }

    /** 모델 출력 [out](n×8)을 쪽 좌표의 상자로. [scale] = 쪽 픽셀 / 입력 픽셀. 조각 가장자리에 잘린 상자는 표시해 둠 */
    fun decode(out: FloatArray, tile: Tile, scale: Float, pageW: Int, pageH: Int, threshold: Float = 0.25f): List<Box> {
        val res = mutableListOf<Box>()
        for (i in 0 until out.size / 8) {
            val o = i * 8
            var cls = 0
            for (c in 1..2) if (out[o + 5 + c] > out[o + 5 + cls]) cls = c
            val score = out[o + 4] * out[o + 5 + cls]
            if (score < threshold) continue
            val l = tile.x + (out[o] - out[o + 2] / 2) * scale
            val t = tile.y + (out[o + 1] - out[o + 3] / 2) * scale
            val r = tile.x + (out[o] + out[o + 2] / 2) * scale
            val b = tile.y + (out[o + 1] + out[o + 3] / 2) * scale
            val m = tile.size * 0.01f
            val cut = (tile.x > 0 && l < tile.x + m) || (tile.y > 0 && t < tile.y + m) ||
                (tile.x + tile.size < pageW && r > tile.x + tile.size - m) || (tile.y + tile.size < pageH && b > tile.y + tile.size - m)
            val box = Box(l.coerceIn(0f, pageW.toFloat()), t.coerceIn(0f, pageH.toFloat()), r.coerceIn(0f, pageW.toFloat()), b.coerceIn(0f, pageH.toFloat()), cls, score, cut)
            if (box.w >= 6 && box.h >= 6) res += box
        }
        return res
    }

    /**
     * 겹친 상자 정리. 안 잘린 것 먼저, 점수 높은 것 먼저.
     * 말풍선은 하나만 남기고, 글자는 한쪽이 다른 쪽에 들어가면 **합침**(글줄 일부만 남아 나머지를 놓치지 않게).
     * 단, 서로 다른 말풍선의 글자를 묶는 큰 상자는 버림.
     */
    fun merge(boxes: List<Box>): List<Box> {
        val sorted = boxes.sortedWith(compareBy<Box> { it.cut }.thenByDescending { it.score })
        fun same(a: Box, b: Box): Boolean { val i = a.inter(b); return i / (a.area + b.area - i) > 0.45f || i / min(a.area, b.area) > 0.7f }
        val bubbles = mutableListOf<Box>()
        for (b in sorted) if (b.cls == BUBBLE && b.score >= 0.3f && bubbles.none { same(it, b) }) bubbles += b
        fun home(t: Box) = bubbles.filter { it.inter(t) > t.area * 0.7f }.minByOrNull { it.area }
        val texts = mutableListOf<Box>()
        for (b in sorted) {
            if (b.cls == BUBBLE) continue
            val hit = texts.filter { same(it, b) }
            if (hit.isEmpty()) { texts += b; continue }
            if (hit.map(::home).distinct().size > 1 || (b.cut && hit.none { it.cut })) continue
            val all = hit + b
            // 말풍선 밖으로 크게 삐져나가는 상자와는 합치지 않음
            val u = Box(all.minOf { it.l }, all.minOf { it.t }, all.maxOf { it.r }, all.maxOf { it.b }, hit[0].cls, all.maxOf { it.score }, all.all { it.cut })
            if (home(hit[0]) != null && home(u) != home(hit[0])) continue
            texts -= hit.toSet()
            texts += u
        }
        // 반쯤 겹친 것까지 정리 (같은 글을 두세 번 넣어 겹치지 않게): 같은 말풍선이면 합치고, 아니면 점수 낮은 쪽을 버림
        var again = true
        while (again) {
            again = false
            search@ for (i in texts.indices) for (j in i + 1 until texts.size) {
                val a = texts[i]
                val b = texts[j]
                if (a.inter(b) <= min(a.area, b.area) * 0.2f) continue
                texts.removeAt(j); texts.removeAt(i)
                texts += if (home(a) === home(b)) Box(min(a.l, b.l), min(a.t, b.t), max(a.r, b.r), max(a.b, b.b), if (a.cls == TEXT_IN_BUBBLE || b.cls == TEXT_IN_BUBBLE) TEXT_IN_BUBBLE else a.cls, max(a.score, b.score), a.cut && b.cut)
                else if (a.score >= b.score) a else b
                again = true
                break@search
            }
        }
        return bubbles + texts
    }

    /** 나란히 붙어 있는 두 글 덩어리인지 */
    fun beside(x: Box, y: Box): Boolean {
        val gap = max(x.l, y.l) - min(x.r, y.r)
        val high = min(x.b, y.b) - max(x.t, y.t)
        return gap < min(x.w, y.w) * 0.6f && high > min(x.h, y.h) * 0.4f
    }

    /** 글자를 앉힐 자리끼리 겹치면 겹친 가운데를 경계로 나눔 */
    fun separate(boxes: List<Box>): List<Box> {
        val out = boxes.toMutableList()
        repeat(3) {
            for (i in out.indices) for (j in i + 1 until out.size) {
                val a = out[i]
                val b = out[j]
                val ox = min(a.r, b.r) - max(a.l, b.l)
                val oy = min(a.b, b.b) - max(a.t, b.t)
                if (ox <= 1f || oy <= 1f) continue
                // 덜 줄어드는 방향으로 나눔
                if (ox / min(a.w, b.w) <= oy / min(a.h, b.h)) {
                    val aLeft = a.cx <= b.cx
                    val m = ((if (aLeft) a.r + b.l else b.r + a.l) / 2).coerceIn(min(a.cx, b.cx), max(a.cx, b.cx))
                    out[i] = if (aLeft) a.copy(r = min(a.r, m - 1)) else a.copy(l = max(a.l, m + 1))
                    out[j] = if (aLeft) b.copy(l = max(b.l, m + 1)) else b.copy(r = min(b.r, m - 1))
                } else {
                    val aTop = a.cy <= b.cy
                    val m = ((if (aTop) a.b + b.t else b.b + a.t) / 2).coerceIn(min(a.cy, b.cy), max(a.cy, b.cy))
                    out[i] = if (aTop) a.copy(b = min(a.b, m - 1)) else a.copy(t = max(a.t, m + 1))
                    out[j] = if (aTop) b.copy(t = max(b.t, m + 1)) else b.copy(b = min(b.b, m - 1))
                }
            }
        }
        return out
    }

    /**
     * 읽는 순서: 위·아래로 빈 틈이 있으면 위부터, 없으면 좌우 빈 틈으로 나눠 [rtl] 이면 오른쪽부터. 더 못 나누면 가까운 구석부터.
     */
    fun order(items: List<Item>, rtl: Boolean): List<Item> {
        fun box(i: Item) = i.bubble ?: i.text
        fun split(list: List<Item>, lo: (Box) -> Float, hi: (Box) -> Float): List<List<Item>> {
            val groups = mutableListOf<MutableList<Item>>()
            var end = Float.NEGATIVE_INFINITY
            for (i in list.sortedBy { lo(box(it)) }) {
                val b = box(i)
                // 조금(크기의 15%) 겹치는 건 나뉜 것으로 봄
                if (groups.isEmpty() || lo(b) >= end - (hi(b) - lo(b)) * 0.15f) groups += mutableListOf(i) else groups.last() += i
                end = max(end, hi(b))
            }
            return groups
        }
        fun go(list: List<Item>): List<Item> {
            if (list.size < 2) return list
            val rows = split(list, { it.t }, { it.b })
            if (rows.size > 1) return rows.flatMap(::go)
            val cols = split(list, { it.l }, { it.r }).let { if (rtl) it.reversed() else it }
            if (cols.size > 1) return cols.flatMap(::go)
            return list.sortedBy { box(it).let { b -> b.cy + (if (rtl) -b.cx else b.cx) } }
        }
        // 같은 말풍선의 덩어리는 글자 자리로 다시 정함
        return go(items.distinctBy { it.bubble ?: it.text }).flatMap { first ->
            if (first.bubble == null) listOf(first)
            else items.filter { it.bubble === first.bubble }.sortedBy { it.text.cy * 0.7f + (if (rtl) -it.text.cx else it.text.cx) }
        }
    }

    // ---- 원문 지우기 ----

    /** 그림 조각 (ARGB) */
    class Pixels(val w: Int, val h: Int, val d: IntArray)

    /** [layout] = 한국어를 앉힐 자리(조각 좌표), [darkBackground] 면 흰 글자, [outline] 이면 외곽선을 둘러야 함 */
    data class Erased(val layout: Box, val darkBackground: Boolean, val outline: Boolean)

    /** 조각의 어느 변이 쪽의 가장자리인지 (쪽 밖으로 잘린 말풍선을 샌 것으로 보지 않게) */
    data class Edges(val l: Boolean = false, val t: Boolean = false, val r: Boolean = false, val b: Boolean = false)

    private fun r(c: Int) = c shr 16 and 255
    private fun g(c: Int) = c shr 8 and 255
    private fun b(c: Int) = c and 255
    private fun dist(a: Int, c: Int) = maxOf(abs(r(a) - r(c)), abs(g(a) - g(c)), abs(b(a) - b(c)))

    /**
     * 조각 [p] 에서 [text] 의 글자를 지우고 한국어를 앉힐 자리를 찾음. 말풍선 테두리·그림은 건드리지 않음.
     * [dialogue] = 대사로 찾은 글자(말풍선을 먼저 찾고, 못 찾아도 꼭 넣음). 아니면 바탕이 고를 때나 [artText] 일 때만.
     * [aside] = 말풍선 밖에 적힌 말: 바탕이 고르지 않아도 획만 깨끗이 떼어 낼 수 있으면 넣음.
     * [lines] = 이 대사의 글자 줄들 (조각 좌표). [shared] 면 같은 말풍선·바로 옆의 다른 대사를 함께 지우지 않게 이 줄 둘레의 획만 지움.
     * 안 지웠으면 null (원본 그대로 둠).
     */
    fun erase(p: Pixels, text: Box, dialogue: Boolean, shared: Boolean, pageWidth: Int, artText: Boolean, pageEdge: Edges = Edges(), lines: List<Box> = emptyList(), aside: Boolean = false): Erased? {
        val w = p.w
        val h = p.h
        val unit = max(1f, pageWidth / 800f)
        val bg = background(p, text)
        val dark = (r(bg) * 299 + g(bg) * 587 + b(bg) * 114) / 1000 < 110
        val wall = BooleanArray(w * h) { dist(p.d[it], bg) > 38 }
        val ex = max(3 * unit, min(text.w, text.h) * 0.18f)
        val zone = Box(text.l - ex, text.t - ex, text.r + ex, text.b + ex)
        // 글자 줄 자리에 든 획을 먼저 떼어 냄 (테두리에 바싹 붙은 글자 때문에 말풍선 안쪽을 잘못 재지 않게)
        val strokes = if (lines.isEmpty()) BooleanArray(w * h) else componentsInside(wall, w, h, zone, null, around(w, h, lines, 0.12f, 0.3f), 0.85f)
        val rest = BooleanArray(w * h) { wall[it] && !strokes[it] }
        val mine = if (shared && lines.isNotEmpty()) around(w, h, lines, 0.35f, 0.9f) else null
        val inText = if (lines.isEmpty()) BooleanArray(w * h).also { fill(it, w, h, text) } else around(w, h, lines, 0f, 0f)
        val walls = inText.indices.count { inText[it] && wall[it] }
        // 글자 = 줄 자리의 획 + 글자 상자 안에 통째로 들어가는 획 덩어리들 (테두리·그림 선은 밖으로 이어져 있어 빠짐)
        fun rest(z: Box, full: BooleanArray?) = componentsInside(rest, w, h, z, full, mine)
        var full = if (dialogue) interior(if (lines.isEmpty()) wall else rest, w, h, text, unit, pageEdge) else null
        var more = full?.let { rest(zone, it) }
        // 글자 자리에 못 뗀 것이 많으면 말풍선이 아니라 그림 속 빈 곳을 잘못 잡은 것
        if (full != null && inText.indices.count { inText[it] && wall[it] && !strokes[it] && !more!![it] } > walls * 0.5f) { full = null; more = null }
        val open = full == null && !uniformRing(p, text, bg)
        if (open && !artText && !dialogue && !aside) return null
        if (more == null) more = rest(if (open) Box(text.l - 3 * unit, text.t - 3 * unit, text.r + 3 * unit, text.b + 3 * unit) else zone, null)
        for (i in more.indices) if (more[i]) strokes[i] = true
        val kept = inText.indices.count { inText[it] && strokes[it] }
        // 말풍선 테두리에 붙어 버린 글자: 줄 자리 안쪽만 잘라 지움
        if (dialogue && lines.isNotEmpty()) {
            val core = around(w, h, lines, -0.04f, 0f)
            val stuck = core.indices.count { core[it] && rest[it] && !strokes[it] }
            if (stuck > walls * 0.04f && stuck < walls * 0.5f) for (i in core.indices) if (core[i] && rest[i]) strokes[i] = true
        }
        val clean = walls > 0 && kept >= walls * (if (full == null) 0.85f else 0.05f) && (!open || walls < inText.count { it } * 0.6f)
        if (!clean) {
            // 바탕색으로는 못 떼어 냄 → 그림 위 흰 글씨·검은 글씨(내레이션)면 글자 색으로 골라 봄
            byColor(p, text, zone, lines, unit)?.let { (white, m) -> inpaint(p, m)
                // 세로 한 줄이면 한 글자씩 세로로 늘어서지 않게 옆으로 조금 넓힘 (외곽선을 두르므로 그림 위여도 읽힘)
                val need = (lines.maxOf { min(it.w, it.h) } * 3.2f).coerceAtMost(text.h * 0.5f)
                val side = max(0f, need - text.w) / 2
                return Erased(Box(max(0f, text.l - side), text.t, min(w.toFloat(), text.r + side), text.b), white, outline = true)
            }
            // 그래도 안 되면 대사만, 줄 자리를 둘레 색으로 메움
            if (!artText && !dialogue) return null
            inpaint(p, if (lines.isEmpty()) BooleanArray(w * h).also { fill(it, w, h, Box(text.l - 2 * unit, text.t - 2 * unit, text.r + 2 * unit, text.b + 2 * unit)) } else around(w, h, lines, 0.08f, 0.1f))
            return Erased(text, dark, outline = true)
        }
        val mask = dilate(strokes, w, h, max(2, (2.5f * unit).roundToInt()))
        // 테두리·그림 선 위는 안 칠함
        for (i in mask.indices) if (mask[i] && !strokes[i] && rest[i]) mask[i] = false
        // 바탕이 한 가지 색이면 그 색으로 깨끗이 칠함 (흐린 획 가장자리가 얼룩으로 번지지 않게), 아니면 주변으로 메움
        val around = BooleanArray(w * h).also { m -> if (open && lines.isNotEmpty()) around(w, h, lines, 0.2f, 0.2f).copyInto(m) else fill(m, w, h, zone) }
        if (mine != null) for (i in around.indices) if (!mine[i]) around[i] = false
        var near = 0
        var flat = 0
        for (i in around.indices) if (around[i] && !mask[i] && !wall[i] && (full == null || full[i])) { near++; if (dist(p.d[i], bg) <= 12) flat++ }
        if (flat >= near * 0.9f) {
            for (i in mask.indices) if (mask[i] || (!open && around[i] && !wall[i] && (full == null || full[i]))) p.d[i] = (255 shl 24) or bg
        } else inpaint(p, mask)
        // 말풍선 안쪽을 잘못 잰 것 같으면(원래 글자의 반도 안 됨) 원래 글자 자리에
        val layout = if (full != null) inscribed(full, w, h, text, shared)?.takeIf { it.area >= text.area * 0.5f } ?: text else widen(p, text, bg)
        return Erased(layout, dark, outline = open)
    }

    /** 흰(또는 검은) 글자의 획과 외곽선 자리. 글자 색인 점들이 줄 자리 안에 거의 다 따로 떨어져 있을 때만. 첫 값 = 흰 글자인지 */
    private fun byColor(p: Pixels, text: Box, zone: Box, lines: List<Box>, unit: Float): Pair<Boolean, BooleanArray>? {
        if (lines.isEmpty()) return null
        val core = around(p.w, p.h, lines, 0f, 0f)
        val near = around(p.w, p.h, lines, 0.12f, 0.3f)
        val size = core.count { it }
        return listOf(true, false).mapNotNull { white ->
            val on = BooleanArray(p.w * p.h) { val c = p.d[it]; if (white) minOf(r(c), g(c), b(c)) >= 190 else maxOf(r(c), g(c), b(c)) <= 70 }
            val all = core.indices.count { core[it] && on[it] }
            if (all < size * 0.08f || all > size * 0.6f) return@mapNotNull null
            val strokes = componentsInside(on, p.w, p.h, zone, null, near, 0.85f)
            val kept = core.indices.count { core[it] && strokes[it] }
            if (kept < all * 0.85f) null else Triple(white, strokes, kept / all.toFloat())
        }.maxByOrNull { it.third }?.let { (white, strokes, _) -> white to dilate(strokes, p.w, p.h, max(3, (min(text.w, text.h).coerceAtMost(lines.maxOf { min(it.w, it.h) }) * 0.16f + unit).roundToInt())) }
    }

    /** 글자 줄 둘레 (기운 줄은 기운 대로). 줄 끝의 「…」「！」 와 후리가나까지 들어가게 조금 넉넉히 */
    private fun around(w: Int, h: Int, lines: List<Box>, /** 줄 두께의 몇 배까지 옆으로 */ side: Float, /** 줄 끝으로 */ end: Float): BooleanArray {
        val m = BooleanArray(w * h)
        for (b in lines) {
            val bw = b.tilt?.w ?: b.w
            val bh = b.tilt?.h ?: b.h
            val thick = min(bw, bh)
            val rx = bw / 2 + thick * if (bw > bh) end else side
            val ry = bh / 2 + thick * if (bw > bh) side else end
            val c = kotlin.math.cos(b.tilt?.angle ?: 0f)
            val s = kotlin.math.sin(b.tilt?.angle ?: 0f)
            val reach = rx + ry
            for (y in max(0, (b.cy - reach).toInt())..min(h - 1, (b.cy + reach).toInt())) for (x in max(0, (b.cx - reach).toInt())..min(w - 1, (b.cx + reach).toInt())) {
                val dx = x - b.cx
                val dy = y - b.cy
                if (abs(dx * c + dy * s) <= rx && abs(dy * c - dx * s) <= ry) m[y * w + x] = true
            }
        }
        return m
    }

    /** 글자 상자 안에서 가장 흔한 색 = 바탕색 */
    private fun background(p: Pixels, t: Box): Int {
        val n = HashMap<Int, IntArray>()
        for (y in max(0, t.t.toInt() - 2) until min(p.h, t.b.toInt() + 2)) for (x in max(0, t.l.toInt() - 2) until min(p.w, t.r.toInt() + 2)) {
            val c = p.d[y * p.w + x]
            val a = n.getOrPut((r(c) shr 4 shl 8) or (g(c) shr 4 shl 4) or (b(c) shr 4)) { IntArray(4) }
            a[0]++; a[1] += r(c); a[2] += g(c); a[3] += b(c)
        }
        val a = n.values.maxByOrNull { it[0] } ?: return 0xFFFFFF
        return (a[1] / a[0] shl 16) or (a[2] / a[0] shl 8) or (a[3] / a[0])
    }

    private fun uniformRing(p: Pixels, t: Box, bg: Int): Boolean {
        val pad = max(3f, min(t.w, t.h) * 0.08f)
        var n = 0
        var ok = 0
        fun px(x: Float, y: Float) {
            val ix = x.toInt()
            val iy = y.toInt()
            if (ix !in 0 until p.w || iy !in 0 until p.h) return
            n++
            if (dist(p.d[iy * p.w + ix], bg) <= 38) ok++
        }
        for (i in 0..40) {
            val f = i / 40f
            px(t.l - pad + (t.w + 2 * pad) * f, t.t - pad); px(t.l - pad + (t.w + 2 * pad) * f, t.b + pad)
            px(t.l - pad, t.t - pad + (t.h + 2 * pad) * f); px(t.r + pad, t.t - pad + (t.h + 2 * pad) * f)
        }
        return n >= 20 && ok >= n * 0.8f
    }

    /** 말풍선 안쪽(글자 자리 포함). 테두리가 조금 뚫려 있으면 벽을 두껍게 해서 다시. 못 찾으면 null */
    private fun interior(wall: BooleanArray, w: Int, h: Int, text: Box, unit: Float, page: Edges): BooleanArray? {
        for (rad in listOf(0, (2 * unit).roundToInt(), (4 * unit).roundToInt(), (7 * unit).roundToInt())) {
            val thick = dilate(wall, w, h, rad)
            // 글자 획 안의 갇힌 흰 곳(ロ·口)이 아니라 가장 크게 이어진 곳을 씀
            val label = IntArray(w * h)
            val q = IntArray(w * h)
            var best = 0
            var size = 0
            var next = 0
            for (sy in text.t.toInt().coerceIn(0, h - 1)..text.b.toInt().coerceIn(0, h - 1)) for (sx in text.l.toInt().coerceIn(0, w - 1)..text.r.toInt().coerceIn(0, w - 1)) {
                val s = sy * w + sx
                if (thick[s] || label[s] != 0) continue
                next++
                var a = 0
                var e = 0
                fun add(i: Int) { if (!thick[i] && label[i] == 0) { label[i] = next; q[e++] = i } }
                add(s)
                while (a < e) {
                    val i = q[a++]
                    val x = i % w
                    if (x > 0) add(i - 1)
                    if (x < w - 1) add(i + 1)
                    if (i >= w) add(i - w)
                    if (i < w * (h - 1)) add(i + w)
                }
                if (e > size) { size = e; best = next }
            }
            var m = BooleanArray(w * h) { best != 0 && label[it] == best }
            if (size == 0) continue
            if (rad > 0) { m = dilate(m, w, h, rad); for (i in m.indices) if (wall[i]) m[i] = false }
            // 조각 가장자리에 많이 닿으면 밖으로 샌 것
            var edge = 0
            for (x in 0 until w) { if (!page.t && m[x]) edge++; if (!page.b && m[(h - 1) * w + x]) edge++ }
            for (y in 0 until h) { if (!page.l && m[y * w]) edge++; if (!page.r && m[y * w + w - 1]) edge++ }
            if (edge > (w + h) * 2 * 0.06f) continue
            // 바깥에서 닿지 않는 곳 = 안쪽 (글자 구멍까지)
            val pw = w + 2
            val block = BooleanArray(pw * (h + 2))
            for (y in 0 until h) for (x in 0 until w) block[(y + 1) * pw + x + 1] = m[y * w + x]
            val outside = flood(block, pw, h + 2, intArrayOf(0)).first
            val full = BooleanArray(w * h) { !outside[(it / w + 1) * pw + it % w + 1] }
            if (full.count { it } < text.area * 0.8f) continue
            return full
        }
        return null
    }

    private fun fill(m: BooleanArray, w: Int, h: Int, b: Box) {
        for (y in max(0, b.t.toInt()) until min(h, ceil(b.b).toInt())) for (x in max(0, b.l.toInt()) until min(w, ceil(b.r).toInt())) m[y * w + x] = true
    }

    private fun flood(wall: BooleanArray, w: Int, h: Int, seeds: IntArray): Pair<BooleanArray, Int> {
        val m = BooleanArray(w * h)
        val q = IntArray(w * h)
        var a = 0
        var e = 0
        fun add(i: Int) { if (!wall[i] && !m[i]) { m[i] = true; q[e++] = i } }
        for (s in seeds) add(s)
        while (a < e) {
            val i = q[a++]
            val x = i % w
            if (x > 0) add(i - 1)
            if (x < w - 1) add(i + 1)
            if (i >= w) add(i - w)
            if (i < w * (h - 1)) add(i + w)
        }
        return m to e
    }

    /** [zone] 안에 통째로 들어가는 벽 덩어리(획)만. [mine] 이 있으면 [share] 넘게 그 안에 든 것만 */
    private fun componentsInside(wall: BooleanArray, w: Int, h: Int, zone: Box, full: BooleanArray?, mine: BooleanArray? = null, share: Float = 0.5f): BooleanArray {
        val out = BooleanArray(w * h)
        val seen = BooleanArray(w * h)
        val q = IntArray(w * h)
        for (sy in max(0, zone.t.toInt()) until min(h, zone.b.toInt() + 1)) for (sx in max(0, zone.l.toInt()) until min(w, zone.r.toInt() + 1)) {
            val s = sy * w + sx
            if (!wall[s] || seen[s]) continue
            var a = 0
            var e = 0
            var ok = true
            seen[s] = true; q[e++] = s
            while (a < e) {
                val i = q[a++]
                val x = i % w
                val y = i / w
                if (x < zone.l - 1 || x > zone.r + 1 || y < zone.t - 1 || y > zone.b + 1 || (full != null && !full[i])) ok = false
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (wall[j] && !seen[j]) { seen[j] = true; q[e++] = j }
                }
            }
            if (ok && mine != null && (0 until e).count { mine[q[it]] } < e * share) ok = false
            if (ok) for (k in 0 until e) out[q[k]] = true
        }
        return out
    }

    private fun dilate(m: BooleanArray, w: Int, h: Int, rad: Int): BooleanArray {
        if (rad <= 0) return m.copyOf()
        val t = BooleanArray(w * h)
        val o = BooleanArray(w * h)
        fun line(src: BooleanArray, dst: BooleanArray, start: Int, step: Int, n: Int) {
            var last = -1_000_000
            for (k in 0 until n) { if (src[start + k * step]) last = k; if (k - last <= rad) dst[start + k * step] = true }
            last = 1_000_000
            for (k in n - 1 downTo 0) { if (src[start + k * step]) last = k; if (last - k <= rad) dst[start + k * step] = true }
        }
        for (y in 0 until h) line(m, t, y * w, 1, w)
        for (x in 0 until w) line(t, o, x, w, h)
        return o
    }

    /**
     * 말풍선 안쪽에 들어가는 큰 사각형: 여러 자리·모양을 대 보고 가장 넓은 것 (비스듬한 말풍선도 밖으로 안 나가게).
     * 한국어는 가로로 쓰니 너무 길쭉한 것은 덜 좋게, 가운데에서 먼 것도 덜 좋게 봄. [shared] 면 저마다 원래 자리 둘레에서만.
     */
    private fun inscribed(full: BooleanArray, w: Int, h: Int, text: Box, shared: Boolean): Box? {
        // 어느 사각형이든 바깥 점이 몇 개인지 바로 알 수 있게 누적 합
        val sum = IntArray((w + 1) * (h + 1))
        var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
        var sx = 0L; var sy = 0L; var n = 0
        for (y in 0 until h) for (x in 0 until w) {
            val on = full[y * w + x]
            sum[(y + 1) * (w + 1) + x + 1] = (if (on) 0 else 1) + sum[y * (w + 1) + x + 1] + sum[(y + 1) * (w + 1) + x] - sum[y * (w + 1) + x]
            if (on) { x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); sx += x; sy += y; n++ }
        }
        if (n == 0) return null
        val room = if (!shared) Box(x0.toFloat(), y0.toFloat(), x1 + 1f, y1 + 1f) else {
            val m = min(text.w, text.h) * 0.25f
            Box(max(x0.toFloat(), text.l - m), max(y0.toFloat(), text.t - m), min(x1 + 1f, text.r + m), min(y1 + 1f, text.b + m))
        }
        if (room.w < 8 || room.h < 8) return null
        val cx = if (shared) text.cx else sx.toFloat() / n
        val cy = if (shared) text.cy else sy.toFloat() / n
        var best: Box? = null
        var top = 0f
        for (i in 4..20) for (j in 4..20) {
            val bw = room.w * i / 20
            val bh = room.h * j / 20
            val size = min(bw, bh * 2.2f) * min(bh, bw * 1.6f)
            if (size <= top) continue
            for (u in -6..6) for (v in -6..6) {
                val l = (cx - bw / 2 + room.w * u / 20).roundToInt()
                val t = (cy - bh / 2 + room.h * v / 20).roundToInt()
                val r = (l + bw).roundToInt()
                val b = (t + bh).roundToInt()
                if (l < 0 || t < 0 || r > w || b > h || l < room.l - 1 || r > room.r + 1 || t < room.t - 1 || b > room.b + 1) continue
                val out = sum[b * (w + 1) + r] - sum[t * (w + 1) + r] - sum[b * (w + 1) + l] + sum[t * (w + 1) + l]
                // 둥근 모서리에 살짝 걸치는 것은 괜찮음
                if (out > bw * bh * 0.012f) continue
                val score = size * (1 - 0.06f * (abs(u) + abs(v)) / 2)
                if (score > top) { top = score; best = Box(l + bw * 0.03f, t + bh * 0.03f, r - bw * 0.03f, b - bh * 0.03f) }
            }
        }
        return best
    }

    /** 말풍선 없는 세로쓰기 글은 좁아서, 바탕이 고른 만큼 옆으로 넓힘 */
    private fun widen(p: Pixels, t: Box, bg: Int): Box {
        var l = t.l
        var r = t.r
        val goal = t.h * 0.8f
        fun clear(x: Int): Boolean {
            if (x !in 0 until p.w) return false
            var bad = 0
            var n = 0
            for (y in max(0, t.t.toInt()) until min(p.h, t.b.toInt())) { n++; if (dist(p.d[y * p.w + x], bg) > 38) bad++ }
            return n > 0 && bad <= n * 0.02f
        }
        var goL = true
        var goR = true
        while (r - l < goal && (goL || goR)) {
            if (goL) { if (clear(l.toInt() - 4)) l -= 1 else goL = false }
            if (goR) { if (clear(r.toInt() + 4)) r += 1 else goR = false }
        }
        return Box(l, t.t, r, t.b)
    }

    /** 가려진 곳([mask])을 주변 색으로 메움: 점점 작은 그림으로 평균을 내고 다시 키우면서 채움 */
    fun inpaint(p: Pixels, mask: BooleanArray) {
        var l = p.w; var t = p.h; var rr = -1; var bb = -1
        for (i in mask.indices) if (mask[i]) { l = min(l, i % p.w); rr = max(rr, i % p.w); t = min(t, i / p.w); bb = max(bb, i / p.w) }
        if (rr < 0) return
        val m = 24
        l = max(0, l - m); t = max(0, t - m); rr = min(p.w - 1, rr + m); bb = min(p.h - 1, bb + m)
        val w = rr - l + 1
        val h = bb - t + 1
        val sub = Pixels(w, h, IntArray(w * h) { p.d[(t + it / w) * p.w + l + it % w] })
        fillFromAround(sub, BooleanArray(w * h) { mask[(t + it / w) * p.w + l + it % w] })
        for (i in sub.d.indices) p.d[(t + i / w) * p.w + l + i % w] = sub.d[i]
    }

    private fun fillFromAround(p: Pixels, mask: BooleanArray) {
        class Lv(val w: Int, val h: Int, val a: FloatArray)
        val first = FloatArray(p.w * p.h * 4)
        for (i in p.d.indices) if (!mask[i]) {
            val c = p.d[i]
            first[i * 4] = r(c).toFloat(); first[i * 4 + 1] = g(c).toFloat(); first[i * 4 + 2] = b(c).toFloat(); first[i * 4 + 3] = 1f
        }
        val lv = mutableListOf(Lv(p.w, p.h, first))
        while (lv.last().w > 1 || lv.last().h > 1) {
            val s = lv.last()
            val nw = (s.w + 1) / 2
            val nh = (s.h + 1) / 2
            val a = FloatArray(nw * nh * 4)
            for (y in 0 until s.h) for (x in 0 until s.w) {
                val i = (y * s.w + x) * 4
                val j = (y / 2 * nw + x / 2) * 4
                for (c in 0..3) a[j + c] += s.a[i + c]
            }
            for (j in a.indices step 4) if (a[j + 3] > 1f) { val k = a[j + 3]; a[j] /= k; a[j + 1] /= k; a[j + 2] /= k; a[j + 3] = 1f }
            lv += Lv(nw, nh, a)
        }
        for (l in lv.size - 2 downTo 0) {
            val s = lv[l]
            val q = lv[l + 1]
            for (y in 0 until s.h) for (x in 0 until s.w) {
                val i = (y * s.w + x) * 4
                val k = s.a[i + 3]
                if (k >= 1f) continue
                val fx = max(0f, x / 2f - 0.25f)
                val fy = max(0f, y / 2f - 0.25f)
                val x0 = min(q.w - 1, fx.toInt())
                val y0 = min(q.h - 1, fy.toInt())
                val x1 = min(q.w - 1, x0 + 1)
                val y1 = min(q.h - 1, y0 + 1)
                val u = fx - fx.toInt()
                val v = fy - fy.toInt()
                for (c in 0..2) {
                    val m = (q.a[(y0 * q.w + x0) * 4 + c] * (1 - u) + q.a[(y0 * q.w + x1) * 4 + c] * u) * (1 - v) +
                        (q.a[(y1 * q.w + x0) * 4 + c] * (1 - u) + q.a[(y1 * q.w + x1) * 4 + c] * u) * v
                    s.a[i + c] += (1 - k) * m
                }
                s.a[i + 3] = 1f
            }
        }
        fun v(f: Float) = f.roundToInt().coerceIn(0, 255)
        for (i in p.d.indices) if (mask[i]) p.d[i] = (255 shl 24) or (v(first[i * 4]) shl 16) or (v(first[i * 4 + 1]) shl 8) or v(first[i * 4 + 2])
    }

    // ---- 줄바꿈·글자 크기 ----

    data class Fitted(val size: Float, val lines: List<String>)

    const val LINE = 1.2f

    /** [w]×[h] 에 들어가는 가장 큰 크기. [unit] = 글자 크기 1 일 때의 너비. 낱말은 되도록 안 쪼갬 */
    fun fit(text: String, w: Float, h: Float, maxSize: Float, unit: (String) -> Float): Fitted {
        fun find(breakWords: Boolean): Fitted? {
            var lo = 4f
            var hi = max(5f, maxSize)
            var best: Fitted? = null
            repeat(14) {
                val s = (lo + hi) / 2
                val l = wrap(text, w / s, breakWords, unit)
                if (l != null && l.size * s * LINE <= h) { best = Fitted(s, l); lo = s } else hi = s
            }
            return best
        }
        val whole = find(false)
        val cut = find(true)
        return when {
            // 낱말을 쪼개지 않아도 읽을 만한 크기면 그대로 (「그렇/군」 이 되지 않게)
            whole != null && (cut == null || whole.size >= cut.size * 0.62f || whole.size >= maxSize * 0.33f) -> whole
            cut != null -> cut
            else -> Fitted(4f, wrap(text, w / 4f, true, unit)!!)
        }
    }

    private fun wrap(text: String, width: Float, breakWords: Boolean, unit: (String) -> Float): List<String>? {
        val out = mutableListOf<String>()
        for (para in text.split('\n')) {
            var line = ""
            for (word in para.split(' ').filter { it.isNotEmpty() }) {
                val next = if (line.isEmpty()) word else "$line $word"
                if (unit(next) <= width) { line = next; continue }
                if (line.isNotEmpty()) out += line
                line = word
                if (unit(word) > width) {
                    if (!breakWords) return null
                    line = ""
                    for ((i, ch) in word.withIndex()) {
                        if (line.isNotEmpty() && unit(line + ch) > width) {
                            // 마지막 줄에 한 글자만 남지 않게 하나를 넘겨 줌
                            val last = word.drop(i).count(Char::isLetterOrDigit) == 1 && line.length >= 3 && unit(line.last() + word.substring(i)) <= width
                            out += if (last) line.dropLast(1) else line
                            line = if (last) line.takeLast(1) else ""
                        }
                        line += ch
                    }
                }
            }
            if (line.isNotEmpty()) out += line
        }
        return out.ifEmpty { listOf("") }
    }
}
