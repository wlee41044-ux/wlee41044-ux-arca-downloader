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

    data class Box(val l: Float, val t: Float, val r: Float, val b: Float, val cls: Int = TEXT_IN_BUBBLE, val score: Float = 1f, /** 조각 가장자리에 잘림 */ val cut: Boolean = false) {
        val w get() = r - l
        val h get() = b - t
        val cx get() = (l + r) / 2
        val cy get() = (t + b) / 2
        val area get() = max(0f, w) * max(0f, h)
        fun inter(o: Box) = max(0f, min(r, o.r) - max(l, o.l)) * max(0f, min(b, o.b) - max(t, o.t))
    }

    /** 번역할 글자 한 덩어리와 그것이 든 말풍선(없으면 null) */
    data class Item(val text: Box, val bubble: Box?, /** 같은 말풍선에 다른 덩어리도 있음 */ val shared: Boolean = false)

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

    /** 같은 말풍선에 나란히 붙어 있는 두 글 덩어리인지 (두 덩어리로 나뉜 한 대사 → 합쳐서 가운데에 넣음) */
    fun together(a: Item, b: Item): Boolean {
        if (a.bubble == null || a.bubble !== b.bubble) return false
        val x = a.text
        val y = b.text
        val gap = max(x.l, y.l) - min(x.r, y.r)
        val high = min(x.b, y.b) - max(x.t, y.t)
        return gap < min(x.w, y.w) * 0.6f && high > min(x.h, y.h) * 0.4f
    }

    fun union(a: Box, b: Box) = a.copy(l = min(a.l, b.l), t = min(a.t, b.t), r = max(a.r, b.r), b = max(a.b, b.b))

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

    /** 글자를 하나도 못 찾은 말풍선들 */
    fun emptyBubbles(boxes: List<Box>): List<Box> {
        val texts = boxes.filter { it.cls != BUBBLE }
        return boxes.filter { b -> b.cls == BUBBLE && texts.none { it.inter(b) > min(it.area, b.area) * 0.3f } }
    }

    /** 글자를 못 찾은 말풍선 [bubble] 안의 먹(획) 자리. 글자로 보기엔 너무 적거나 많으면 null */
    fun ink(p: Pixels, bubble: Box, pageWidth: Int, pageEdge: Edges = Edges()): Box? {
        val mid = Box(bubble.cx - bubble.w * 0.3f, bubble.cy - bubble.h * 0.3f, bubble.cx + bubble.w * 0.3f, bubble.cy + bubble.h * 0.3f)
        val bg = background(p, mid)
        val wall = BooleanArray(p.w * p.h) { dist(p.d[it], bg) > 38 }
        val full = interior(wall, p.w, p.h, mid, max(1f, pageWidth / 800f), pageEdge) ?: return null
        val strokes = componentsInside(wall, p.w, p.h, bubble, full)
        var l = p.w; var t = p.h; var rr = -1; var bb = -1; var n = 0
        for (i in strokes.indices) if (strokes[i]) { n++; l = min(l, i % p.w); rr = max(rr, i % p.w); t = min(t, i / p.w); bb = max(bb, i / p.w) }
        if (rr < 0) return null
        val box = Box(l.toFloat(), t.toFloat(), rr + 1f, bb + 1f)
        val share = n / box.area
        return box.takeIf { share in 0.05f..0.5f && min(it.w, it.h) >= pageWidth * 0.012f && it.area < bubble.area * 0.85f }
    }

    /**
     * 말풍선 [bubble] 안의 글자 획을 다 덮도록 그 안의 글자 상자 [texts] 를 넓힘.
     * 찾기 상자가 세로줄 몇 개·줄 윗부분만 잡으면 나머지 원문을 못 읽고 안 지워서 남았음 (재요청 캡처: 「まぐれな奴多くて…」「話は」).
     * 획은 말풍선 벽에 안 닿고 통째로 안에 든 것만, 가장 가까운 상자에 붙이되 상자 가까이(줄 간격쯤) 있는 것만 — 번져 가며 세 번.
     * 넓힌 상자끼리 겹치거나 말풍선을 거의 다 덮으면 그 상자는 원래대로.
     */
    fun cover(p: Pixels, bubble: Box, texts: List<Box>, pageWidth: Int, pageEdge: Edges = Edges()): List<Box> {
        if (texts.isEmpty()) return texts
        val mid = Box(bubble.cx - bubble.w * 0.3f, bubble.cy - bubble.h * 0.3f, bubble.cx + bubble.w * 0.3f, bubble.cy + bubble.h * 0.3f)
        val bg = background(p, mid)
        if (r(bg) + g(bg) + b(bg) < 3 * 150) return texts
        val wall = BooleanArray(p.w * p.h) { dist(p.d[it], bg) > 38 }
        val full = interior(wall, p.w, p.h, mid, max(1f, pageWidth / 800f), pageEdge) ?: return texts
        val strokes = componentsInside(wall, p.w, p.h, bubble, full)
        var out = texts
        repeat(3) {
            val g = out.map { floatArrayOf(it.l, it.t, it.r, it.b) }
            val reach = out.map { max(pageWidth * 0.012f, min(it.w, it.h) * 0.9f) }
            for (i in strokes.indices) {
                if (!strokes[i]) continue
                val x = i % p.w + 0.5f
                val y = i / p.w + 0.5f
                var best = -1
                var bd = Float.MAX_VALUE
                for ((k, t) in out.withIndex()) {
                    val d = max(max(t.l - x, x - t.r), max(t.t - y, y - t.b)).coerceAtLeast(0f)
                    if (d < bd) { bd = d; best = k }
                }
                if (bd == 0f || bd > reach[best]) continue
                val a = g[best]
                a[0] = min(a[0], x - 0.5f); a[1] = min(a[1], y - 0.5f); a[2] = max(a[2], x + 0.5f); a[3] = max(a[3], y + 0.5f)
            }
            out = out.mapIndexed { k, t -> t.copy(l = g[k][0], t = g[k][1], r = g[k][2], b = g[k][3]) }
        }
        return out.mapIndexed { k, grown ->
            val clash = out.withIndex().any { (j, o) -> j != k && grown.inter(o) > min(grown.area, o.area) * 0.15f && texts[k].inter(texts[j]) <= min(texts[k].area, texts[j].area) * 0.15f }
            if (clash || grown.area > bubble.area * 0.85f) texts[k] else grown
        }
    }

    /** 글자 덩어리마다 그것이 든 말풍선을 짝지음 */
    fun items(boxes: List<Box>): List<Item> {
        val bubbles = boxes.filter { it.cls == BUBBLE }
        val pairs = boxes.filter { it.cls != BUBBLE }.map { t ->
            t to bubbles.filter { it.inter(t) > t.area * 0.7f }.minByOrNull { it.area }
        }
        return pairs.map { (t, b) -> Item(t, b, shared = b != null && pairs.count { it.second === b } > 1) }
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
     * 안 지웠으면 null (원본 그대로 둠).
     */
    fun erase(p: Pixels, text: Box, dialogue: Boolean, shared: Boolean, pageWidth: Int, artText: Boolean, pageEdge: Edges = Edges()): Erased? {
        val w = p.w
        val h = p.h
        val unit = max(1f, pageWidth / 800f)
        val bg = background(p, text)
        val dark = (r(bg) * 299 + g(bg) * 587 + b(bg) * 114) / 1000 < 110
        val wall = BooleanArray(w * h) { dist(p.d[it], bg) > 38 }
        val full = if (dialogue) interior(wall, w, h, text, unit, pageEdge) else null
        if (full == null && !uniformRing(p, text, bg)) {
            if (!artText && !dialogue) return null
            // 바탕이 대체로 한 색이면 획만 지움 (테두리에 바싹 붙은 대사·일부만 그림에 걸친 글)
            val z = Box(text.l - 3 * unit, text.t - 3 * unit, text.r + 3 * unit, text.b + 3 * unit)
            val own = componentsInside(wall, w, h, z, null)
            val inBox = BooleanArray(w * h).also { fill(it, w, h, text) }
            val walls = inBox.indices.count { inBox[it] && wall[it] }
            val kept = inBox.indices.count { inBox[it] && own[it] }
            if (walls > 0 && walls < text.area * 0.5f && kept >= walls * (if (dialogue) 0.3f else 0.8f)) {
                inpaint(p, dilate(own, w, h, max(2, (2.5f * unit).roundToInt())))
                return Erased(widen(p, text, bg), dark, outline = true)
            }
            val pad = 2 * unit
            val mask = BooleanArray(w * h)
            fill(mask, w, h, Box(text.l - pad, text.t - pad, text.r + pad, text.b + pad))
            inpaint(p, mask)
            return Erased(text, dark, outline = true)
        }
        // 글자 = 글자 상자 안에 통째로 들어가는 획 덩어리들 (테두리·그림 선은 밖으로 이어져 있어 빠짐)
        val ex = max(3 * unit, min(text.w, text.h) * 0.18f)
        val zone = Box(text.l - ex, text.t - ex, text.r + ex, text.b + ex)
        val strokes = componentsInside(wall, w, h, zone, full)
        val mask = dilate(strokes, w, h, max(2, (2.5f * unit).roundToInt()))
        if (full != null) for (i in mask.indices) if (!full[i]) mask[i] = false
        if (mask.none { it }) return null
        // 바탕이 한 가지 색이면 그 색으로 깨끗이 칠함 (흐린 획 가장자리가 얼룩으로 번지지 않게), 아니면 주변으로 메움
        var near = 0
        var flat = 0
        val inZone = BooleanArray(w * h).also { fill(it, w, h, zone) }
        for (i in inZone.indices) if (inZone[i] && !mask[i] && !wall[i] && (full == null || full[i])) { near++; if (dist(p.d[i], bg) <= 12) flat++ }
        if (flat >= near * 0.9f) {
            for (i in mask.indices) if (mask[i] || (inZone[i] && !wall[i] && (full == null || full[i]))) p.d[i] = (255 shl 24) or bg
        } else inpaint(p, mask)
        val layout = if (full != null) inscribed(full, w, h, text, shared) else widen(p, text, bg)
        return Erased(layout, dark, outline = false)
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

    /** [zone] 안에 통째로 들어가는 벽 덩어리(획)만 */
    private fun componentsInside(wall: BooleanArray, w: Int, h: Int, zone: Box, full: BooleanArray?): BooleanArray {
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

    /** 말풍선 안쪽에 들어가는 큰 사각형. 글자가 하나면 말풍선 가운데, 여럿이면 저마다 원래 자리 가운데 */
    private fun inscribed(full: BooleanArray, w: Int, h: Int, text: Box, shared: Boolean): Box {
        var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
        var sx = 0L; var sy = 0L; var n = 0
        for (i in full.indices) if (full[i]) {
            val x = i % w
            val y = i / w
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
            sx += x; sy += y; n++
        }
        if (n == 0) return text
        fun inside(x: Float, y: Float): Boolean { val ix = x.roundToInt(); val iy = y.roundToInt(); return ix in 0 until w && iy in 0 until h && full[iy * w + ix] }
        fun fit(cx: Float, cy: Float, mw: Float, mh: Float): Box? {
            var s = 0.97f
            while (s > 0.3f) {
                val bw = mw * s
                val bh = mh * s
                var ok = 0
                for (k in 0..20) {
                    val f = k / 20f
                    if (inside(cx - bw / 2 + bw * f, cy - bh / 2)) ok++
                    if (inside(cx - bw / 2 + bw * f, cy + bh / 2)) ok++
                    if (inside(cx - bw / 2, cy - bh / 2 + bh * f)) ok++
                    if (inside(cx + bw / 2, cy - bh / 2 + bh * f)) ok++
                }
                if (ok >= 80) return Box(cx - bw * 0.47f, cy - bh * 0.47f, cx + bw * 0.47f, cy + bh * 0.47f)
                s -= 0.03f
            }
            return null
        }
        val bw = (x1 - x0 + 1).toFloat()
        val bh = (y1 - y0 + 1).toFloat()
        val mid = if (shared) null else fit(sx.toFloat() / n, sy.toFloat() / n, bw, bh)
        val own = fit(text.cx, text.cy, min(bw, max(text.w * 1.3f, text.h * 0.8f)), min(bh, text.h * 1.15f))
        return listOfNotNull(mid, own).maxByOrNull { it.area } ?: text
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

    /**
     * 세로쓰기 글을 가로 한 줄씩으로 다시 늘어놓음 (세로를 잘 못 읽는 글자 인식용). 세로쓰기가 아닌 것 같으면 null.
     * 세로줄 사이 틈으로 줄을 나누고, 줄 안에서는 빈 틈으로 글자를 나눠 오른쪽 줄부터 왼→오로 붙임.
     */
    fun horizontal(p: Pixels): Pixels? {
        val bg = background(p, Box(0f, 0f, p.w.toFloat(), p.h.toFloat()))
        fun ink(x: Int, y: Int) = dist(p.d[y * p.w + x], bg) > 70
        /** 획이 있는 구간들 */
        fun runs(n: Int, has: (Int) -> Boolean): MutableList<IntArray> {
            val out = mutableListOf<IntArray>()
            for (i in 0 until n) if (has(i)) { if (out.isNotEmpty() && out.last()[1] == i - 1) out.last()[1] = i else out += intArrayOf(i, i) }
            return out
        }
        fun gap(r: List<IntArray>) = if (r.size < 2) 0f else r.zipWithNext { a, b -> b[0] - a[1] - 1 }.average().toFloat()
        val cols = runs(p.w) { x -> (0 until p.h).any { ink(x, it) } }
        val rows = runs(p.h) { y -> (0 until p.w).any { ink(it, y) } }
        if (cols.isEmpty() || rows.isEmpty()) return null
        val width = cols.last()[1] - cols[0][0] + 1
        val height = rows.last()[1] - rows[0][0] + 1
        val vertical = if (cols.size == 1 || width * 2 < height) height > width * 1.5f else gap(cols) > gap(rows) * 1.15f
        if (!vertical) return null
        // 한 글자 안의 세로 틈(川 등)으로 나뉜 줄은 합침: 줄 너비의 중앙값보다 훨씬 좁은 것끼리
        val size = cols.maxOf { it[1] - it[0] + 1 }
        val lines = mutableListOf<IntArray>()
        for (c in cols) {
            val last = lines.lastOrNull()
            if (last != null && c[1] - last[0] + 1 <= size * 1.1f) last[1] = c[1] else lines += c.copyOf()
        }
        class Cell(val x0: Int, val y0: Int, val w: Int, val h: Int)
        val out = lines.reversed().map { c ->
            val segs = mutableListOf<IntArray>()
            for (r in runs(p.h) { y -> (c[0]..c[1]).any { ink(it, y) } }) {
                val last = segs.lastOrNull()
                if (last != null && r[1] - last[0] + 1 <= size * 1.1f) last[1] = r[1] else segs += r.copyOf()
            }
            segs.map { Cell(c[0], it[0], c[1] - c[0] + 1, it[1] - it[0] + 1) }
        }
        val pad = max(4, size / 4)
        val space = max(1, size / 8)
        val w = out.maxOf { l -> l.sumOf { it.w + space } } + pad * 2
        val rowH = out.maxOf { l -> l.maxOf { it.h } } + pad
        if (w.toLong() * rowH * out.size > 12_000_000) return null
        val q = Pixels(w, rowH * out.size + pad, IntArray(w * (rowH * out.size + pad)) { (255 shl 24) or bg })
        out.forEachIndexed { i, l ->
            var x = pad
            for (c in l) {
                val y = pad + i * rowH + (rowH - pad - c.h) / 2
                for (yy in 0 until c.h) for (xx in 0 until c.w) q.d[(y + yy) * w + x + xx] = p.d[(c.y0 + yy) * p.w + c.x0 + xx]
                x += c.w + space
            }
        }
        return q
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
            whole != null && (cut == null || whole.size >= cut.size * 0.62f) -> whole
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
                    for (ch in word) { if (line.isNotEmpty() && unit(line + ch) > width) { out += line; line = "" }; line += ch }
                }
            }
            if (line.isNotEmpty()) out += line
        }
        return out.ifEmpty { listOf("") }
    }

    // ---- 글자 읽기 (manga-ocr) ----

    /** 다음 글자: 점수가 가장 높은 것. 같은 3글자 묶음을 되풀이하게 되는 글자는 뺌 (모델 설정 no_repeat_ngram_size = 3) */
    fun nextToken(logits: FloatArray, offset: Int, size: Int, ids: List<Long>): Long {
        val banned = HashSet<Int>()
        if (ids.size >= 3) {
            val a = ids[ids.size - 2]
            val b = ids[ids.size - 1]
            for (i in 0..ids.size - 3) if (ids[i] == a && ids[i + 1] == b) banned += ids[i + 2].toInt()
        }
        var best = -1
        for (i in 0 until size) if (i !in banned && (best < 0 || logits[offset + i] > logits[offset + best])) best = i
        return best.toLong()
    }

    /** 고른 글자의 확률 (모델이 얼마나 확신하는지) */
    fun probability(logits: FloatArray, offset: Int, size: Int, id: Long): Float {
        val top = logits[offset + id.toInt()]
        var sum = 0.0
        for (i in 0 until size) sum += kotlin.math.exp((logits[offset + i] - top).toDouble())
        return (1 / sum).toFloat()
    }

    /** 번호 → 글자 (0~4 는 특수 기호) */
    fun detokenize(ids: List<Long>, vocab: List<String>): String =
        ids.filter { it >= 5 }.joinToString("") { vocab.getOrElse(it.toInt()) { "" }.removePrefix("##") }
            .replace(Regex("\\s+"), "").replace("．．．", "…").replace("...", "…").replace("・・・", "…")

    /** 글자가 하나도 없는 것(「……」「！？」)은 번역하지 않고 원본 그대로 */
    fun worthTranslating(s: String) = s.any { it.isLetter() && it != 'ー' }
}
