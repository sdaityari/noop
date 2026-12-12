package com.noop.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OuraBedtimePeriodTest {
    private fun bytes(vararg v: Int) = intArrayOf(*v)

    /** The body of a real Ring 5 record after its own ring time: start b1.., end 33.. (little endian). */
    private val real = bytes(0xa7, 0x0c, 0x43, 0x00, 0xb1, 0x8d, 0x46, 0x00)

    @Test
    fun decodesStartAndEndAsLittleEndianRingTimestamps() {
        val t = OuraBedtimePeriod.decode(0x76, real)
        assertNotNull(t)
        assertEquals(0x430ca7L, t!!.startRt)
        assertEquals(0x468db1L, t.endRt)
    }

    @Test
    fun anotherTagOrShortPayloadIsNotDecoded() {
        assertNull(OuraBedtimePeriod.decode(0x75, real))
        assertNull(OuraBedtimePeriod.decode(0x76, bytes(1, 2, 3, 4, 5, 6, 7)))
    }

    @Test
    fun endNotAfterStartIsRejected() {
        assertNull(OuraBedtimePeriod.decode(0x76, bytes(0x10, 0, 0, 0, 0x10, 0, 0, 0)))
        assertNull(OuraBedtimePeriod.decode(0x76, bytes(0x20, 0, 0, 0, 0x10, 0, 0, 0)))
    }

    @Test
    fun aWindowOverTwentyFourHoursIsRejected() {
        val over = OuraBedtimePeriod.MAX_SPAN_TICKS + 1
        val p = bytes(0, 0, 0, 0, (over and 0xFF).toInt(), ((over shr 8) and 0xFF).toInt(), ((over shr 16) and 0xFF).toInt(), 0)
        assertNull(OuraBedtimePeriod.decode(0x76, p))
        val ok = OuraBedtimePeriod.MAX_SPAN_TICKS
        val q = bytes(0, 0, 0, 0, (ok and 0xFF).toInt(), ((ok shr 8) and 0xFF).toInt(), ((ok shr 16) and 0xFF).toInt(), 0)
        assertNotNull(OuraBedtimePeriod.decode(0x76, q))
    }

    @Test
    fun highBytesAreUnsigned() {
        val t = OuraBedtimePeriod.decode(0x76, bytes(0, 0, 0, 0x80, 0x64, 0, 0, 0x80))!!
        assertEquals(0x80000000L, t.startRt)
        assertEquals(0x80000064L, t.endRt)
    }

    @Test
    fun mapsToUtcThroughTheAnchorAndIsNullWithoutOne() {
        val t = OuraBedtimePeriod.Ticks(1_000, 37_000)
        assertNull(OuraBedtimePeriod.toWindow(t) { null })
        val w = OuraBedtimePeriod.toWindow(t) { rt -> 1_800_000_000L + (rt - 1_000) / 10 }!!
        assertEquals(1_800_000_000L, w.startTs)
        assertEquals(1_800_003_600L, w.endTs)
    }
}
