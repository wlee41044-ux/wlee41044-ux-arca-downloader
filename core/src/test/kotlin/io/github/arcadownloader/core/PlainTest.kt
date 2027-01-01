package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Source
import io.github.arcadownloader.core.TranslateFlow.Line
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainTest {
    private val asked = mutableListOf<String>()
    private suspend fun go(vararg l: Line, memo: String = "", answer: (String) -> String): List<String> =
        Plain(memo, markup = true).translate(l.toList(), false) { t, _, _ -> asked += t; t.map(answer) }
    private fun ja(s: String, page: Int = 1) = Line(s, Source.JA, page)

    @Test fun `말끝을 활용대로 반말로`() {
        for ((a, b) in listOf(
            "음악을 듣습니다" to "음악을 들어", "노래를 부릅니다" to "노래를 불러", "정말 예쁩니다!" to "정말 예뻐!", "갔습니다" to "갔어", "도와줍니다" to "도와줘", "춥습니까?" to "추워?", "그렇습니다" to "그래",
            "만듭니다" to "만들어", "죽입니다" to "죽여", "학생입니다" to "학생이야", "누구세요?" to "누구야?", "먹읍시다" to "먹자", "하시겠습니까?" to "할래?", "있나요?" to "있어?", "일어나요!" to "일어나!", "그건 필요" to "그건 필요",
            "제가 하겠습니다" to "내가 할게", "가지 않으면 안 됩니다" to "가야 돼", "할거야" to "할 거야", "오셨습니까?" to "왔어?", "마십니다" to "마셔", "꼭 필요" to "꼭 필요",
        )) assertEquals(a, b, Tone.casual(a))
    }

    @Test fun `원문이 공손하면 존댓말로`() {
        assertEquals("다쳤어요?", Tone.apply("お怪我はありませんか?", "다쳤어?", Source.JA))
        assertEquals("제가 갈게요", Tone.apply("私が行きます", "제가 갈게", Source.JA))
        assertEquals("기다렸습니다", Tone.apply("待っていました", "기다렸습니다.", Source.JA))
    }

    @Test fun `흔한 한마디는 묻지 않고 부호는 원문대로`() = runTest {
        assertEquals(listOf("응?", "젠장!!", "꺄아아아아악!!", "너, 너…?!", "좋아해♡", "설마…"), go(ja("ん?"), ja("くそっ!!"), ja("きゃああああっ!!"), ja("て、てめぇ...!?"), ja("好きだよ♡"), ja("まさかーー")) { "x" })
        assertTrue(asked.isEmpty())
    }

    @Test fun `말풍선에 걸친 문장은 이어서 묻고 나눔`() = runTest {
        assertEquals(listOf("너 같은 학생에게는", "여러 가지를 부탁하기 쉬워"), go(ja("お前のような生徒には"), ja("色々とモノを頼みやすい")) { "너 같은 학생에게는 여러 가지를 부탁하기 쉬워" })
        assertEquals(listOf("お前のような生徒には色々とモノを頼みやすい"), asked)
        // 쪽이 다르거나 끝난 문장은 안 이음
        asked.clear()
        go(ja("俺の夢は", 1), ja("空を飛ぶことだ", 2), ja("行かない。", 2), ja("帰ろうぜ", 2)) { "그래" }
        assertEquals(4, asked.size)
    }

    @Test fun `나눌 수 없게 짧게 오면 하나씩 다시`() = runTest {
        assertEquals(listOf("내 꿈은", "비행사"), go(ja("私の夢は"), ja("飛行士だ")) { if (it == "私の夢は") "내 꿈은" else "비행사" })
        assertEquals(3, asked.size)
    }

    @Test fun `거친 말투는 고쳐 묻되 비슷한 말은 그대로`() {
        for ((a, b) in listOf("知らねぇよ" to "知らないよ", "脅迫じゃねーか" to "脅迫じゃないか", "行きてぇ" to "行きたい", "死ねぇーー" to "死ね", "そうですかねぇ" to "そうですかねぇ", "綺麗でしたねぇ" to "綺麗でしたねぇ", "レーネさーん" to "レーネさん"))
            assertEquals(a, b.replace(Regex("(?<=ね)ぇ$"), ""), Plain.japanese(a))
        assertEquals("たった二人", Plain.cut("たった二人", Source.JA).body)
        assertEquals("what are you", Plain.cut("W-what are you", Source.EN).body)
    }

    @Test fun `이름은 메모대로, 조사는 받침에 맞춤`() = runTest {
        val memo = "유이: 여고생, 반말\n悠真 = 유마\n結衣 → 지은"
        assertEquals(listOf("悠真" to "유마", "結衣" to "지은"), Plain.names(memo))
        assertEquals(listOf("유마는 지은이 좋아?"), go(ja("悠真は結衣が好き?"), memo = memo) { "<span class=\"notranslate\">유마</span> 은 <span class=\"notranslate\">지은</span>가 좋아?" })
        assertEquals("<span class=\"notranslate\">유마</span>は<span class=\"notranslate\">지은</span>が好き？", asked[0])
    }

    @Test fun `뜻이 여럿인 말은 사전에 없음`() { assertNull(Phrasebook.find("いや", Source.JA)); assertNull(Phrasebook.find("結構", Source.JA)) }

    @Test fun `지역은 포털 글자 그대로 넣어도 됨`() { assertEquals("koreacentral", MachineTranslate.azureRegion(" Korea Central ")) }
}
