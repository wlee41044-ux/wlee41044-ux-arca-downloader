package io.github.arcadownloader.core

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 파일 하나를 받은 결과. */
sealed interface Outcome {
    /** 받았거나 이미 있어서 건너뜀. */
    data object Success : Outcome

    /** 다음 회차에 다시 시도 (429, 일시적인 네트워크 오류 등). */
    data class Retry(val rateLimited: Boolean, val retryAfterSeconds: Long? = null, val reason: String? = null) : Outcome

    /** 다시 시도해도 소용없음 (404 등). */
    data class Fail(val reason: String) : Outcome
}

data class RoundResult<T>(
    val succeeded: List<T>,
    val failed: List<T>,
    val roundsUsed: Int,
)

/**
 * 한 바퀴 돌고 → 실패한 것만 모아서 → 쉬었다가 → 다시 한 바퀴.
 *
 * 아카라이브는 IP별 받은 양에 따라 점점 느려지므로 공격적으로 재시도하지 않는다:
 * 한 회차 안에서는 재시도하지 않고, 회차 사이에 [pauseMillis] 만큼(429의 Retry-After가 더 길면 그만큼, 최대 [maxPauseMillis]) 쉰다.
 */
class RoundRunner(
    private val maxRounds: Int = 10,
    private val pauseMillis: Long = 20_000,
    private val maxPauseMillis: Long = 120_000,
) {
    suspend fun <T> run(
        items: List<T>,
        concurrency: Int,
        onRoundStart: suspend (round: Int, count: Int) -> Unit = { _, _ -> },
        onCooldown: suspend (secondsLeft: Int, nextRound: Int, rateLimited: Boolean) -> Unit = { _, _, _ -> },
        task: suspend (T) -> Outcome,
    ): RoundResult<T> {
        val order = items.withIndex().associate { (i, v) -> v to i }
        val succeeded = mutableListOf<T>()
        val permanentlyFailed = mutableListOf<T>()
        var pending = items
        var round = 0
        val limit = concurrency.coerceIn(1, 8)

        while (pending.isNotEmpty() && round < maxRounds) {
            round++
            onRoundStart(round, pending.size)
            val retry = mutableListOf<T>()
            var rateLimited = false
            var retryAfter = 0L
            val lock = Any()
            val semaphore = Semaphore(limit)
            coroutineScope {
                for (item in pending) {
                    launch {
                        semaphore.withPermit {
                            val outcome = try {
                                task(item)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Outcome.Retry(rateLimited = false, reason = e.message)
                            }
                            synchronized(lock) {
                                when (outcome) {
                                    Outcome.Success -> succeeded += item
                                    is Outcome.Fail -> permanentlyFailed += item
                                    is Outcome.Retry -> {
                                        retry += item
                                        if (outcome.rateLimited) rateLimited = true
                                        outcome.retryAfterSeconds?.let { retryAfter = maxOf(retryAfter, it) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            pending = retry.sortedBy { order[it] }
            if (pending.isNotEmpty() && round < maxRounds) {
                val wait = maxOf(pauseMillis, minOf(retryAfter * 1000, maxPauseMillis))
                var left = wait
                while (left > 0) {
                    onCooldown(((left + 999) / 1000).toInt(), round + 1, rateLimited)
                    val step = minOf(1000L, left)
                    delay(step)
                    left -= step
                }
            }
        }
        return RoundResult(
            succeeded = succeeded.sortedBy { order[it] },
            failed = (permanentlyFailed + pending).sortedBy { order[it] },
            roundsUsed = round,
        )
    }
}
