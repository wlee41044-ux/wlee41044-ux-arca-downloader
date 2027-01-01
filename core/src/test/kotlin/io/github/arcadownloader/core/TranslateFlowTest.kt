package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Problem
import io.github.arcadownloader.core.MachineTranslate.Source
import io.github.arcadownloader.core.TranslateFlow.Done
import io.github.arcadownloader.core.TranslateFlow.Failed
import io.github.arcadownloader.core.TranslateFlow.Line
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranslateFlowTest {
    private class Fake(override val name: String, override val mixed: Boolean = false, override val local: Boolean = false, val answer: (List<Line>, Boolean) -> List<String?>) : TranslateFlow.Engine {
        val asked = mutableListOf<List<Line>>()
        val before = mutableListOf<List<Done>>()
        override suspend fun ask(lines: List<Line>, previous: List<Done>, title: String, alone: Boolean): List<String?> { asked += lines; before += previous; return answer(lines, alone) }
    }

    private val notes = mutableListOf<String>()
    private val waits = mutableListOf<Long>()
    private fun flow(vararg e: TranslateFlow.Engine) = TranslateFlow(e.toList(), { notes += it }) { waits += it }
    private fun ru(s: String) = Line(s, Source.RU)
    private val good: (List<Line>, Boolean) -> List<String?> = { l, _ -> l.map { "번역 결과야" } }

    @Test fun `한 번에 끝나면 요청도 한 번`() = runTest {
        val a = Fake("A", answer = good); val b = Fake("B", answer = good)
        assertEquals(listOf("번역 결과야", "번역 결과야"), flow(a, b).translate(listOf(ru("Привет всем"), ru("Как дела")), emptyList(), ""))
        assertEquals(1, a.asked.size)
        assertEquals(0, b.asked.size)
    }

    @Test fun `언어별로 나눠 보내고, 섞어 보낼 수 있으면 한 번에`() = runTest {
        val lines = listOf(ru("Привет"), Line("สวัสดี", Source.TH), ru("Пока"))
        val split = Fake("A", answer = good)
        flow(split).translate(lines, emptyList(), "")
        assertEquals(listOf(listOf(Source.RU, Source.RU), listOf(Source.TH)), split.asked.map { l -> l.map { it.from } })
        val one = Fake("B", mixed = true, answer = good)
        flow(one).translate(lines, emptyList(), "")
        assertEquals(1, one.asked.size)
    }

    @Test fun `앞 대사는 같은 언어 것만`() = runTest {
        val a = Fake("A", answer = good)
        val ja = Done(Line("表紙", Source.JA), "표지"); val th = Done(Line("ไปกัน", Source.TH), "가자")
        flow(a).translate(listOf(Line("สวัสดี", Source.TH)), listOf(ja, th), "")
        assertEquals(listOf(listOf(th)), a.before)
    }

    @Test fun `다른 언어로 나온 번역은 버리고, 다시 해도 안 되면 원본 그대로`() = runTest {
        // 러시아어를 영어로 번역하던 문제: 그 대사만 한 번 더 묻고, 그래도 아니면 다음 번역기, 그래도 아니면 비움
        val a = Fake("A") { l, _ -> l.map { if (it.text == "Пока") "See you later" else "안녕하세요" } }
        val local = Fake("L", local = true, answer = good)
        assertEquals(listOf("안녕하세요", ""), flow(a, local).translate(listOf(ru("Привет"), ru("Пока")), emptyList(), ""))
        assertEquals(listOf(2, 1), a.asked.map { it.size })
        assertEquals(0, local.asked.size)
        assertTrue(notes.any { it.contains("원본 그대로") })
    }

    @Test fun `뜻을 모르겠다는 대사는 더 묻지 않음`() = runTest {
        val a = Fake("A", mixed = true) { l, _ -> l.map { if (it.text == "апо реле") "" else "응" } }
        val b = Fake("B", answer = good)
        assertEquals(listOf("응", ""), flow(a, b).translate(listOf(ru("Да"), ru("апо реле")), emptyList(), ""))
        assertEquals(1, a.asked.size)
        assertEquals(0, b.asked.size)
    }

    @Test fun `한도를 다 쓰면 다음 번역기로, 그 뒤로는 안 물어봄`() = runTest {
        val a = Fake("A") { _, _ -> throw Failed(Problem.QUOTA, "HTTP 456") }
        val b = Fake("B", answer = good)
        val f = flow(a, b)
        f.translate(listOf(ru("Привет")), emptyList(), "")
        f.translate(listOf(ru("Привет")), emptyList(), "")
        assertEquals(1, a.asked.size)
        assertEquals(2, b.asked.size)
        assertEquals(listOf("B"), f.used)
    }

    @Test fun `바쁘면 기다리라는 만큼 기다렸다 다시`() = runTest {
        var n = 0
        val a = Fake("A") { l, _ -> if (n++ == 0) throw Failed(Problem.BUSY, "HTTP 429", 31_000) else l.map { "그래" } }
        assertEquals(listOf("그래"), flow(a).translate(listOf(ru("Да")), emptyList(), ""))
        assertEquals(listOf(32_000L), waits)
    }

    @Test fun `막힌 대사 하나 때문에 모두 막히지 않음`() = runTest {
        val a = Fake("A") { l, _ -> if (l.any { it.text == "X" }) throw Failed(Problem.OTHER, "막힘") else l.map { "그래" } }
        val b = Fake("B", answer = good)
        val got = flow(a, b).translate((1..8).map { ru(if (it == 1) "X" else "Да $it") }, emptyList(), "")
        assertEquals(8, got.count { it.isNotEmpty() })
        assertTrue(got.count { it == "그래" } >= 6)
    }

    @Test fun `다시 번역하다 한도가 떨어지면 예전 번역을 지우지 않게 멈춤`() = runTest {
        var left = 1
        val a = Fake("A") { l, _ -> if (left-- > 0) l.map { "그래" } else throw Failed(Problem.QUOTA, "HTTP 456") }
        val f = TranslateFlow(listOf(a), { notes += it }, replacing = true) { waits += it }
        assertEquals(listOf("그래"), f.translate(listOf(ru("Да")), emptyList(), ""))
        try { f.translate(listOf(ru("Нет")), emptyList(), ""); fail() } catch (_: TranslateFlow.Exhausted) {}
        // 답은 했는데 못 쓸 번역인 것은 멈추지 않고 그 대사만 비움
        val b = Fake("B") { l, _ -> l.map { "See you" } }
        assertEquals(listOf(""), TranslateFlow(listOf(b), { }, replacing = true) { }.translate(listOf(ru("Пока")), emptyList(), ""))
    }

    @Test fun `키가 틀리면 바로 알림`() = runTest {
        try { flow(Fake("DeepL") { _, _ -> throw Failed(Problem.KEY, "HTTP 403") }, Fake("B", answer = good)).translate(listOf(ru("Да")), emptyList(), ""); fail() } catch (e: TranslateFlow.KeyError) { assertTrue(e.message!!.contains("DeepL")) }
    }

    @Test fun `폰 안 번역은 아무도 답하지 않은 대사만`() = runTest {
        val a = Fake("A") { _, _ -> throw Failed(Problem.GONE, "HTTP 404") }
        val local = Fake("ML Kit", local = true, answer = good)
        assertEquals(listOf("번역 결과야"), flow(a, local).translate(listOf(ru("Привет")), emptyList(), ""))
        assertTrue(notes.any { it.contains("품질이 낮아요") })
    }
}
