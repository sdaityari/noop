package com.noop.ringalerts

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RingAlertPolicy]: the four ring alerts as pure decisions. */
class RingAlertPolicyTest {

    private val ny = TimeZone.getTimeZone("America/New_York")
    private val nyZone = ZoneId.of("America/New_York")

    private fun ts(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, nyZone).toEpochSecond()

    // MARK: Low battery

    @Test
    fun lowBatteryFiresOnceThenRearmsOnRecovery() {
        val first = RingAlertPolicy.lowBattery(pct = 14, charging = null, lowAlerted = false)
        assertTrue(first.fire)
        assertTrue(first.newLowAlerted)
        val again = RingAlertPolicy.lowBattery(pct = 13, charging = null, lowAlerted = first.newLowAlerted)
        assertFalse(again.fire)
        // Hovering at 20% is not recovery (re-arm is at 25%), so still silent.
        val hover = RingAlertPolicy.lowBattery(pct = 20, charging = null, lowAlerted = again.newLowAlerted)
        assertFalse(hover.fire)
        assertTrue(hover.newLowAlerted)
        val recovered = RingAlertPolicy.lowBattery(pct = 80, charging = null, lowAlerted = hover.newLowAlerted)
        assertFalse(recovered.newLowAlerted)
        assertTrue(RingAlertPolicy.lowBattery(pct = 10, charging = null, lowAlerted = recovered.newLowAlerted).fire)
    }

    @Test
    fun lowBatteryIsSilentWhileChargingOrUnknown() {
        assertFalse(RingAlertPolicy.lowBattery(pct = 5, charging = true, lowAlerted = false).fire)
        val none = RingAlertPolicy.lowBattery(pct = null, charging = null, lowAlerted = true)
        assertFalse(none.fire)
        assertTrue("an unknown reading must not clear the latch", none.newLowAlerted)
    }

    // MARK: No sync

    @Test
    fun noSyncFiresAfterADayOnceForTheSameLastData() {
        val last = 1_000_000L
        val day = RingAlertConfig.NO_SYNC_AFTER_SEC
        assertFalse(RingAlertPolicy.noSync(last, last + day - 1, null).fire)
        val d = RingAlertPolicy.noSync(last, last + day, null)
        assertTrue(d.fire)
        assertEquals(day, d.ageSeconds)
        assertFalse(RingAlertPolicy.noSync(last, last + 3 * day, alertedForTs = last).fire)
        // Fresh data, then another day of silence, is a new event.
        val newer = last + 2 * day
        assertTrue(RingAlertPolicy.noSync(newer, newer + day, alertedForTs = last).fire)
    }

    @Test
    fun noSyncIgnoresNoDataAndClockProblems() {
        assertFalse(RingAlertPolicy.noSync(null, 5_000_000L, null).fire)
        assertFalse(RingAlertPolicy.noSync(lastDataTs = 9_000_000L, nowSec = 1_000_000L, alertedForTs = null).fire)
    }

    @Test
    fun lastDataTsPicksNewestAndDropsFutureValues() {
        val now = 10_000L
        assertEquals(9_000L, RingAlertPolicy.lastDataTs(batteryTs = 9_000L, hrTs = 8_000L, nowSec = now))
        assertEquals(8_000L, RingAlertPolicy.lastDataTs(batteryTs = 8_000L, hrTs = null, nowSec = now))
        val future = now + RingAlertConfig.CLOCK_SKEW_SEC + 1
        assertEquals(8_000L, RingAlertPolicy.lastDataTs(batteryTs = future, hrTs = 8_000L, nowSec = now))
        assertNull(RingAlertPolicy.lastDataTs(batteryTs = future, hrTs = null, nowSec = now))
        assertNull(RingAlertPolicy.lastDataTs(null, null, now))
    }

    // MARK: Overnight window (time zone and DST)

    @Test
    fun noWindowBeforeTenAm() {
        assertNull(RingAlertPolicy.overnightWindow(ts(2026, 6, 10, 9, 59), ny))
        assertNotNull(RingAlertPolicy.overnightWindow(ts(2026, 6, 10, 10, 0), ny))
    }

    @Test
    fun ordinaryNightIsFourteenHours() {
        val w = RingAlertPolicy.overnightWindow(ts(2026, 6, 10, 12), ny)!!
        assertEquals(ts(2026, 6, 9, 20), w.startTs)
        assertEquals(ts(2026, 6, 10, 10), w.endTs)
        assertEquals(14L * 3600L, w.endTs - w.startTs)
        assertEquals("2026-06-10", w.dayKey)
    }

    @Test
    fun springForwardNightIsThirteenHours() {
        // 2026-03-08: clocks jump 02:00 -> 03:00 in New York, so the night has one hour fewer.
        val w = RingAlertPolicy.overnightWindow(ts(2026, 3, 8, 12), ny)!!
        assertEquals(ts(2026, 3, 7, 20), w.startTs)
        assertEquals(13L * 3600L, w.endTs - w.startTs)
        assertEquals("2026-03-08", w.dayKey)
    }

