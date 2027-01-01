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
