package io.github.arcadownloader.download

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class Phase { IDLE, ANALYZING, API_BLOCKED, DOWNLOADING, COOLDOWN }

data class ActiveFile(val name: String, val bytes: Long, val total: Long, val bytesPerSec: Long) {
    val percent: Int? get() = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else null
}

data class DownloadState(
    val phase: Phase = Phase.IDLE,
    val postId: Long? = null,
    val title: String? = null,
    val url: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val queued: Int = 0,
    val cooldownSeconds: Int = 0,
    val nextRound: Int = 0,
    val rateLimited: Boolean = false,
    val files: List<ActiveFile> = emptyList(),
)

/**
 * 진행 상황. 서비스가 쓰고 알림/화면이 읽는다.
 * 파일별 바이트 수는 자주 바뀌므로 따로 모아두고 [tick] 때(1초마다) 속도를 계산해서 내보낸다.
 */
object ProgressTracker {
    private class Counter(val bytes: AtomicLong = AtomicLong(), @Volatile var total: Long = -1, var lastBytes: Long = 0)

    private val counters = ConcurrentHashMap<String, Counter>()
    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state

    fun update(block: (DownloadState) -> DownloadState) = _state.update(block)

    fun reset() {
        counters.clear()
        _state.value = DownloadState()
    }

    fun fileStarted(name: String, total: Long) {
        counters[name] = Counter(total = total)
    }

    fun fileProgress(name: String, bytes: Long) {
        counters[name]?.bytes?.set(bytes)
    }

    fun fileFinished(name: String) {
        counters.remove(name)
    }

    /** 1초마다 호출: 속도 계산해서 상태에 반영 */
    fun tick(intervalMs: Long) {
        val files = counters.entries.sortedBy { it.key }.map { (name, c) ->
            val now = c.bytes.get()
            val speed = ((now - c.lastBytes).coerceAtLeast(0) * 1000) / intervalMs.coerceAtLeast(1)
            c.lastBytes = now
            ActiveFile(name, now, c.total, speed)
        }
        _state.update { it.copy(files = files) }
    }
}

fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1fMB/s", bytesPerSec / 1024.0 / 1024.0)
    else -> "${bytesPerSec / 1024}KB/s"
}
