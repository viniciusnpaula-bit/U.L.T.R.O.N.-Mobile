package com.viniciusnpaula.ultron_smart_island.model

/**
 * Estado de timer de foco / Pomodoro exibido na pílula e cartão expandido.
 */
data class TimerActivity(
    val label: String = "Foco",
    val totalDurationMs: Long,
    val remainingMs: Long,
    val isRunning: Boolean,
    val endEpochMs: Long,
    val startedAtMs: Long,
) {
    fun effectiveRemainingMs(nowMs: Long = System.currentTimeMillis()): Long {
        if (!isRunning) return remainingMs.coerceAtLeast(0L)
        return (endEpochMs - nowMs).coerceAtLeast(0L)
    }

    fun isFinished(nowMs: Long = System.currentTimeMillis()): Boolean =
        effectiveRemainingMs(nowMs) <= 0L

    fun progressFraction(nowMs: Long = System.currentTimeMillis()): Float {
        if (totalDurationMs <= 0L) return 0f
        val elapsed = (totalDurationMs - effectiveRemainingMs(nowMs)).coerceIn(0L, totalDurationMs)
        return (elapsed.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    }
}

object IslandTimerEngine {
    val quickPresetsMinutes: List<Int> = listOf(1, 5, 15, 25)

    fun createTimer(
        durationMinutes: Int,
        label: String = "Foco",
        nowMs: Long = System.currentTimeMillis(),
    ): TimerActivity {
        val safeMinutes = durationMinutes.coerceIn(1, 180)
        val totalMs = safeMinutes * 60_000L
        return TimerActivity(
            label = label.trim().ifBlank { "Foco" }.take(32),
            totalDurationMs = totalMs,
            remainingMs = totalMs,
            isRunning = true,
            endEpochMs = nowMs + totalMs,
            startedAtMs = nowMs,
        )
    }

    fun pause(
        timer: TimerActivity,
        nowMs: Long = System.currentTimeMillis(),
    ): TimerActivity {
        if (!timer.isRunning) return timer
        val rem = timer.effectiveRemainingMs(nowMs)
        return timer.copy(
            remainingMs = rem,
            isRunning = false,
            endEpochMs = nowMs + rem,
        )
    }

    fun resume(
        timer: TimerActivity,
        nowMs: Long = System.currentTimeMillis(),
    ): TimerActivity {
        if (timer.isRunning) return timer
        val rem = timer.remainingMs.coerceAtLeast(0L)
        return timer.copy(
            isRunning = rem > 0L,
            endEpochMs = nowMs + rem,
        )
    }

    fun addSeconds(
        timer: TimerActivity,
        deltaSeconds: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): TimerActivity {
        val deltaMs = deltaSeconds * 1000L
        val currentRem = timer.effectiveRemainingMs(nowMs)
        val nextRem = (currentRem + deltaMs).coerceAtLeast(0L)
        val nextTotal = maxOf(timer.totalDurationMs, nextRem)
        return timer.copy(
            totalDurationMs = nextTotal,
            remainingMs = nextRem,
            endEpochMs = if (timer.isRunning) nowMs + nextRem else timer.endEpochMs,
            isRunning = timer.isRunning && nextRem > 0L,
        )
    }

    fun formatRemaining(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val totalSec = (clamped + 999L) / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        return if (hours > 0L) {
            "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
        } else {
            "${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
        }
    }
}
