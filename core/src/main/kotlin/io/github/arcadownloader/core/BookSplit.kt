package io.github.arcadownloader.core

/**
 * 한 글(책)의 쪽을 여러 권으로 나누기. 쪽 번호는 사람이 세는 1부터.
 * [starts] = 새 권이 시작하는 쪽 (예: 23쪽짜리를 1~10 / 11~23 으로 → starts = [11]).
 */
object BookSplit {
    /** 나눈 권들의 쪽 범위 (1부터, 끝 포함). 범위 밖·중복·1쪽은 무시 */
    fun ranges(total: Int, starts: Collection<Int>): List<IntRange> {
        if (total <= 0) return emptyList()
        val cuts = starts.filter { it in 2..total }.toSortedSet().toList()
        val begins = listOf(1) + cuts
        return begins.mapIndexed { i, b -> b..((begins.getOrNull(i + 1) ?: (total + 1)) - 1) }
    }

    /** n쪽씩 똑같이 나눌 때 새 권 시작 쪽 */
    fun every(total: Int, size: Int): List<Int> =
        if (size <= 0 || size >= total) emptyList() else (1 + size..total step size).toList()

    /**
     * "1~10, 11~23" / "1-10 11-23" / "11, 24" 같은 입력 → 새 권 시작 쪽.
     * 범위를 적으면 각 범위의 첫 쪽, 숫자만 적으면 그 쪽부터 새 권. 못 읽으면 null.
     */
    fun parse(text: String, total: Int): List<Int>? {
        val parts = text.split(',', '/', ';', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val out = mutableListOf<Int>()
        for (p in parts) {
            val m = Regex("""^(\d+)\s*(?:[~\-–]\s*(\d+))?쪽?$""").find(p) ?: return null
            val a = m.groupValues[1].toInt()
            if (a < 1 || a > total) return null
            m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt()?.let { b -> if (b < a || b > total) return null }
            out += a
        }
        return out.filter { it > 1 }.distinct().sorted()
    }

    /** 나눈 권 제목: "제목 (1)", "제목 (2)" … (이미 " (n)" 으로 끝나면 떼고 다시 붙임) */
    fun title(base: String, part: Int): String =
        base.replace(Regex("""\s*\(\d+\)$"""), "").trim().ifEmpty { "책" } + " ($part)"
}
