package com.noop.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cadence defaults, reconnect backoff, sync schedule and the live-HR gate: all pure, no ring needed. */
class OuraCadenceConfigTest {
    private val d = OuraCadenceConfig()

    @Test
    fun documentedDefaultsAreTheShippedValues() {
        assertEquals(OuraLiveHrMode.WHEN_NEEDED, d.liveHrMode)
        assertEquals(60_000L, d.liveHrGraceMs)
        assertEquals(3 * 3_600_000L, d.historySyncIntervalMs)
        assertEquals(5 * 60_000L, d.backlogRetryMs)
        assertEquals(15 * 60_000L, d.foregroundSyncMinGapMs)
        assertEquals(3_000L, d.reconnectBaseMs)
        assertEquals(300_000L, d.reconnectCapMs)
        assertEquals(60_000L, d.stableLinkMs)
        assertTrue(d.advanceCursorFromStoredSamples)
    }

    @Test
    fun sanitizedNeverProducesAZeroMillisecondLoop() {
        val bad = OuraCadenceConfig(
            liveHrGraceMs = -5, historySyncIntervalMs = 0, backlogRetryMs = 0, foregroundSyncMinGapMs = 0,
            reconnectBaseMs = 0, reconnectCapMs = 0, stableLinkMs = 0,
        ).sanitized()
        assertEquals(0L, bad.liveHrGraceMs)
        assertEquals(15 * 60_000L, bad.historySyncIntervalMs)
        assertEquals(60_000L, bad.backlogRetryMs)
        assertEquals(60_000L, bad.foregroundSyncMinGapMs)
        assertEquals(1_000L, bad.reconnectBaseMs)
        assertTrue(bad.reconnectCapMs >= bad.reconnectBaseMs)
        assertEquals(5_000L, bad.stableLinkMs)
    }

    @Test
    fun sanitizedClampsAbsurdlyLargeValues() {
        val big = OuraCadenceConfig(historySyncIntervalMs = Long.MAX_VALUE, reconnectCapMs = Long.MAX_VALUE).sanitized()
        assertEquals(24 * 3_600_000L, big.historySyncIntervalMs)
        assertEquals(3_600_000L, big.reconnectCapMs)
    }

    @Test
    fun reconnectBackoffDoublesFromTheBaseAndHoldsAtTheCap() {
        val expected = listOf(3_000L, 6_000L, 12_000L, 24_000L, 48_000L, 96_000L, 192_000L, 300_000L, 300_000L)
        expected.forEachIndexed { i, ms -> assertEquals("attempt ${i + 1}", ms, OuraReconnectPolicy.nextDelayMs(i + 1, d)) }
    }

    @Test
    fun reconnectBackoffNeverOverflowsOrDropsBelowTheBase() {
        assertEquals(300_000L, OuraReconnectPolicy.nextDelayMs(64, d))
        assertEquals(300_000L, OuraReconnectPolicy.nextDelayMs(Int.MAX_VALUE, d))
        assertEquals(3_000L, OuraReconnectPolicy.nextDelayMs(0, d))
        assertEquals(3_000L, OuraReconnectPolicy.nextDelayMs(-4, d))
    }

    @Test
    fun reconnectCapBelowTheBaseIsLiftedToTheBase() {
        val c = OuraCadenceConfig(reconnectBaseMs = 10_000, reconnectCapMs = 2_000)
        assertEquals(10_000L, OuraReconnectPolicy.nextDelayMs(1, c))
        assertEquals(10_000L, OuraReconnectPolicy.nextDelayMs(5, c))
    }

    @Test
    fun periodicSyncUsesTheFullIntervalUnlessABacklogRemains() {
        assertEquals(3 * 3_600_000L, OuraSyncSchedule.nextFetchDelayMs(d, backlogPending = false))
        assertEquals(5 * 60_000L, OuraSyncSchedule.nextFetchDelayMs(d, backlogPending = true))
    }

    @Test
    fun backlogRetryNeverExceedsTheConfiguredInterval() {
        val c = OuraCadenceConfig(historySyncIntervalMs = 15 * 60_000L, backlogRetryMs = 60 * 60_000L)
        assertEquals(15 * 60_000L, OuraSyncSchedule.nextFetchDelayMs(c, backlogPending = true))
    }

    @Test
    fun foregroundSyncOnlyAfterTheMinimumGap() {
        val now = 10_000_000L
        assertTrue(OuraSyncSchedule.shouldSyncOnForeground(now, null, d))
        assertFalse(OuraSyncSchedule.shouldSyncOnForeground(now, now - 14 * 60_000L, d))
        assertTrue(OuraSyncSchedule.shouldSyncOnForeground(now, now - 15 * 60_000L, d))
    }

    @Test
    fun liveHrIsWantedOnlyWhileNoopIsOnScreenPlusGrace() {
        val now = 1_000_000L
        // On screen: wanted.
        assertTrue(OuraLiveHrPolicy.wanted(d, screenOn = true, foregroundActivities = 1, backgroundedAtMs = null, nowMs = now))
        // Screen on but NOOP not visible, never was: not wanted.
        assertFalse(OuraLiveHrPolicy.wanted(d, screenOn = true, foregroundActivities = 0, backgroundedAtMs = null, nowMs = now))
        // Just left: inside grace.
        assertTrue(OuraLiveHrPolicy.wanted(d, true, 0, now - 59_999, now))
        // Grace elapsed: off.
        assertFalse(OuraLiveHrPolicy.wanted(d, true, 0, now - 60_000, now))
        // Screen dark with a stale started-activity count: not on screen.
        assertFalse(OuraLiveHrPolicy.wanted(d, screenOn = false, foregroundActivities = 1, backgroundedAtMs = now - 120_000, nowMs = now))
    }

    @Test
    fun alwaysModeKeepsLiveHrOnRegardlessOfScreen() {
        val c = OuraCadenceConfig(liveHrMode = OuraLiveHrMode.ALWAYS)
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val noon = 12 * 3_600_000L
        assertTrue(OuraLiveHrPolicy.wanted(c, false, 0, 0L, noon, utc))
        assertNull(OuraLiveHrPolicy.msUntilGraceExpiry(c, 0L, noon, utc))
    }

    @Test
    fun graceExpiryCountdownIsExactAndNeverNegative() {
        assertEquals(40_000L, OuraLiveHrPolicy.msUntilGraceExpiry(d, backgroundedAtMs = 1_000L, nowMs = 21_000L))
        assertEquals(0L, OuraLiveHrPolicy.msUntilGraceExpiry(d, backgroundedAtMs = 1_000L, nowMs = 500_000L))
        assertNull(OuraLiveHrPolicy.msUntilGraceExpiry(d, backgroundedAtMs = null, nowMs = 5L))
    }

    @Test
    fun allDayLiveHrPausesOvernight() {
        val c = OuraCadenceConfig(liveHrMode = OuraLiveHrMode.ALWAYS)
        val utc = java.util.TimeZone.getTimeZone("UTC")
        fun at(h: Int, m: Int = 0) = (h * 60L + m) * 60_000L
        fun offScreen(t: Long) = OuraLiveHrPolicy.wanted(c, false, 0, 0L, t, utc)
        assertTrue(offScreen(at(21, 59)))
        assertFalse(offScreen(at(22)))
        assertFalse(offScreen(at(3)))
        assertFalse(offScreen(at(7, 59)))
        assertTrue(offScreen(at(8)))
        // NOOP on screen still gets live HR overnight.
        assertTrue(OuraLiveHrPolicy.wanted(c, true, 1, null, at(3), utc))
    }
}
