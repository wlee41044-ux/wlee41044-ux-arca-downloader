package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtherScriptTest {
    @Test fun russian() {
        assertEquals(Source.RU, MachineTranslate.otherScript(listOf("Npnbet kak gena"), listOf("Привет, как дела?" to 88, "Ты где был вчера" to 80), listOf("ฟกด" to 20)))
    }

    @Test fun thai() {
        assertEquals(Source.TH, MachineTranslate.otherScript(emptyList(), listOf("рдшщ" to 30), listOf("สวัสดีครับ เป็นยังไงบ้าง" to 75)))
    }

    @Test fun englishStaysEnglish() {
        assertNull(MachineTranslate.otherScript(listOf("What are you doing here?", "I don't know"), listOf("Шнаг аге уои" to 70, "дошд пеге" to 70), emptyList()))
    }

    @Test fun lowConfidenceIgnored() {
        assertNull(MachineTranslate.otherScript(emptyList(), listOf("Привет как дела" to 30), listOf("สวัสดีครับ" to 20)))
    }

    @Test fun detectFromSavedLines() {
        assertEquals(Source.RU, MachineTranslate.detect(listOf("Привет, как дела?")))
        assertEquals(Source.TH, MachineTranslate.detect(listOf("สวัสดีครับ")))
    }
}

class CoverTest {
    /** 흰 말풍선(검은 테두리) 안에 세로줄 3개. 찾기 상자는 첫 줄 윗부분만 잡았을 때 → 세 줄 다 덮게 */
    @Test fun growsToAllColumns() {
        val w = 200; val h = 240
        val d = IntArray(w * h) { 0xFFFFFF }
        fun rect(l: Int, t: Int, r: Int, b: Int, c: Int) { for (y in t until b) for (x in l until r) d[y * w + x] = c }
        // 테두리
        rect(10, 10, 190, 14, 0); rect(10, 226, 190, 230, 0); rect(10, 10, 14, 230, 0); rect(186, 10, 190, 230, 0)
        // 세로줄 (글자 = 작은 검은 네모들)
        for (col in 0 until 3) for (k in 0 until 8) rect(130 - col * 30, 40 + k * 20, 144 - col * 30, 52 + k * 20, 0)
        val p = AutoTypeset.Pixels(w, h, d)
        val bubble = AutoTypeset.Box(10f, 10f, 190f, 230f, AutoTypeset.BUBBLE)
        val partial = AutoTypeset.Box(128f, 38f, 146f, 100f)
        val g = AutoTypeset.cover(p, bubble, listOf(partial), 800)[0]
        org.junit.Assert.assertTrue("$g", g.l <= 70f && g.t <= 40f && g.b >= 190f && g.r >= 144f)
    }
}

class GarbledTest {
    private val garbage = listOf("SHYDAOHT OW 507, HD 310H(F.N. I 38< '0 N.F.U.H.P.", "Ran 0 ROh ren hou", "' 0h [: ng 79k- [: 1 3h [ 1 hh o35- [ r 'long I", "Tak oh 0h Lxks, 35108h9 chas? 0h9, h0h kidlh0so5o2 h080s F08")

    @Test fun russianReadAsLatinIsNotEnglish() {
        assertEquals(true, MachineTranslate.garbledLatin(garbage))
        assertEquals(Source.RU, MachineTranslate.otherScript(garbage, listOf("ВСЕМ СПАСИБО ЗА РАБОТУ" to 52, "БРАТЕЦ СПОТ ТАКОЙ КЛАССНЫЙ" to 48), emptyList()))
    }

    @Test fun realEnglishIsNotGarbled() {
        assertEquals(false, MachineTranslate.garbledLatin(listOf("Thanks everyone for the work, we are done here!", "Big brother Spot is so cool!", "I just don't want to keep anyone waiting")))
    }
}

class ChineseGuardTest {
    @Test fun chineseIsNotRussian() {
        val latin = listOf("4. na re 17 si ni I E", "[5 !]", "%*0-si T? N-si", "7' Rsa K.", "mu0i 'P' 3h9 w1b s1 h0 M L.", "p0t1ch si(h0r7i")
        val rus = listOf("Вцш Ран КЕ" to 55, "Лоп ТЦ" to 50)
        assertNull(MachineTranslate.otherScript(latin, rus, emptyList(), listOf("但我确定这可以让你变得很受欢迎", "你确定？每当人们看到这个大家伙", "他们都会躲得远远的")))
    }
}

class ThaiPageTest {
    @Test fun thaiWithJapaneseSfx() {
        val latin = listOf("boyoffilooli egrentsetw orks.htp.et. jp/press", "5000 30kst agote", "31 4 09:14:00")
        val tha = listOf("สมกับเป็นเอซตัวท็อปอย่างสุดๆ" to 50, "มันแน่อยู่แล้วล่ะ" to 48)
        assertEquals(Source.TH, MachineTranslate.otherScript(latin, emptyList(), tha, listOf("口", "")))
    }
}
