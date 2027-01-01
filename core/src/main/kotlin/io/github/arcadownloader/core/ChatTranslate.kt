package io.github.arcadownloader.core

/** 대사 글자만 AI 채팅 앱에 붙여넣어 번역하고, 돌려받은 글을 다시 말풍선에 맞추기 */
object ChatTranslate {
    /** 대사 하나: [no] = 책 전체에서 몇 번째(1부터), [page] = 쪽 */
    data class Line(val no: Int, val page: Int, val text: String)

    const val PART = 150

    /** 한 번에 붙여넣을 묶음들 (쪽 중간에서 안 나눔) */
    fun parts(lines: List<Line>, size: Int = PART): List<List<Line>> {
        val out = mutableListOf<MutableList<Line>>()
        for (page in lines.groupBy { it.page }.values) {
            if (out.isEmpty() || out.last().size + page.size > size) out += mutableListOf<Line>()
            out.last() += page
        }
        return out.filter { it.isNotEmpty() }
    }

    fun prompt(part: List<Line>, index: Int, total: Int, title: String, memo: String): String = buildString {
        append("만화 대사를 한국어로 번역해 줘. 작품: $title" + (if (total > 1) " ($index/$total 묶음, 앞 묶음과 말투·이름을 맞춰 줘)" else "") + "\n\n")
        append("규칙\n")
        append("- 한국 만화책에 실릴 대사처럼 자연스럽게. 직역투 금지.\n")
        append("- 읽는 순서대로 줬으니 대화가 이어지게. 한 문장이 여러 말풍선에 나뉘면 번역도 이어지는 문장으로 나눠 줘 (말풍선마다 문장을 끝내지 말 것).\n")
        append("- 말끝을 다양하게: ~할게, ~할래, ~잖아, ~거든, ~지, ~네, ~더라 등. \"~할 거야\"를 되풀이하지 말 것.\n")
        append("- 인물마다 반말·존댓말과 호칭을 처음부터 끝까지 일정하게. '당신', '그녀'는 되도록 빼기.\n")
        append("- 글자 인식이 틀린 곳은 앞뒤를 보고 짐작해서. 설명·주석은 쓰지 말 것.\n")
        append("- 말풍선에 들어가게 짧게.\n")
        if (memo.isNotBlank()) append("\n인물·말투 메모\n${memo.trim()}\n")
        append("\n답은 \"번호| 번역\" 으로 한 줄에 하나씩, 번호를 빠뜨리거나 합치지 말고 ${part.size}줄 모두.\n")
        var page = -1
        for (l in part) {
            if (l.page != page) { page = l.page; append("\n# ${page}쪽\n") }
            append("${l.no}| ${l.text.replace(Regex("\\s+"), " ")}\n")
        }
    }

    private val answer = Regex("""^[\s>*`\-]*\[?(\d{1,5})]?\s*[|｜:：.)]\s*(.+?)[\s`]*$""")

    /** 돌려받은 글 → 번호별 번역 (1..[count] 만). 앞뒤 인사말·쪽 제목은 무시 */
    fun parse(text: String, count: Int): Map<Int, String> = text.lines().mapNotNull { l ->
        val m = answer.find(l) ?: return@mapNotNull null
        val no = m.groupValues[1].toIntOrNull()?.takeIf { it in 1..count } ?: return@mapNotNull null
        MachineTranslate.clean(m.groupValues[2].replace("**", "").trim('|', ' ')).takeIf { it.isNotEmpty() }?.let { no to it }
    }.toMap()
}
