package io.github.arcadownloader.core

import kotlin.math.abs

/** 뷰어 다운로드 순서와 임시 저장소 정리 규칙 (안드로이드 없이 테스트 가능) */
object ViewerLogic {
    /**
     * 다음에 받을 사진 번호.
     * 화면에 보이는 사진(visible) → 그 앞뒤 사진 → 나머지(가까운 순) 순서.
     * [onlyVisible] 이면 보이는 것만 (영상 디스크: 고른 영상 하나만 받음).
     */
    fun next(pending: Collection<Int>, visible: IntRange?, onlyVisible: Boolean = false): Int? {
        if (pending.isEmpty()) return null
        if (onlyVisible) return if (visible == null) null else pending.filter { it in visible }.minOrNull()
        if (visible == null || visible.isEmpty()) return pending.min()
        return pending.minWith(compareBy<Int>({ rank(it, visible) }, { it }))
    }

    private fun rank(i: Int, visible: IntRange): Int = when {
        i in visible -> 0
        i == visible.first - 1 || i == visible.last + 1 -> 1
        i < visible.first -> 2 + (visible.first - i) * 2 + 1 // 같은 거리면 뒤쪽(다음 사진) 먼저
        else -> 2 + abs(i - visible.last) * 2
    }

    data class CacheEntry(val id: Long, val bytes: Long, val lastUsed: Long)

    /**
     * 용량을 넘으면 오래 안 본 글부터 지울 목록. keep 은 지금 보고 있는 글(지우지 않음).
     * limitBytes 가 0 이면 keep 외 전부.
     */
    fun evict(entries: List<CacheEntry>, limitBytes: Long, keep: Set<Long> = emptySet()): List<Long> {
        var total = entries.sumOf { it.bytes }
        val out = mutableListOf<Long>()
        for (e in entries.sortedBy { it.lastUsed }) {
            if (e.id in keep) continue
            if (limitBytes > 0 && total <= limitBytes) break
            out += e.id
            total -= e.bytes
        }
        return out
    }
}
