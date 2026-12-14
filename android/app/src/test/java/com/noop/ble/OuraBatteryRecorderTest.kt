package com.noop.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraBatteryRecorderTest {

    @Test
    fun firstReadingIsStoredThenOnePerHour() {
        val s = OuraBatterySampler()
        assertTrue(s.accept(1_000L))
        assertFalse(s.accept(1_000L + 600L))
        assertFalse(s.accept(1_000L + 3_000L))
        assertTrue(s.accept(1_000L + 3_600L))
    }

    @Test
    fun aPollThatFiresSlightlyEarlyIsNotLost() {
        val s = OuraBatterySampler()
        assertTrue(s.accept(10_000L))
        assertTrue(s.accept(10_000L + 3_600L - 30L))
    }

    @Test
    fun recorderWritesDeviceTimeAndPercentAndFlagsCharging() {
        val rows = mutableListOf<com.noop.data.BatterySample>()
        var now = 5_000L
        var charging = false
        val r = OuraBatteryRecorder("ring", { rows += it }, { charging }, { now })
        r.onReading(80)
        now += 100; r.onReading(79)        // inside the hour: dropped
        now += 3_600; charging = true; r.onReading(100)
        r.onReading(150)                   // out of range: dropped
        assertEquals(2, rows.size)
        assertEquals(5_000L, rows[0].ts); assertEquals(80.0, rows[0].soc!!, 0.0); assertEquals(null, rows[0].charging)
        assertEquals(true, rows[1].charging)
    }
}
