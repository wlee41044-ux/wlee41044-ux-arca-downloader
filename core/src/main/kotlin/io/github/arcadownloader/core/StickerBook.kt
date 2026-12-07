package io.github.arcadownloader.core

/**
 * 짤 스티커북: 한 권뿐인 책에 붙인 순서대로 격자(3칸 × 4줄)에 한 장씩.
 * 마지막 장이 꽉 차면 다음 빈 장이 하나 더 보임 (다음 스티커 자리).
 */
object StickerBook {
    const val COLS = 3
    const val ROWS = 4
    const val PER_PAGE = COLS * ROWS

    fun pages(count: Int): Int = count.coerceAtLeast(0) / PER_PAGE + 1

    fun pageOf(index: Int): Int = index.coerceAtLeast(0) / PER_PAGE

    /** 붙인 순서로 정렬되는 파일 이름: 시각(13자리)_순번(3자리).확장자 */
    fun fileName(time: Long, seq: Int, ext: String?): String {
        val e = ext?.lowercase()?.filter { it.isLetterOrDigit() }?.take(5)?.ifEmpty { null } ?: "jpg"
        return "%013d_%03d.%s".format(time, seq % 1000, e)
    }

    /** 스티커마다 살짝 다른 기울기(-4°~4°), 같은 스티커는 늘 같게 */
    fun tilt(name: String): Float {
        val h = name.hashCode()
        return ((h % 81 + 81) % 81 - 40) / 10f
    }
}
