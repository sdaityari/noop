package com.noop.ouraviews.spo2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OuraSpo2MapperTest {

    private val days = List(OuraSpo2Mapper.STRIP_NIGHTS) { Spo2Day("d$it", it * 86_400L) }

    private fun build(enabled: Boolean, values: Map<String, Double>) =
        OuraSpo2Mapper.build(enabled, days, values) { "t$it" }

    @Test
    fun toggleOff_isDisabledEvenWithStoredValues() {
        val state = build(false, mapOf("d13" to 97.0))
        assertEquals(Spo2Status.DISABLED, state.status)
        assertNull(state.latestPercent)
    }

    @Test
    fun noValues_isNoData() {
        assertEquals(Spo2Status.NO_DATA, build(true, emptyMap()).status)
    }

    @Test
    fun latestIsTheNewestNightWithAValue_andGapsStay() {
        val state = build(true, mapOf("d3" to 96.4, "d9" to 97.6))
        assertEquals(Spo2Status.READY, state.status)
        assertEquals(98, state.latestPercent)
        assertEquals("t${9 * 86_400L}", state.latestLabel)
        assertEquals(2, state.nightsWithValue)
        assertEquals(OuraSpo2Mapper.STRIP_NIGHTS, state.chart!!.points.size)
        assertEquals(12, state.chart!!.points.count { it.y == null })
    }
}
