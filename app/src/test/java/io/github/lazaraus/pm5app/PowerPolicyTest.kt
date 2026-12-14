package io.github.lazaraus.pm5app

import io.github.lazaraus.pm5app.power.CpuSampler
import io.github.lazaraus.pm5app.power.PowerPolicy
import io.github.lazaraus.pm5app.power.PowerPolicy.KeepScreenOn
import io.github.lazaraus.pm5app.power.PowerPolicy.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPolicyTest {

    private val policy = PowerPolicy(activeHoldMs = 15_000, dormantAfterMs = 180_000)

    @Test
    fun startsDormantUntilSomethingHappens() {
        assertEquals(Level.DORMANT, policy.level(0))
        assertEquals(Level.DORMANT, policy.level(1_000_000))
    }

    @Test
    fun levelsFollowTimeSinceLastActivity() {
        val t = 5_000_000L
        policy.touch(t)
        assertEquals(Level.ACTIVE, policy.level(t))
        assertEquals(Level.ACTIVE, policy.level(t + 14_999))
        assertEquals(Level.IDLE, policy.level(t + 15_000))
        assertEquals(Level.IDLE, policy.level(t + 179_999))
        assertEquals(Level.DORMANT, policy.level(t + 180_000))
    }

    @Test
    fun touchReportsOnlyTheWakeUp() {
        val t = 1_000L
        assertTrue("first activity wakes", policy.touch(t))
        assertFalse("still active", policy.touch(t + 100))
        assertFalse("still active", policy.touch(t + 14_000))
        assertTrue("woken again after going idle", policy.touch(t + 14_000 + 15_000))
    }

    @Test
    fun resetForgetsActivity() {
        policy.touch(10_000)
        policy.reset()
        assertEquals(Level.DORMANT, policy.level(10_001))
        assertTrue(policy.touch(10_002))
    }

    @Test
    fun cpuThreshold() {
        assertFalse(policy.cpuBusy(null))
        assertFalse(policy.cpuBusy(9.9))
        assertTrue(policy.cpuBusy(10.0))
        assertTrue(policy.cpuBusy(250.0))
    }

    @Test
    fun keepScreenOnFollowsSetting() {
        for (level in listOf(null, *Level.values())) {
            assertFalse(PowerPolicy.keepScreenOn(KeepScreenOn.ALWAYS, clientRunning = false, level))
            assertTrue(PowerPolicy.keepScreenOn(KeepScreenOn.ALWAYS, clientRunning = true, level))
            assertFalse(PowerPolicy.keepScreenOn(KeepScreenOn.NEVER, clientRunning = true, level))
            assertEquals(
                level == Level.ACTIVE,
                PowerPolicy.keepScreenOn(KeepScreenOn.WHILE_BUSY, clientRunning = true, level),
            )
        }
    }

    @Test
    fun keepScreenOnNamesArePermanent() {
        // Stored in SharedPreferences by name: renaming one resets users' choice.
        assertEquals(listOf("WHILE_BUSY", "ALWAYS", "NEVER"), KeepScreenOn.values().map { it.name })
    }

    @Test
    fun parsesProcStat() {
        // Real layout; the name contains a space and a ')'.
        val line = "12345 (proxmark3 (x)) S 1 12345 12345 34816 12345 4194560 1200 0 0 0 " +
            "731 269 0 0 20 0 3 0 99999 123456789 2048 18446744073709551615"
        assertEquals(1000L, CpuSampler.cpuTicks(line))
        assertEquals(5L, CpuSampler.cpuTicks("1 (sh) R 0 0 0 0 0 0 0 0 0 0 2 3"))
    }

    @Test
    fun rejectsBrokenProcStat() {
        assertNull(CpuSampler.cpuTicks(""))
        assertNull(CpuSampler.cpuTicks("12345 proxmark3 S 1 2 3"))
        assertNull(CpuSampler.cpuTicks("1 (sh) R 0 0 0"))
        assertNull(CpuSampler.cpuTicks("1 (sh) R 0 0 0 0 0 0 0 0 0 0 x 3"))
    }

    @Test
    fun cpuPercent() {
        // 100 ticks/s: 200 ticks in 2 s is one full core.
        assertEquals(100.0, CpuSampler.percent(0, 200, 2_000, 100)!!, 1e-9)
        assertEquals(5.0, CpuSampler.percent(1000, 1010, 2_000, 100)!!, 1e-9)
        assertEquals(0.0, CpuSampler.percent(7, 7, 2_000, 100)!!, 1e-9)
        assertNull("process restarted", CpuSampler.percent(500, 10, 2_000, 100))
        assertNull(CpuSampler.percent(0, 10, 0, 100))
    }
}
