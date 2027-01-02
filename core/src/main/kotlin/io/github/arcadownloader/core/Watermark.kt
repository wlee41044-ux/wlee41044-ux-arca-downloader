package io.github.arcadownloader.core

import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 퍼온 사이트가 쪽마다 같은 자리에 찍은 워터마크 찾기·지우기 (계산 부분. 모델은 [Filler] 로 받음).
 * 만화 그림은 쪽마다 다르고 워터마크는 그대로인 점을 이용해, **여러 쪽에서 되풀이되는 윤곽선**만 찾음.
 * 한두 쪽에만 있는 것은 찾지도 지우지도 않음.
 */
object Watermark {
    /** 이보다 적은 책에서는 되풀이되는지 알 수 없음 */
    const val MIN_PAGES = 6
    /** 찾을 때 보는 쪽 수 */
    const val SAMPLE = 24
    /** 모델이 보는 네모의 한 변 */
    const val SIDE = 512
    private const val TILE = 400
    private const val EDGE = 24

    /** 밝기만 있는 쪽 (w×h) */
    class Gray(val w: Int, val h: Int, val v: ByteArray) { fun at(x: Int, y: Int) = v[y * w + x].toInt() and 255 }

    /** 찾은 표시. 자리는 [ax],[ay](0 왼쪽·위, 1 가운데, 2 오른쪽·아래)에서 잰 [x],[y] (줄인 그림 기준, [k] 배가 실제) */
    class Mark(val ax: Int, val ay: Int, val x: Int, val y: Int, val w: Int, val h: Int, val k: Int, /** 본 쪽 중 있던 비율(%) */ val share: Int, val mask: BooleanArray, /** x, y, 방향 차례 */ val edges: IntArray) {
        fun left(pageW: Int) = x + pageW / k * ax / 2
        fun top(pageH: Int) = y + pageH / k * ay / 2
    }

    /** 가린 곳(1)을 채움. 그림은 RGB 차례 0~1, 크기 3×[SIDE]×[SIDE]. 결과도 같은 꼴 */
    fun interface Filler { fun fill(rgb: FloatArray, hole: FloatArray): FloatArray }

    /** 찾을 때 볼 쪽 고르기: 책 전체에서 고르게 */
    fun sample(pages: Int): List<Int> = if (pages <= SAMPLE) (0 until pages).toList() else (0 until SAMPLE).map { (it * (pages - 1L) / (SAMPLE - 1)).toInt() }.distinct()

    /** 큰 쪽은 줄여서 봄 */
    fun scale(maxSide: Int) = max(1, (maxSide + 1999) / 2000)

