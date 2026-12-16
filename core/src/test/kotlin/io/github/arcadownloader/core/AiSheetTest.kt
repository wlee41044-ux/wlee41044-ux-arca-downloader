package io.github.arcadownloader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSheetTest {
    @Test
    fun plan() {
        assertEquals(1, AiSheet.perSheet(3))
        assertEquals(6, AiSheet.perSheet(26))
        assertEquals(25, AiSheet.perSheet(400))
        val p = AiSheet.plan(26)
        assertEquals(1, p.size)
        assertEquals(5, p[0].size)
        assertEquals(0 until 6, p[0][0])
        assertEquals(24 until 26, p[0][4])
        val big = AiSheet.plan(300)
        assertEquals(3, big.size)
        assertTrue(big.all { it.size <= 5 })
        assertEquals(300, big.flatten().sumOf { it.count() })
        assertEquals(50, big[2].sumOf { it.count() }); assertEquals(10, big[2][0].count()) // 마지막 묶음 50쪽 → 10쪽씩
        assertEquals(5, big[2].size)
        assertTrue(AiSheet.plan(0).isEmpty())
    }

    @Test
    fun grid() {
        val g = AiSheet.grid(25, 0.7, 3000)
        assertTrue(g.cols * g.rows >= 25)
        assertTrue(g.width <= AiSheet.MAX_SIDE && g.height <= AiSheet.MAX_SIDE)
        assertTrue(g.width.toDouble() / g.height in 0.6..1.6)
        // 원본보다 크게 키우지 않음
        val one = AiSheet.grid(1, 0.7, 1200)
        assertEquals(1200, one.cellH)
        val f = AiSheet.fit(100, 100, 50, 200)
        assertEquals(25, f[2]); assertEquals(100, f[3]); assertEquals(37, f[0])
    }

    @Test
    fun layoutRoundTripAndMatch() {
        val fp1 = ByteArray(AiSheet.FP * AiSheet.FP) { (it * 7 % 251).toByte() }
        val fp2 = ByteArray(AiSheet.FP * AiSheet.FP) { (it * 13 % 97).toByte() }
        val l = AiSheet.Layout(5, "t", listOf(
            AiSheet.Sheet(0, 0, 2, 4000, 3000, fp1, 123, listOf(AiSheet.Cell(9, 1, 10, 20, 300, 400, 900, 1200))),
            AiSheet.Sheet(0, 1, 2, 4000, 3000, fp2, 0, emptyList()),
        ))
        val d = AiSheet.decode(AiSheet.encode(l))!!
        assertEquals(5L, d.archiveId)
        assertEquals(l.sheets[0].cells, d.sheets[0].cells)
        assertTrue(d.sheets[0].fp.contentEquals(fp1))
        assertEquals(123L, d.sheets[0].crc)
        // 절반 크기로 돌아온 그림
        val r = AiSheet.scaled(d.sheets[0].cells[0], 4000, 3000, 2000, 1500)
        assertEquals(listOf(5, 10, 150, 200), r.toList())
        // 약간 바뀐 지문도 제 짝을 찾음
        val noisy = fp2.copyOf().also { for (i in 0 until 50) it[i * 3] = 0 }
        val s = listOf(
            doubleArrayOf(AiSheet.similarity(noisy, fp1), AiSheet.similarity(noisy, fp2)),
            doubleArrayOf(AiSheet.similarity(fp1, fp1), AiSheet.similarity(fp1, fp2)),
        )
        assertEquals(mapOf(0 to 1, 1 to 0), AiSheet.assign(s))
        assertTrue(AiSheet.similarity(fp1, fp1, 1.33, 0.5) < AiSheet.MATCH)
    }

    @Test
    fun names() {
        val n = AiSheet.fileName("猫/の一日", 3, 0, 1, 1, 5)
        assertEquals("猫 の一日 0003[MGTL]_시트2of5.jpg", n)
        assertTrue(AiSheet.isExportName(n))
        assertFalse(AiSheet.isExportName("고양이의 하루 0003[MGTL].jpg"))
        assertEquals(3, AiZip.codeOf(n))
        assertTrue(AiSheet.prompt("t", 3, 5, 26, 1, 26, 0, 1).contains("식질 규칙"))
    }
}
