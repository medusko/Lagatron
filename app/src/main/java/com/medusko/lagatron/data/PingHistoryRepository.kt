package com.medusko.lagatron.data

import androidx.compose.runtime.Immutable
import com.medusko.lagatron.model.PingResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class PingPoint(
    val latencyMs: Float, // -1 for drop, -2 for interruption marker
    val isInterruption: Boolean = false,
    val label: String = ""
)

@Immutable
data class PingStats(
    val minMs: Float = 0f,
    val maxMs: Float = 0f,
    val avgMs: Float = 0f,
    val sampleCount: Int = 0
)

object PingHistoryRepository {
    private const val MAX_HISTORY_SIZE = 50
    private val lock = Any()
    private val ringBuffer = ArrayDeque<PingPoint>(MAX_HISTORY_SIZE)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _history = MutableStateFlow<List<PingPoint>>(emptyList())
    val history: StateFlow<List<PingPoint>> = _history.asStateFlow()

    private val _latestPing = MutableStateFlow<PingResult?>(null)
    val latestPing: StateFlow<PingResult?> = _latestPing.asStateFlow()

    private val _stats = MutableStateFlow(PingStats())
    val stats: StateFlow<PingStats> = _stats.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _isRunning.value = running
    }

    fun recordPing(result: PingResult) {
        synchronized(lock) {
            _latestPing.value = result

            val rawLatency = result.latencyMs
            val latency = when {
                rawLatency == null || rawLatency < 0f -> -1f
                rawLatency > 5000f -> 5000f
                else -> rawLatency
            }
            if (ringBuffer.size >= MAX_HISTORY_SIZE) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(PingPoint(latencyMs = latency, isInterruption = false))

            val snapshot = ringBuffer.toList()
            _history.value = snapshot
            recomputeStats(snapshot)
        }
    }

    fun recordInterruption(reason: String) {
        synchronized(lock) {
            if (ringBuffer.isNotEmpty() && !ringBuffer.last().isInterruption) {
                if (ringBuffer.size >= MAX_HISTORY_SIZE) {
                    ringBuffer.removeFirst()
                }
                ringBuffer.addLast(PingPoint(latencyMs = -2f, isInterruption = true, label = reason))
                val snapshot = ringBuffer.toList()
                _history.value = snapshot
                recomputeStats(snapshot)
            }
        }
    }

    private fun recomputeStats(list: List<PingPoint>) {
        var minVal = Float.MAX_VALUE
        var maxVal = 0f
        var sum = 0f
        var count = 0

        for (point in list) {
            if (!point.isInterruption && point.latencyMs >= 0) {
                val ms = point.latencyMs
                if (ms < minVal) minVal = ms
                if (ms > maxVal) maxVal = ms
                sum += ms
                count++
            }
        }

        if (count > 0) {
            _stats.value = PingStats(
                minMs = minVal,
                maxMs = maxVal,
                avgMs = sum / count,
                sampleCount = count
            )
        } else {
            _stats.value = PingStats()
        }
    }

    fun clear() {
        synchronized(lock) {
            ringBuffer.clear()
            _history.value = emptyList()
            _latestPing.value = null
            _stats.value = PingStats()
        }
    }

    /**
     * Replaces the UI-process mirror state from an IPC snapshot sent by the :overlay process.
     */
    fun replaceSnapshot(
        running: Boolean,
        latest: PingResult?,
        points: List<PingPoint>
    ) {
        synchronized(lock) {
            _isRunning.value = running
            _latestPing.value = latest
            ringBuffer.clear()
            val startIdx = (points.size - MAX_HISTORY_SIZE).coerceAtLeast(0)
            for (i in startIdx until points.size) {
                ringBuffer.addLast(points[i])
            }
            val snapshot = ringBuffer.toList()
            _history.value = snapshot
            recomputeStats(snapshot)
        }
    }
}
