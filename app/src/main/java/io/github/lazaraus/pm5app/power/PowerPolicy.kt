package io.github.lazaraus.pm5app.power

import java.util.concurrent.atomic.AtomicLong

/**
 * Decides how much power the app may use, from how long ago something last happened.
 *
 * "Something" is any byte over the link, any terminal output (which includes the echo of what
 * the user types), or the client process using CPU (long local computations such as
 * `hf mf hardnested` send no data). Kept free of Android types so it can be unit-tested.
 *
 *  - [Level.ACTIVE] (activity within [activeHoldMs]): fast BLE connection interval, wake lock
 *    held, screen kept on (when the user's setting allows).
 *  - [Level.IDLE]: balanced BLE interval, no wake lock, normal screen timeout.
 *  - [Level.DORMANT] (nothing for [dormantAfterMs]): low-power BLE interval.
 */
class PowerPolicy(
    val activeHoldMs: Long = 15_000,
    val dormantAfterMs: Long = 180_000,
    val cpuBusyPercent: Double = 10.0,
) {
    enum class Level { ACTIVE, IDLE, DORMANT }

    init {
        require(activeHoldMs in 1 until dormantAfterMs)
    }

    // Long.MIN_VALUE / 2: "never", without overflowing now - last.
    private val lastActivity = AtomicLong(Long.MIN_VALUE / 2)

    /**
     * Record activity at [now] (a monotonic clock in ms). Thread-safe. Returns true when this
     * wakes the policy from IDLE or DORMANT, so the caller can raise power right away instead
     * of waiting for its next poll.
     */
    fun touch(now: Long): Boolean = now - lastActivity.getAndSet(now) >= activeHoldMs

    /** Forget past activity (e.g. on disconnect). */
    fun reset() = lastActivity.set(Long.MIN_VALUE / 2)

    fun level(now: Long): Level {
        val quiet = now - lastActivity.get()
        return when {
            quiet < activeHoldMs -> Level.ACTIVE
            quiet < dormantAfterMs -> Level.IDLE
            else -> Level.DORMANT
        }
    }

    /** Whether a CPU sample (see [CpuSampler.percent]) counts as activity. */
    fun cpuBusy(percent: Double?) = percent != null && percent >= cpuBusyPercent

    /** The user's "Keep screen on" choice. Stored by name, so the names are permanent. */
    enum class KeepScreenOn { WHILE_BUSY, ALWAYS, NEVER }

    companion object {
        fun keepScreenOn(setting: KeepScreenOn, clientRunning: Boolean, level: Level?): Boolean =
            clientRunning && when (setting) {
                KeepScreenOn.ALWAYS -> true
                KeepScreenOn.NEVER -> false
                KeepScreenOn.WHILE_BUSY -> level == Level.ACTIVE
            }
    }
}

/** CPU use of one process, from successive reads of `/proc/<pid>/stat`. */
object CpuSampler {

    /**
     * utime + stime (fields 14 and 15, in clock ticks) from a `/proc/<pid>/stat` line, or null
     * if it can't be parsed. The process name (field 2) may contain spaces and parentheses, so
     * fields are counted from the last ')'.
     */
    fun cpuTicks(statLine: String): Long? {
        val rest = statLine.substringAfterLast(") ", "").trim().split(' ')
        // rest[0] is field 3 (state), so field n is rest[n - 3].
        if (rest.size < 13) return null
        val utime = rest[11].toLongOrNull() ?: return null
        val stime = rest[12].toLongOrNull() ?: return null
        return utime + stime
    }

    /** Percent of one core used between two samples taken [elapsedMs] apart. */
    fun percent(prevTicks: Long, ticks: Long, elapsedMs: Long, ticksPerSecond: Long): Double? {
        if (elapsedMs <= 0 || ticksPerSecond <= 0 || ticks < prevTicks) return null
        return (ticks - prevTicks) * 1000.0 * 100.0 / (ticksPerSecond * elapsedMs)
    }
}
