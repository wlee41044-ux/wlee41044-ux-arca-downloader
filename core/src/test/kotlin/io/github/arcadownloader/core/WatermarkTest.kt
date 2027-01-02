package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Random

class WatermarkTest {
    private class Page(val w: Int, val h: Int, val px: IntArray) {
        val picture = Picture(w, h) { x, y, cw, ch -> IntArray(cw * ch) { px[(y + it / cw) * w + x + it % cw] } }
        fun box(x: Int, y: Int, bw: Int, bh: Int, c: Int) { for (b in y until y + bh) for (a in x until x + bw) if (a in 0 until w && b in 0 until h) px[b * w + a] = c }
    }
    private val white = 0xFFFFFFFF.toInt(); private val black = 0xFF000000.toInt()

    /** 쪽마다 다른 그림 (아래 [clear] 줄은 흰 여백) */
    private fun page(seed: Int, w: Int = 400, h: Int = 600, clear: Int = 0): Page {
        val r = Random(seed.toLong()); val p = Page(w, h, IntArray(w * h) { white })
        repeat(60) { val g = r.nextInt(256); p.box(r.nextInt(w), r.nextInt(h), 10 + r.nextInt(70), 10 + r.nextInt(70), (255 shl 24) or g * 0x10101) }
        if (clear > 0) p.box(0, h - clear, w, clear, white)
        return p
    }
    /** 글자처럼 생긴 표시 */
    private fun stamp(p: Page, x: Int, y: Int) { for (i in 0 until 10) { p.box(x + i * 12, y, 3, 18, black); p.box(x + i * 12, y + (i % 3) * 7, 9, 3, black); if (i % 2 == 0) p.box(x + i * 12 + 6, y + 4, 3, 14, black) } }
    private fun find(pages: List<Page>): List<Watermark.Mark> { val g = pages.map { Watermark.gray(it.picture, 1) }; return Watermark.find(g.size, 1) { g[it] } }
    private fun clean(p: Page, marks: List<Watermark.Mark>, filler: () -> Watermark.Filler = { error("모델이 필요 없음") }) =
        Watermark.clean(p.picture, marks, { x, y, w, h, px -> for (i in px.indices) p.px[(y + i / w) * p.w + x + i % w] = px[i] }, filler)

    @Test fun `같은 자리에 되풀이되는 것만 찾음`() {
        val m = find(List(12) { page(it).also { p -> stamp(p, 250, 560) } }).single()
        assertTrue(m.x in 235..250 && m.y in 545..560 && m.w in 110..150)
        assertTrue(find(List(12) { page(it) }).isEmpty())
    }

    @Test fun `쪽마다 자리나 크기가 다른 검은 칸은 표시가 아님`() {
        val r = Random(5)
        assertTrue(find(List(24) { page(it).also { p -> p.box(150 + r.nextInt(80), 250 + r.nextInt(80), 30 + r.nextInt(60), 8 + r.nextInt(12), black) } }).isEmpty())
    }

    @Test fun `칸 테두리는 표시가 아님`() {
        assertTrue(find(List(12) { page(it).also { p -> p.box(20, 20, 360, 3, black); p.box(20, 20, 3, 300, black); p.box(20, 320, 200, 3, black) } }).isEmpty())
    }

    @Test fun `번갈아 찍힌 것과 크기가 다른 쪽`() {
        val two = find(List(16) { page(it).also { p -> stamp(p, if (it % 2 == 0) 20 else 260, 560) } })
        assertEquals(2, two.size)
        val sizes = List(12) { i -> page(i, 400 + i % 4 * 10, 600 + i % 3 * 12).also { stamp(it, it.w - 140, it.h - 40) } }
        val m = find(sizes)
        assertTrue(sizes.all { p -> m.any { Watermark.locate(it, Watermark.gray(p.picture, 1)) != null } })
    }

    @Test fun `흰 여백의 것은 모델 없이 깨끗이, 없는 쪽은 그대로`() {
        val marks = find(List(12) { page(it, clear = 60).also { p -> stamp(p, 250, 560) } })
        val p = page(99, clear = 60); val before = p.px.copyOf()
        assertEquals(0, clean(p, marks)); assertTrue(p.px.contentEquals(before))
        stamp(p, 250, 560)
        assertEquals(1, clean(p, marks)); assertTrue(p.px.contentEquals(before))
    }

    @Test fun `그림 위의 것은 모델이 채우고 나머지는 그대로`() {
        val marks = find(List(12) { page(it).also { p -> stamp(p, 150, 300) } })
        val p = page(7); for (i in p.px.indices) if (i % 3 == 0) p.px[i] = black
        val clean = p.px.copyOf(); stamp(p, 150, 300); val before = p.px.copyOf()
        var asked = 0
        clean(p, marks) { Watermark.Filler { rgb, hole -> asked++; assertTrue(hole.any { it > 0 }); FloatArray(rgb.size) { 0.5f } } }
        assertTrue(asked > 0)
        for (i in p.px.indices) if (p.px[i] != before[i]) assertTrue(i % 400 in 130..290 && i / 400 in 280..340)
        assertTrue(p.px.indices.none { before[it] != clean[it] && p.px[it] == before[it] })
    }

    @Test fun `적은 쪽수·저장하고 읽기·고르게 고르기`() {
        assertTrue(find(List(5) { page(it).also { p -> stamp(p, 250, 560) } }).isEmpty())
        val marks = find(List(8) { page(it).also { p -> stamp(p, 250, 560) } })
        val out = ByteArrayOutputStream(); Watermark.save(marks, DataOutputStream(out))
        val back = Watermark.load(DataInputStream(ByteArrayInputStream(out.toByteArray())))
        assertEquals(marks.size, back.size); assertTrue(marks[0].mask.contentEquals(back[0].mask) && marks[0].edges.contentEquals(back[0].edges))
        assertNull(Watermark.locate(back[0], Watermark.gray(page(50, clear = 80).picture, 1)))
        assertEquals(24, Watermark.sample(200).size); assertEquals(199, Watermark.sample(200).last()); assertEquals(listOf(0, 1, 2), Watermark.sample(3))
    }
}
