package com.flowgen.ai

import com.flowgen.ai.account.AppVersionHeartbeat
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Heartbeat versi: maksimal sekali sehari, kecuali versi berubah. */
class AppVersionHeartbeatTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test
    fun firstReportIsDue() {
        assertTrue(AppVersionHeartbeat.shouldReport(0L, 0, 215, now))
    }

    @Test
    fun sameVersionWithinADayIsNotDue() {
        assertFalse(AppVersionHeartbeat.shouldReport(now - day / 2, 215, 215, now))
    }

    @Test
    fun sameVersionAfterADayIsDue() {
        assertTrue(AppVersionHeartbeat.shouldReport(now - day, 215, 215, now))
    }

    @Test
    fun versionChangeIsDueImmediately() {
        assertTrue(AppVersionHeartbeat.shouldReport(now - 60_000, 214, 215, now))
    }
}
