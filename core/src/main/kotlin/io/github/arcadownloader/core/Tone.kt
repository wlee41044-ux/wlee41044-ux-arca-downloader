package io.github.arcadownloader.core

import io.github.arcadownloader.core.MachineTranslate.Source

/**
 * 폰 안 번역(ML Kit)은 말투 지시를 못 받아 늘 「나는 당신을 기다렸습니다」처럼 딱딱하게 옮김 → 원문이 공손하지 않으면 흔한 말끝·호칭만 반말로.
 * 모르는 꼴은 손대지 않음 (틀리게 바꾸느니 그대로).
 */
object Tone {
    fun polite(source: String, from: Source) = from.polite?.containsMatchIn(source) == true

    private val FIXED = listOf(
        "하십시오" to "해", "하세요" to "해", "마십시오" to "마", "마세요" to "마", "주십시오" to "줘", "주세요" to "줘", "오세요" to "와", "가세요" to "가", "보세요" to "봐",
        "합니까" to "해", "합니다" to "해", "됩니까" to "돼", "됩니다" to "돼", "갑니까" to "가", "갑니다" to "가", "옵니다" to "와", "봅니다" to "봐", "줍니다" to "줘", "압니다" to "알아", "모릅니다" to "몰라",
        "아닙니까" to "아니야", "아닙니다" to "아니야", "뭡니까" to "뭐야", "겁니까" to "거야", "겁니다" to "거야", "같습니다" to "같아", "괜찮습니다" to "괜찮아", "좋습니다" to "좋아", "싫습니다" to "싫어",
        "많습니다" to "많아", "맞습니다" to "맞아", "작습니다" to "작아", "높습니다" to "높아", "알겠습니다" to "알겠어", "이에요" to "이야", "예요" to "야", "해요" to "해", "돼요" to "돼", "네요" to "네", "군요" to "군", "지요" to "지", "죠" to "지",
        "거예요" to "거야", "아니에요" to "아니야", "아니요" to "아니",
    ).sortedByDescending { it.first.length }

    private fun final(c: Char) = if (c in '가'..'힣') (c - '가') % 28 else 0

    /** 말끝 하나 바꾸기 (문장부호 앞) */
    private fun ending(w: String): String {
        for ((a, b) in FIXED) if (w.endsWith(a)) return w.dropLast(a.length) + b
        for (q in listOf("습니까", "습니다")) if (w.endsWith(q) && w.length > q.length) {
            val stem = w.dropLast(q.length)
            // 과거(ㅆ)·있·없·겠 → 어, 그 밖의 받침 있는 말은 모음에 맞춰
            val c = stem.last()
            val vowel = if (c in '가'..'힣') (c - '가') / 28 % 21 else -1
            return stem + if (final(c) != 20 && (vowel == 0 || vowel == 8)) "아" else "어"
        }
        for (q in listOf("입니까", "입니다")) if (w.endsWith(q) && w.length > q.length) {
            val stem = w.dropLast(q.length)
            return stem + if (final(stem.last()) != 0) "이야" else "야"
        }
        // 「어요·아요·여요·워요·와요」: 요만 뗌
        if (w.length > 2 && w.endsWith("요") && w[w.length - 2] in "어아여워와려져쳐겨셔러라까") return w.dropLast(1)
        return w
    }

    private val WORDS = listOf(
        Regex("(?<![가-힣])당신은(?![가-힣])") to "넌", Regex("(?<![가-힣])당신이(?![가-힣])") to "네가", Regex("(?<![가-힣])당신을(?![가-힣])") to "널", Regex("(?<![가-힣])당신의(?![가-힣])") to "네",
        Regex("(?<![가-힣])당신에게(?![가-힣])") to "너한테", Regex("(?<![가-힣])당신과(?![가-힣])") to "너랑", Regex("(?<![가-힣])당신도(?![가-힣])") to "너도",
        Regex("(?<![가-힣])저는(?![가-힣])") to "난", Regex("(?<![가-힣])나는(?![가-힣])") to "난", Regex("(?<![가-힣])제가(?![가-힣])") to "내가", Regex("(?<![가-힣])저를(?![가-힣])") to "날", Regex("(?<![가-힣])나를(?![가-힣])") to "날",
        Regex("(?<![가-힣])저에게(?![가-힣])") to "나한테", Regex("(?<![가-힣])나에게(?![가-힣])") to "나한테", Regex("(?<![가-힣])그것은(?![가-힣])") to "그건", Regex("(?<![가-힣])이것은(?![가-힣])") to "이건", Regex("(?<![가-힣])무엇을(?![가-힣])") to "뭘", Regex("(?<![가-힣])무엇이(?![가-힣])") to "뭐가",
    )

    fun casual(ko: String): String {
        var s = Regex("[가-힣]+(?=[\\s]*([.!?…~,\"'」』)]|$))").replace(ko) { ending(it.value) }
        for ((r, to) in WORDS) s = r.replace(s, to)
        // 만화 대사는 문장 끝 마침표를 안 찍음
        return s.replace(Regex("(?<![.…])\\.(?=$)"), "")
    }

    fun apply(source: String, ko: String, from: Source) = if (polite(source, from)) ko else casual(ko)
}
