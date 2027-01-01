package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitleTextTest {
    @Test fun `퍼온 사이트 이름과 주소를 뗌`() {
        assertEquals("永遠 by tacoon", TitleText.clean("永遠 by tacoon | Hitomi.la"))
        assertEquals("제목", TitleText.clean("제목 - Example Site", "https://www.examplesite.net/p/1"))
        assertEquals("제목", TitleText.clean("Hitomi.la | 제목"))
        assertEquals("제목 2화", TitleText.clean("제목 2화 (출처: https://abc.com/x)"))
        assertEquals("제목", TitleText.clean("제목 https://abc.com/x"))
    }

    @Test fun `사이트가 아니면 그대로`() {
        for (t in listOf("봄 - 여름 | 가을", "Vol.2 이야기", "제목 - 후편", "Hitomi.la", "1.5부 – 끝")) assertEquals(t, TitleText.clean(t, "https://arca.live/b/x/1"))
    }

    @Test fun `번역할 부분만 골라냄`() {
        assertEquals(TitleText.Parts("", "永遠にして", " by tacoon"), TitleText.split("永遠にして by tacoon"))
        assertEquals(TitleText.Parts("(C99) [サークル (作者)] ", "春の日", " [DL版]"), TitleText.split("(C99) [サークル (作者)] 春の日 [DL版]"))
        assertEquals(TitleText.Parts("", "[春]", ""), TitleText.split("[春]"))
    }

    @Test fun `제목 언어`() {
        assertEquals(Source.JA, TitleText.language("春の日", Source.ZH))
        assertEquals(Source.ZH, TitleText.language("春天", Source.ZH))
        assertEquals(Source.JA, TitleText.language("永遠", null))
        assertNull(TitleText.language("Haru no Hi", Source.JA))
        assertEquals(Source.EN, TitleText.language("Spring Day", Source.EN))
        assertNull(TitleText.language("봄날 春", Source.JA))
    }
}