    @Test
    fun fallBackNightIsFifteenHours() {
        // 2026-11-01: clocks repeat 01:00-02:00, so the night has one hour more.
        val w = RingAlertPolicy.overnightWindow(ts(2026, 11, 1, 12), ny)!!
        assertEquals(ts(2026, 10, 31, 20), w.startTs)
        assertEquals(15L * 3600L, w.endTs - w.startTs)
        assertEquals("2026-11-01", w.dayKey)
    }

    @Test
    fun theSameInstantIsADifferentMorningInAnotherZone() {
        val now = ts(2026, 6, 10, 12) // 12:00 New York = 18:00 in Berlin
        assertEquals("2026-06-10", RingAlertPolicy.overnightWindow(now, ny)!!.dayKey)
        val tokyo = TimeZone.getTimeZone("Asia/Tokyo") // 01:00 the next day: still before 10:00
        assertNull(RingAlertPolicy.overnightWindow(now, tokyo))
    }

    // MARK: Not worn

    private val window = OvernightWindow(startTs = 1_000_000L, endTs = 1_050_400L, dayKey = "2026-06-10")
    private val settled = window.endTs + RingAlertConfig.NOT_WORN_SETTLE_SEC

    private fun worn(
        now: Long = settled,
        last: Long? = window.endTs + 60,
        session: Boolean = false,
        hr: Int = 0,
        alerted: String? = null,
    ) = RingAlertPolicy.notWorn(window, now, last, session, hr, alerted)

    @Test
    fun notWornFiresWhenHeardFromButNothingOvernight() {
        assertTrue(worn())
    }

    @Test
    fun notWornWaitsForTheMorningDrainAndStopsBeingOffered() {
        assertFalse(worn(now = settled - 1))
        assertTrue(worn(now = window.endTs + RingAlertConfig.NOT_WORN_LATEST_SEC))
        assertFalse(worn(now = window.endTs + RingAlertConfig.NOT_WORN_LATEST_SEC + 1))
    }

    @Test
    fun notWornIsSilentWhenTheRingWasNotHeardFromSinceTheNight() {
        assertFalse("a missed sync is the no-sync alert's job", worn(last = window.endTs - 1))
        assertFalse(worn(last = null))
        assertFalse("clock problem", worn(last = settled + RingAlertConfig.CLOCK_SKEW_SEC + 1))
    }

    @Test
    fun notWornIsSilentWhenThereIsOvernightData() {
        assertFalse(worn(session = true))
        assertFalse(worn(hr = RingAlertConfig.MIN_OVERNIGHT_HR_SAMPLES))
        assertTrue(worn(hr = RingAlertConfig.MIN_OVERNIGHT_HR_SAMPLES - 1))
    }

    @Test
    fun notWornFiresOncePerMorning() {
        assertFalse(worn(alerted = "2026-06-10"))
        assertTrue(worn(alerted = "2026-06-09"))
    }

    // MARK: Out of range

    @Test
    fun onlyALinkThatWasUpStartsTheTimer() {
        assertTrue(RingAlertPolicy.startsDownTimer(RingLink.UP, RingLink.DOWN))
        assertFalse(RingAlertPolicy.startsDownTimer(RingLink.DOWN, RingLink.DOWN))
        assertFalse("never reached since launch", RingAlertPolicy.startsDownTimer(RingLink.NOT_RING, RingLink.DOWN))
        assertFalse(RingAlertPolicy.startsDownTimer(RingLink.UP, RingLink.NOT_RING))
        assertFalse(RingAlertPolicy.startsDownTimer(RingLink.DOWN, RingLink.UP))
    }

    @Test
    fun linkStateIsNotRingForAnyOtherDevice() {
        assertEquals(RingLink.NOT_RING, RingAlertPolicy.linkState(activeIsRing = false, authenticated = true))
        assertEquals(RingLink.UP, RingAlertPolicy.linkState(activeIsRing = true, authenticated = true))
        assertEquals(RingLink.DOWN, RingAlertPolicy.linkState(activeIsRing = true, authenticated = false))
    }

    @Test
    fun delayCountsDownToTheThresholdAndNeverGoesNegative() {
        val min = RingAlertConfig.OUT_OF_RANGE_MINUTES * 60_000L
        assertEquals(min, RingAlertPolicy.outOfRangeDelayMs(downSinceMs = 5_000L, nowMs = 5_000L))
        assertEquals(min - 1_000L, RingAlertPolicy.outOfRangeDelayMs(downSinceMs = 5_000L, nowMs = 6_000L))
        assertEquals(0L, RingAlertPolicy.outOfRangeDelayMs(downSinceMs = 5_000L, nowMs = 5_000L + min + 1))
    }
}
