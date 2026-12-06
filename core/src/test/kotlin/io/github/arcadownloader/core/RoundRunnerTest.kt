package io.github.arcadownloader.core

import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class RoundRunnerTest {
    @Test
    /** 429 받은 것만 20초 쉬고 다시 시도한다 */
    fun retriesOnlyRateLimitedAfter20Seconds() = runTest {
        val attempts = mutableMapOf<Int, Int>()
        val cooldowns = mutableListOf<Pair<Int, Int>>()
        val result = RoundRunner(maxRounds = 10, pauseMillis = 20_000).run(
            items = (1..5).toList(),
            concurrency = 2,
            onCooldown = { left, next, limited -> assertTrue(limited); cooldowns += left to next },
        ) { n ->
            val a = (attempts[n] ?: 0) + 1
            attempts[n] = a
            // 2번은 두 번 막히고, 4번은 한 번 막힘
            if ((n == 2 && a <= 2) || (n == 4 && a == 1)) Outcome.Retry(rateLimited = true) else Outcome.Success
        }
        assertEquals((1..5).toList(), result.succeeded)
        assertTrue(result.failed.isEmpty())
        assertEquals(3, result.roundsUsed)
        assertEquals(mapOf(1 to 1, 2 to 3, 3 to 1, 4 to 2, 5 to 1), attempts)
        assertEquals(40_000, currentTime)
        assertEquals(20 to 2, cooldowns.first())
        assertEquals(1 to 3, cooldowns.last())
    }

    @Test
    /** 최대 10회차까지만 */
    fun stopsAfter10Rounds() = runTest {
        var calls = 0
        val result = RoundRunner(maxRounds = 10).run(listOf("a", "b"), 2) { item ->
            calls++
            if (item == "a") Outcome.Retry(rateLimited = true) else Outcome.Fail("404")
        }
        assertEquals(11, calls) // a 10번 + b 1번
        assertEquals(listOf("a", "b"), result.failed)
        assertEquals(10, result.roundsUsed)
    }

    @Test
    /** 동시 실행 수를 지킨다 */
    fun respectsConcurrency() = runTest {
        var running = 0
        var peak = 0
        RoundRunner().run((1..10).toList(), concurrency = 3) {
            running++; peak = maxOf(peak, running)
            kotlinx.coroutines.delay(100)
            running--
            Outcome.Success
        }
        assertEquals(3, peak)
    }

    @Test
    /** Retry-After 가 더 길면 그만큼 쉰다 (최대 120초) */
    fun honorsLongerRetryAfterUpTo120s() = runTest {
        var first = true
        RoundRunner(pauseMillis = 20_000, maxPauseMillis = 120_000).run(listOf(1), 1) {
            if (first) { first = false; Outcome.Retry(rateLimited = true, retryAfterSeconds = 600) } else Outcome.Success
        }
        assertEquals(120_000, currentTime)
    }
}
