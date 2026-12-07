package io.github.arcadownloader.core

/** 영상 썸네일로 쓸 장면 고르기 (처음은 검은 화면·로고가 많아서 피함) */
object VideoThumb {
    /**
     * 볼 만한 장면 후보 (밀리초), 앞에서부터 시도: 전체의 30% → 50% → 15% → 맨 앞.
     * 너무 짧은 영상은 가운데. 끝 0.5초는 피함.
     */
    fun candidates(durationMs: Long): List<Long> {
        if (durationMs <= 0) return listOf(0L)
        if (durationMs < 2_000) return listOf(durationMs / 2, 0L)
        val last = durationMs - 500
        return listOf(0.30, 0.50, 0.15).map { (durationMs * it).toLong().coerceIn(1_000L.coerceAtMost(last), last) }.distinct() + 0L
    }

    /** 거의 검은(또는 하얀) 장면이면 다른 장면을 고름: 평균 밝기 0~255 */
    fun isBlank(avgLuma: Double): Boolean = avgLuma < 14.0 || avgLuma > 245.0
}
