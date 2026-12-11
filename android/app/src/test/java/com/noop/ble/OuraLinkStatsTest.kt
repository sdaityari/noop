package com.noop.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraLinkStatsTest {
    private val min = 60_000L

    @Test
    fun windowCountsOnlyTheLastHourButTotalKeepsEverything() {
        val w = OuraRateWindow()
        w.record(0)
        w.record(30 * min)
        w.record(59 * min)
        assertEquals(3, w.countInWindow(59 * min))
        assertEquals(2, w.countInWindow(90 * min))   // the t=0 event is now older than an hour
        assertEquals(3L, w.total)
    }

    @Test
    fun windowIsBoundedSoALoopCannotGrowMemory() {
        val w = OuraRateWindow(maxEntries = 100)
        repeat(10_000) { w.record(it.toLong()) }
        assertTrue(w.countInWindow(10_000) <= 100)
        assertEquals(10_000L, w.total)
    }

    @Test
    fun rateIsHiddenUntilFiveMinutesOfUptimeThenScaledToAFullHour() {
        val c = OuraLinkStatsCounters(startedAtMs = 0)
        repeat(4) { c.record(OuraLinkEvent.CONNECT, 1 * min) }
        assertNull(c.snapshot(4 * min).rows.first { it.event == OuraLinkEvent.CONNECT }.perHour)
        // 4 connects in 10 minutes of uptime -> 24/h.
        val row = c.snapshot(10 * min).rows.first { it.event == OuraLinkEvent.CONNECT }
        assertNotNull(row.perHour)
        assertEquals(24.0, row.perHour!!, 0.001)
        assertEquals(4, row.lastHour)
    }

    @Test
    fun afterAnHourTheRateIsTheRawLastHourCount() {
        val c = OuraLinkStatsCounters(startedAtMs = 0)
        repeat(30) { c.record(OuraLinkEvent.DB_WRITE, (100 + it) * 1000L) }
        val row = c.snapshot(2 * 60 * min).rows.first { it.event == OuraLinkEvent.DB_WRITE }
        assertEquals(0, row.lastHour)            // all older than an hour by then
        assertEquals(0.0, row.perHour!!, 0.001)
        assertEquals(30L, row.total)
    }

    @Test
    fun logLineNamesEveryCounterWithoutAddressesOrPayloads() {
        val c = OuraLinkStatsCounters(startedAtMs = 0)
        c.record(OuraLinkEvent.SYNC_PASS, min)
        val line = c.logLine(10 * min)
        OuraLinkEvent.values().forEach { assertTrue(line, line.contains(it.name.lowercase())) }
        assertTrue(line, line.startsWith("Oura: link stats"))
    }
}