    fun gray(p: Picture, k: Int): Gray {
        val w = p.w / k; val h = p.h / k
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val row = p.read(0, y * k, w * k, k)
            for (x in 0 until w) {
                var s = 0
                for (j in 0 until k) for (i in 0 until k) { val c = row[j * w * k + x * k + i]; s += ((c shr 16 and 255) * 77 + (c shr 8 and 255) * 151 + (c and 255) * 28) shr 8 }
                out[y * w + x] = (s / (k * k)).toByte()
            }
        }
        return Gray(w, h, out)
    }

    /** 윤곽선 방향 1~4 (약하면 0) */
    private fun dir(g: Gray, x: Int, y: Int, least: Int): Int {
        if (x < 1 || y < 1 || x >= g.w - 1 || y >= g.h - 1) return 0
        val dx = g.at(x + 1, y) - g.at(x - 1, y); val dy = g.at(x, y + 1) - g.at(x, y - 1)
        if (max(abs(dx), abs(dy)) < least) return 0
        return if (abs(dx) >= abs(dy)) (if (dx > 0) 1 else 2) else if (dy > 0) 3 else 4
    }

    /** [load] = i번째로 볼 쪽 (못 읽었으면 null). [k] = [scale] 로 줄인 배수 */
    fun find(n: Int, k: Int, load: (Int) -> Gray?): List<Mark> {
        if (n < MIN_PAGES) return emptyList()
        val sizes = (0 until n).mapNotNull { i -> load(i)?.let { it.w to it.h } }
        if (sizes.size < MIN_PAGES) return emptyList()
        // 크기가 거의 같으면 기준 하나로 충분, 제각각이면 구석·가운데마다
        val same = sizes.groupingBy { it }.eachCount().values.max() >= sizes.size * 0.8
        val anchors = if (same) listOf(0 to 0) else listOf(2 to 2, 0 to 2, 1 to 2, 2 to 0, 0 to 0, 1 to 0, 1 to 1)
        val w = if (same) sizes.maxOf { it.first } else sizes.map { it.first }.sorted()[sizes.size / 2]
        val h = if (same) sizes.maxOf { it.second } else sizes.map { it.second }.sorted()[sizes.size / 2]
        val found = mutableListOf<Mark>()
        // 모든 쪽에 있는 것, 그리고 왼쪽·오른쪽 쪽에 번갈아 있는 것
        val groups = listOf((0 until n).toList()) + if (n >= 12) listOf((0 until n step 2).toList(), (1 until n step 2).toList()) else emptyList()
        for (group in groups) for ((ax, ay) in anchors) for (m in at(group.size, k, w, h, ax, ay) { load(group[it]) }) {
            // 같은 표시가 다른 기준에서도 잡히면 더 많은 쪽에서 맞는 쪽만
            val twin = found.firstOrNull { o -> overlap(o, m, w * k, h * k) }
            if (twin == null) found += m else if (m.share > twin.share) { found -= twin; found += m }
        }
        return found.sortedByDescending { it.share }.take(8)
    }

    /** 그림 윤곽선이 우연히 겹친 것이 거의 안 섞이는 쪽 수 ([p] = 한 점이 한 방향 윤곽선일 확률) */
    internal fun need(pages: Int, p: Double, chance: Double = 2e-5, least: Double = 0.6): Int {
        var c = (pages * least + 0.999).toInt()
        fun tail(c: Int): Double { var sum = 0.0; var comb = 1.0; for (j in 0..pages) { if (j > 0) comb = comb * (pages - j + 1) / j; if (j >= c) sum += comb * Math.pow(p, j.toDouble()) * Math.pow(1 - p, (pages - j).toDouble()) }; return sum }
        while (c < pages && tail(c) > chance) c++
        return c
    }

    private fun overlap(a: Mark, b: Mark, w: Int, h: Int): Boolean {
        val ix = min(a.left(w) + a.w, b.left(w) + b.w) - max(a.left(w), b.left(w)); val iy = min(a.top(h) + a.h, b.top(h) + b.h) - max(a.top(h), b.top(h))
        return ix > 0 && iy > 0 && ix.toLong() * iy * 3 > min(a.w.toLong() * a.h, b.w.toLong() * b.h)
    }

    private fun at(n: Int, k: Int, w: Int, h: Int, ax: Int, ay: Int, load: (Int) -> Gray?): List<Mark> {
        // 쪽 좌표 = 기준점 + 창 좌표 + (ox, oy)
        val ox = -w * ax / 2; val oy = -h * ay / 2
        val count = Array(4) { ByteArray(w * h) }
        var pages = 0; var strong = 0L
        for (i in 0 until n) {
            val g = load(i) ?: continue
            pages++
            val sx = g.w * ax / 2 + ox; val sy = g.h * ay / 2 + oy
            for (y in max(0, -sy) until min(h, g.h - sy)) for (x in max(0, -sx) until min(w, g.w - sx)) {
                val d = dir(g, x + sx, y + sy, EDGE)
                if (d > 0) { count[d - 1][y * w + x]++; strong++ }
            }
        }
        if (pages < 5) return emptyList()
        val p = strong / 4.0 / pages / (w.toDouble() * h) * 1.5
        val need = need(pages, p); val soft = need(pages, p, 1e-3, 0.5)
        // 확실한 것(edge)과, 그 옆에 있을 때만 믿는 것(weak: 반투명이라 군데군데 안 보이는 글자)
        val edge = ByteArray(w * h); val weak = ByteArray(w * h)
        for (d in 0..3) for (i in edge.indices) if (count[d][i] >= soft && (weak[i].toInt() == 0 || count[d][i] > count[weak[i] - 1][i])) weak[i] = (d + 1).toByte()
        for (i in edge.indices) if (weak[i] > 0 && count[weak[i] - 1][i] >= need) edge[i] = weak[i]
        // 칸 테두리처럼 길고 곧은 선은 빼고 묶음
        val long = max(60, w / 12)
        val straight = BooleanArray(w * h)
        fun runs(outer: Int, inner: Int, at: (Int, Int) -> Int) { for (a in 0 until outer) { var s = 0; while (s < inner) { var e = s; while (e < inner && edge[at(a, e)] > 0) e++; if (e - s >= long) for (q in s until e) straight[at(a, q)] = true; s = e + 1 } } }
        runs(h, w) { y, x -> y * w + x }; runs(w, h) { x, y -> y * w + x }
        val marks = mutableListOf<Mark>()
        for (c in clusters(w, h, max(8, w / 70)) { edge[it] > 0 && !straight[it] }) {
            if (c.size < 60) continue
            var l = c.minOf { it % w }; var r = c.maxOf { it % w }; var t = c.minOf { it / w }; var b = c.maxOf { it / w }
            // 칸 모서리: 윤곽선이 몇 줄에만 몰려 있음 (글자는 고르게 퍼짐)
            val cols = c.groupingBy { it % w }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key }.toSet()
            val rows = c.groupingBy { it / w }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key }.toSet()
            if (c.count { it % w in cols || it / w in rows } > c.size * 0.7) continue
            if (r - l < 16 || b - t < 6 || (r - l).toLong() * (b - t) > w.toLong() * h * 2 / 5) continue
            // 옆으로 이어지는 흐린 글자까지
            for (again in 0..3) {
                val side = (b - t) * 3 / 2; val x0 = max(0, l - side); val x1 = min(w - 1, r + side); val y0 = max(0, t - 4); val y1 = min(h - 1, b + 4)
                val more = clusters(w, h, 6, x0, y0, x1, y1) { weak[it] > 0 && !straight[it] }.filter { q -> q.size >= 12 }
                if (more.isEmpty()) break
                val a = more.minOf { q -> q.minOf { it % w } }; val z = more.maxOf { q -> q.maxOf { it % w } }
                if (a >= l && z <= r) break
                l = min(l, a); r = max(r, z)
            }
            // 글자를 둘러싼 네모 칸의 테두리 (칸이 통째로 가까이 있을 때만)
            val reach = max(10, (b - t))
            val zl = max(0, l - reach); val zr = min(w - 1, r + reach); val zt = max(0, t - reach); val zb = min(h - 1, b + reach)
            for (line in clusters(w, h, 1, zl, zt, zr, zb) { straight[it] }) {
                val a = line.minOf { it % w }; val z = line.maxOf { it % w }; val u = line.minOf { it / w }; val v = line.maxOf { it / w }
                if (a > zl && z < zr && u > zt && v < zb) { l = min(l, a); r = max(r, z); t = min(t, u); b = max(b, v) }
            }
            l = max(0, l - 6); t = max(0, t - 6); r = min(w - 1, r + 6); b = min(h - 1, b + 6)
            shape(n, pages, k, w, l, t, r - l + 1, b - t + 1, ax, ay, ox, oy, weak, load)?.let { m -> if (marks.none { overlap(it, m, w * k, h * k) }) marks += m }
        }
        return marks
    }

    /** 참인 점을 [gap] 안의 것끼리 묶음 */
    private fun clusters(w: Int, h: Int, gap: Int, l: Int = 0, t: Int = 0, r: Int = w - 1, b: Int = h - 1, on: (Int) -> Boolean): List<List<Int>> {
        // gap 크기 칸으로 나눠 붙은 칸끼리 이음
        val cw = (r - l) / gap + 1; val ch = (b - t) / gap + 1
        val cells = arrayOfNulls<MutableList<Int>>(cw * ch)
        for (y in t..b) for (x in l..r) if (on(y * w + x)) { val c = (y - t) / gap * cw + (x - l) / gap; (cells[c] ?: mutableListOf<Int>().also { cells[c] = it }) += y * w + x }
        val seen = BooleanArray(cells.size); val out = mutableListOf<List<Int>>()
        for (s in cells.indices) {
            if (cells[s] == null || seen[s]) continue
            val stack = ArrayDeque(listOf(s)); seen[s] = true
            val all = mutableListOf<Int>()
            while (stack.isNotEmpty()) {
                val c = stack.removeLast(); all += cells[c]!!
                for (j in -1..1) for (i in -1..1) { val x = c % cw + i; val y = c / cw + j; if (x in 0 until cw && y in 0 until ch) { val q = y * cw + x; if (!seen[q] && cells[q] != null) { seen[q] = true; stack += q } } }
            }
            out += all
        }
        return out
    }

    /** 찾은 네모 안에서 지울 점 정하기: 되풀이되는 윤곽선 + 그 안쪽에서 쪽마다 거의 안 바뀌는 점 */
    private fun shape(n: Int, pages: Int, k: Int, w: Int, l: Int, t: Int, mw: Int, mh: Int, ax: Int, ay: Int, ox: Int, oy: Int, edge: ByteArray, load: (Int) -> Gray?): Mark? {
        val list = mutableListOf<Int>()
        for (y in 0 until mh) for (x in 0 until mw) { val d = edge[(t + y) * w + l + x].toInt(); if (d > 0) { list += x; list += y; list += d } }
        val draft = Mark(ax, ay, l + ox, t + oy, mw, mh, k, 0, BooleanArray(0), list.toIntArray())
        val crops = mutableListOf<ByteArray>()
        for (i in 0 until n) {
            val g = load(i) ?: continue
            val sx = g.w * ax / 2 + ox + l; val sy = g.h * ay / 2 + oy + t
            if (sx < 0 || sy < 0 || sx + mw > g.w || sy + mh > g.h || match(draft, g, sx, sy) < SEEN) continue
            crops += ByteArray(mw * mh) { g.v[(sy + it / mw) * g.w + sx + it % mw] }
        }
        if (crops.size < 4 || crops.size < pages * 0.6) return null
        // 점마다 쪽끼리 얼마나 다른지 (가운뎃값에서 벗어난 정도의 가운뎃값)
        val spread = IntArray(mw * mh); val line = IntArray(crops.size)
        for (i in spread.indices) {
            for (c in crops.indices) line[c] = crops[c][i].toInt() and 255
            line.sort(); val m = line[line.size / 2]
            for (c in line.indices) line[c] = abs(line[c] - m)
            line.sort(); spread[i] = line[line.size * 3 / 4]
        }
        val ring = (0 until mw * mh).filter { val x = it % mw; val y = it / mw; x < 4 || y < 4 || x >= mw - 4 || y >= mh - 4 }.map { spread[it] }.sorted()
        val calm = max(10, ring[ring.size / 2] * 6 / 10)
        val wall = BooleanArray(mw * mh)
        for (i in 0 until list.size step 3) for (j in -1..1) for (q in -1..1) { val x = list[i] + q; val y = list[i + 1] + j; if (x in 0 until mw && y in 0 until mh) wall[y * mw + x] = true }
        // 바깥에서 윤곽선을 안 넘고 닿는 곳은 밑그림
        val out = BooleanArray(mw * mh); val stack = ArrayDeque<Int>()
        for (i in out.indices) { val x = i % mw; val y = i / mw; if ((x == 0 || y == 0 || x == mw - 1 || y == mh - 1) && !wall[i]) { out[i] = true; stack += i } }
        while (stack.isNotEmpty()) { val i = stack.removeLast(); val x = i % mw; val y = i / mw
            for ((a, b) in listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) if (a in 0 until mw && b in 0 until mh) { val q = b * mw + a; if (!out[q] && !wall[q]) { out[q] = true; stack += q } } }
        val raw = BooleanArray(mw * mh) { wall[it] || (!out[it] && spread[it] <= calm) }
        return Mark(ax, ay, l + ox, t + oy, mw, mh, k, crops.size * 100 / pages, grow(close(raw, mw, mh, (mh / 12).coerceIn(1, 7)), mw, mh, 3), draft.edges)
    }

    /** 굵은 글자의 획 안쪽처럼 좁은 틈 메우기 */
    private fun close(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val pw = w + 2 * r; val ph = h + 2 * r
        val big = BooleanArray(pw * ph); for (y in 0 until h) for (x in 0 until w) big[(y + r) * pw + x + r] = m[y * w + x]
        val wide = grow(big, pw, ph, r)
        val back = grow(BooleanArray(pw * ph) { !wide[it] }, pw, ph, r)
        return BooleanArray(w * h) { m[it] || !back[(it / w + r) * pw + it % w + r] }
    }

    private fun grow(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val a = BooleanArray(w * h) { i -> val y = i / w; val x = i % w; (max(0, x - r)..min(w - 1, x + r)).any { m[y * w + it] } }
        return BooleanArray(w * h) { i -> val y = i / w; val x = i % w; (max(0, y - r)..min(h - 1, y + r)).any { a[it * w + x] } }
    }

    /** 이만큼 윤곽선이 맞으면 그 쪽에 있는 것으로 봄 */
    private const val SEEN = 0.4f

    private fun match(m: Mark, g: Gray, sx: Int, sy: Int): Float {
        var hit = 0; var all = 0
        val step = 3 * max(1, m.edges.size / 3 / 1500)
        for (i in 0 until m.edges.size step step) { all++; if (dir(g, sx + m.edges[i], sy + m.edges[i + 1], 14) == m.edges[i + 2]) hit++ }
        return if (all == 0) 0f else hit.toFloat() / all
    }

    /** 이 쪽에서 표시가 있는 자리(줄인 그림 기준). 없으면 null */
    fun locate(m: Mark, g: Gray): Pair<Int, Int>? {
        var best = SEEN; var at: Pair<Int, Int>? = null
        val x0 = m.x + g.w * m.ax / 2; val y0 = m.y + g.h * m.ay / 2
        for (dy in -3..3) for (dx in -3..3) {
            val s = match(m, g, x0 + dx, y0 + dy) - (abs(dx) + abs(dy)) * 0.002f
            if (s > best) { best = s; at = x0 + dx to y0 + dy }
        }
        return at
    }

    /** [marks] 중 이 쪽에 있는 것을 지움. 바뀐 네모를 [write] 로 돌려줌. 지운 개수 */
    fun clean(page: Picture, marks: List<Mark>, write: (x: Int, y: Int, w: Int, h: Int, px: IntArray) -> Unit, filler: () -> Filler): Int {
        if (marks.isEmpty()) return 0
        val g = gray(page, marks[0].k)
        var done = 0
        for (m in marks) { val (x, y) = locate(m, g) ?: continue; erase(page, m, x * m.k, y * m.k, write, filler); done++ }
        return done
    }

    private fun erase(page: Picture, m: Mark, mx: Int, my: Int, write: (Int, Int, Int, Int, IntArray) -> Unit, filler: () -> Filler) {
        val pad = SIDE / 2
        val l = max(0, mx - pad); val t = max(0, my - pad)
        val w = min(page.w, mx + m.w * m.k + pad) - l; val h = min(page.h, my + m.h * m.k + pad) - t
        if (w < 8 || h < 8) return
        val px = page.read(l, t, w, h)
        val hole = BooleanArray(w * h)
        for (y in 0 until m.h * m.k) for (x in 0 until m.w * m.k) if (m.mask[y / m.k * m.w + x / m.k]) { val a = mx + x - l; val b = my + y - t; if (a in 0 until w && b in 0 until h) hole[b * w + a] = true }
        // 1) 둘레가 한 가지 색이면 그 색으로 (작은 칸마다 따로)
        val was = hole.copyOf()
        for (part in hole.indices.filter { hole[it] }.groupBy { it / w / 24 * 10000 + it % w / 24 }.values) {
            // 둘레 10점까지의 밑그림. 선이 하나라도 지나가면 단색이 아님
            val pl = part.minOf { it % w }; val pr = part.maxOf { it % w }; val pt = part[0] / w; val pb = part.last() / w
            val ring = mutableListOf<Int>()
            for (y in max(0, pt - 10)..min(h - 1, pb + 10)) for (x in max(0, pl - 10)..min(w - 1, pr + 10)) if (!was[y * w + x]) ring += y * w + x
            if (ring.size < 60) continue
            val c = IntArray(3); var flat = true
            for (s in 0..2) {
                val v = ring.map { px[it] shr (16 - 8 * s) and 255 }.sorted(); val cut = v.size / 20
                if (v[v.size - 1 - cut] - v[cut] > 12 || v.last() - v[0] > 70) { flat = false; break }
                c[s] = v[v.size / 2]
            }
            if (flat) for (i in part) { px[i] = (255 shl 24) or (c[0] shl 16) or (c[1] shl 8) or c[2]; hole[i] = false }
        }
        // 2) 나머지는 모델로 조금씩 (먼저 채운 곳을 보고 이어 감)
        val rest = hole.indices.filter { hole[it] }
        val x0 = rest.minOfOrNull { it % w } ?: w
        var ty = if (rest.isEmpty()) h else rest[0] / w
        while (ty < h) { var tx = x0; while (tx < w) {
            var a = w; var b = h; var c = -1; var d = -1
            for (y in ty until min(h, ty + TILE)) for (x in tx until min(w, tx + TILE)) if (hole[y * w + x]) { a = min(a, x); b = min(b, y); c = max(c, x); d = max(d, y) }
            if (c >= 0) patch(px, hole, w, h, tx, ty, ((a + c) / 2 - SIDE / 2).coerceIn(0, max(0, w - SIDE)), ((b + d) / 2 - SIDE / 2).coerceIn(0, max(0, h - SIDE)), filler())
            tx += TILE }; ty += TILE }
        write(l, t, w, h, px)
    }

    private fun patch(px: IntArray, hole: BooleanArray, w: Int, h: Int, tx: Int, ty: Int, ox: Int, oy: Int, filler: Filler) {
        val n = SIDE * SIDE; val rgb = FloatArray(n * 3); val mask = FloatArray(n)
        var tint = 0L; var seen = 0
        for (y in 0 until SIDE) for (x in 0 until SIDE) {
            val i = y * SIDE + x; val q = min(h - 1, oy + y) * w + min(w - 1, ox + x); val c = px[q]
            val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            if (hole[q]) mask[i] = 1f else { rgb[i] = r / 255f; rgb[n + i] = g / 255f; rgb[2 * n + i] = b / 255f; tint += max(r, max(g, b)) - min(r, min(g, b)); seen++ }
        }
        val out = filler.fill(rgb, mask)
        val grayPage = seen > 0 && tint / seen < 4
        for (y in max(ty, oy) until min(min(h, ty + TILE), oy + SIDE)) for (x in max(tx, ox) until min(min(w, tx + TILE), ox + SIDE)) {
            val q = y * w + x
            if (!hole[q]) continue
            val i = (y - oy) * SIDE + x - ox
            var r = (out[i] * 255).toInt().coerceIn(0, 255); var g = (out[n + i] * 255).toInt().coerceIn(0, 255); var b = (out[2 * n + i] * 255).toInt().coerceIn(0, 255)
            if (grayPage) { val v = (r * 77 + g * 151 + b * 28) shr 8; r = v; g = v; b = v }
            px[q] = (255 shl 24) or (r shl 16) or (g shl 8) or b; hole[q] = false
        }
    }

    // ---- 찾은 것을 파일로 ----
    fun save(marks: List<Mark>, out: DataOutputStream) {
        out.writeInt(1); out.writeInt(marks.size)
        for (m in marks) {
            for (v in listOf(m.ax, m.ay, m.x, m.y, m.w, m.h, m.k, m.share)) out.writeInt(v)
            out.write(ByteArray(m.mask.size) { if (m.mask[it]) 1 else 0 })
            out.writeInt(m.edges.size); for (e in m.edges) out.writeShort(e)
        }
    }

    fun load(input: DataInputStream): List<Mark> {
        if (input.readInt() != 1) return emptyList()
        return List(input.readInt()) {
            val v = IntArray(8) { input.readInt() }
            val mask = ByteArray(v[4] * v[5]).also { b -> input.readFully(b) }
            Mark(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], BooleanArray(mask.size) { i -> mask[i] > 0 }, IntArray(input.readInt()) { input.readShort().toInt() })
        }
    }
}
