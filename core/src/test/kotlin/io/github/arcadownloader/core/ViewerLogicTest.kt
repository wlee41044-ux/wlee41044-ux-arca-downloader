package io.github.arcadownloader.core

import io.github.arcadownloader.core.ViewerLogic.CacheEntry
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class ViewerLogicTest {
    @Test
    fun nextPrefersVisibleThenNeighbors() {
        val pending = (1..20).toMutableSet()
        val order = mutableListOf<Int>()
        while (true) {
            val n = ViewerLogic.next(pending, 8..10) ?: break
            order += n; pending -= n
        }
        assertEquals(listOf(8, 9, 10, 7, 11), order.take(5))
        assertEquals(20, order.size)
        // 그 다음은 가까운 순 (뒤쪽 먼저)
        assertEquals(listOf(12, 6, 13, 5), order.subList(5, 9))
    }

    @Test
    fun nextWithoutVisibleIsInOrder() {
        assertEquals(3, ViewerLogic.next(setOf(5, 3, 9), null))
        assertNull(ViewerLogic.next(emptySet(), 1..2))
    }

    @Test
    fun evictOldestUntilUnderLimit() {
        val e = listOf(CacheEntry(1, 100, 10), CacheEntry(2, 100, 30), CacheEntry(3, 100, 20))
        assertEquals(listOf(1L), ViewerLogic.evict(e, 250))
        assertEquals(listOf(1L, 3L), ViewerLogic.evict(e, 150))
        assertEquals(emptyList<Long>(), ViewerLogic.evict(e, 300))
    }

    @Test
    fun evictKeepsCurrentAndZeroMeansAll() {
        val e = listOf(CacheEntry(1, 100, 10), CacheEntry(2, 100, 30), CacheEntry(3, 100, 20))
        assertEquals(listOf(3L), ViewerLogic.evict(e, 250, keep = setOf(1)))
        assertEquals(listOf(3L, 2L), ViewerLogic.evict(e, 150, keep = setOf(1)))
        assertEquals(listOf(1L, 3L), ViewerLogic.evict(e, 0, keep = setOf(2)))
    }

    @Test
    fun onlyVisibleLoadsJustTheChosen() {
        assertEquals(4, ViewerLogic.next(setOf(1, 4, 7), 4..4, onlyVisible = true))
        assertNull(ViewerLogic.next(setOf(1, 7), 4..4, onlyVisible = true))
        assertNull(ViewerLogic.next(setOf(1, 7), null, onlyVisible = true))
    }
}
