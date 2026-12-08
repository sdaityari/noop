package com.noop.neonsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RawBlobCodecTest {
    @Test fun gzipJsonRoundTripThroughBase64() {
        val rows = listOf(listOf<Any?>(1L, 812L, null, "x"), listOf<Any?>(2L, 790L, 1.5, "y"))
        val bytes = RawBlobCodec.encode(rows)
        val back = RawBlobCodec.decode(RawBlobCodec.fromBase64(RawBlobCodec.toBase64(bytes)))
        assertEquals(2, back.size)
        assertEquals(null, back[0][2])
        assertEquals("y", back[1][3])
        assertEquals(1.5, (back[1][2] as Number).toDouble(), 0.0)
    }

    @Test fun postgresStyleBase64WithLineBreaksStillDecodes() {
        val bytes = RawBlobCodec.encode(List(500) { listOf<Any?>(it.toLong(), it * 3L) })
        val wrapped = RawBlobCodec.toBase64(bytes).chunked(76).joinToString("\n")
        assertEquals(500, RawBlobCodec.decode(RawBlobCodec.fromBase64(wrapped)).size)
    }

    @Test fun nonFiniteNumbersBecomeNullInsteadOfBreakingJson() {
        assertEquals(org.json.JSONObject.NULL, NeonRowCodec.jsonValue(Double.NaN))
        assertTrue(NeonRowCodec.jsonValue(3.5) is Double)
    }

    @Test fun minuteRangesMergeNearbyMinutes() {
        assertEquals(listOf(1L..10L, 500L..500L), MinuteRanges.merge(listOf(10L, 1L, 5L, 500L)))
    }
}
