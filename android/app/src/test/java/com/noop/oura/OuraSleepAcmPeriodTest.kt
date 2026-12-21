package com.noop.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 0x72 sleep_acm_period: fixtures are real records from a Ring 5 history drain. */
class OuraSleepAcmPeriodTest {
    private fun rec(ts: Long, vararg v: Int) =
        OuraRecord(type = 0x72, ringTimestamp = ts, payload = v.flatMap { listOf(it and 0xff, it shr 8) }.toIntArray())

    @Test fun tagIsKnownAndTierA() {
        assertEquals(OuraEventTag.SLEEP_ACM_PERIOD, OuraEventTag.fromRaw(0x72))
        assertEquals(TrustTier.TIER_A, OuraEventTag.SLEEP_ACM_PERIOD.tier)
    }

    @Test fun decodesSixLittleEndianValues() {
        // 7210 6a7f2e00 14002900080017001e000700
        val a = OuraDecoders.decodeSleepAcmPeriod(rec(3047274, 20, 41, 8, 23, 30, 7))!!
        assertEquals(3047274L, a.ringTimestamp)
        assertEquals(listOf(20, 41, 8, 23, 30, 7), a.values)
        assertEquals(69, a.activity)
    }

    @Test fun decodesValuesAboveOneByte() {
        // 7210 f0822e00 c0001c02c901280076000a00 (ring time 3048176)
        val a = OuraDecoders.decodeSleepAcmPeriod(rec(3048176, 192, 540, 457, 40, 118, 10))!!
        assertEquals(listOf(192, 540, 457, 40, 118, 10), a.values)
        assertEquals(1189, a.activity)
    }

    @Test fun shortBodyIsNullNotPadded() {
        val short = OuraRecord(type = 0x72, ringTimestamp = 1, payload = IntArray(10))
        assertNull(OuraDecoders.decodeSleepAcmPeriod(short))
    }

    @Test fun driverEmitsAnAcmEventForTheTag() {
        val ev = OuraDriver(ringGen = OuraRingGen.GEN3, authKey = IntArray(16)).ingest(rec(100, 1, 2, 3, 4, 5, 6))
        assertNotNull(ev.singleOrNull { it is OuraEvent.AcmPeriod })
    }
}
