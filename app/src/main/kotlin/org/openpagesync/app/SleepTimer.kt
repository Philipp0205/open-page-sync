package org.openpagesync.app

enum class SleepMode(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_15("15 min", 15),
    MIN_30("30 min", 30),
    MIN_45("45 min", 45),
    MIN_60("60 min", 60),
    END_OF_FILE("End of file", 0);

    val isCountdown: Boolean get() = minutes > 0
}

/** Result of a timer event: the new state, and whether playback has to pause now. */
data class SleepStep(val timer: SleepTimer, val pause: Boolean)

/** Immutable sleep timer state machine. Counting only advances while playing; the caller feeds ticks. */
data class SleepTimer(
    val mode: SleepMode = SleepMode.OFF,
    val remainingMs: Long = 0L,
    /** a paused countdown keeps its remaining time and ignores ticks */
    val paused: Boolean = false,
) {
    val active: Boolean get() = mode != SleepMode.OFF

    fun start(mode: SleepMode): SleepTimer = when {
        mode == SleepMode.OFF -> SleepTimer()
        mode.isCountdown -> SleepTimer(mode, mode.minutes * 60_000L)
        else -> SleepTimer(mode)
    }

    fun cancel(): SleepTimer = SleepTimer()

    fun pause(): SleepTimer = if (mode.isCountdown) copy(paused = true) else this

    fun resume(): SleepTimer = copy(paused = false)

    /** [elapsedMs] of playing time have passed. Pauses playback when a countdown reaches zero. */
    fun tick(elapsedMs: Long): SleepStep {
        if (!mode.isCountdown || paused || elapsedMs <= 0) return SleepStep(this, false)
        val left = remainingMs - elapsedMs
        return if (left <= 0) SleepStep(SleepTimer(), true) else SleepStep(copy(remainingMs = left), false)
    }

    /** The file being played ended. In End-of-file mode this pauses playback and turns the timer off. */
    fun onFileEnded(): SleepStep =
        if (mode == SleepMode.END_OF_FILE) SleepStep(SleepTimer(), true) else SleepStep(this, false)

    /** "12:05" while counting down, "End of file", or "" when off. */
    val display: String
        get() = when {
            mode == SleepMode.OFF -> ""
            mode == SleepMode.END_OF_FILE -> "End of file"
            else -> formatRemaining(remainingMs)
        }

    companion object {
        /** m:ss, rounded up to the next second so "0:00" only shows when done. */
        fun formatRemaining(ms: Long): String {
            val s = (ms.coerceAtLeast(0) + 999) / 1000
            return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)
        }
    }
}
