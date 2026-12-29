package com.noop.ui

import androidx.compose.ui.graphics.Color
import com.noop.analytics.VitalBands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RingHealthVitals]: a ring sees RHR + skin temp, HRV as "Not from ring", and no SpO2 tile. */
class RingHealthVitalsTest {

    private fun vital(key: String, value: Double? = 50.0) = Vital(
        key = key, label = key, unit = "u", value = value,
        format = { String.format(java.util.Locale.US, "%.0f", it) },
        asOfLabel = "as of yesterday", rangeCaption = "range", readingDay = "2026-12-15",
        deltaText = "+1", sparkline = listOf(1.0, 2.0, 3.0), isEstimate = true,
        caveat = "unverified", secondary = "sec",
        missingCaption = "none",
        banding = VitalBands.Result(
            if (value == null) VitalBands.Band.NO_DATA else VitalBands.Band.IN_RANGE,
            VitalBands.Basis.PERSONAL, 14,
        ),
        metricColor = Color.Yellow,
    )

    private val all = listOf("resp", "spo2", "spo2raw", "rhr", "hrv", "skin").map { vital(it) }

    @Test
    fun spo2TilesNeverAppearForARing() {
        val keys = RingHealthVitals.forRing(all).map { it.key }
        assertFalse("spo2" in keys)
        assertFalse("spo2raw" in keys)
    }

    @Test
    fun ringTilesAreOrderedRealFirstThenNotFromRing() {
        assertEquals(listOf("rhr", "skin", "hrv"), RingHealthVitals.forRing(all).map { it.key })
    }

    @Test
    fun hrvAndRespCarryNoValueEvenWhenTheSourceRowHasOne() {
        // The source vitals above all hold a value, as a stale or ring-derived HRV would.
        for (v in RingHealthVitals.forRing(all).filter { RingHealthVitals.isNotFromRing(it.key) }) {
            assertNull(v.value)
            assertNull(v.formattedValue)
            assertTrue(v.sparkline.isEmpty())
            assertNull(v.deltaText)
            assertNull(v.secondary)
            assertNull(v.caveat)
            assertEquals(VitalBands.Band.NO_DATA, v.banding.band)
            assertEquals(RingHealthVitals.NOT_FROM_RING_CAPTION, v.stateCaption)
        }
    }

    @Test
    fun realRingVitalsPassThroughUntouched() {
        val out = RingHealthVitals.forRing(all).associateBy { it.key }
        assertEquals(50.0, out.getValue("rhr").value!!, 0.0)
        assertEquals(50.0, out.getValue("skin").value!!, 0.0)
        assertEquals(listOf(1.0, 2.0, 3.0), out.getValue("rhr").sparkline)
    }

    @Test
    fun onlyHrvAndRespAreNotFromRing() {
        assertTrue(RingHealthVitals.isNotFromRing("hrv"))
        // WHOOP-only, disabled in this fork
        // assertTrue(RingHealthVitals.isNotFromRing("resp"))
        assertFalse(RingHealthVitals.isNotFromRing("rhr"))
        assertFalse(RingHealthVitals.isNotFromRing("skin"))
    }

    @Test
    fun hrvShowsTheRingsOwnNightWhenItHasOneAndNothingElseDoes() {
        val ring = mapOf("2026-12-18" to 44.0, "2026-12-19" to 47.0, "2026-12-20" to 52.0)
        val hrv = RingHealthVitals.forRing(all, ring).first { it.key == "hrv" }
        assertEquals(52.0, hrv.value!!, 0.0)
        assertEquals("52 u", hrv.formattedValue)
        assertEquals("(+5)", hrv.deltaText)
        assertEquals("2026-12-20", hrv.readingDay)
        assertEquals(listOf(44.0, 47.0, 52.0), hrv.sparkline)
        // No band, no in-range claim, no stale flags from the source row; the caption says it is the ring's.
        assertEquals(VitalBands.Band.NO_DATA, hrv.banding.band)
        assertEquals(RingHealthVitals.RING_HRV_CAPTION, hrv.stateCaption)
        assertNull(hrv.caveat)
        assertNull(hrv.secondary)
        // WHOOP-only, disabled in this fork
        // // Respiratory rate is still the placeholder.
        // WHOOP-only, disabled in this fork
        // assertNull(RingHealthVitals.forRing(all, ring).first { it.key == "resp" }.value)
    }

    @Test
    fun aSelectedDayWithoutAReportFallsBackToThePlaceholder() {
        val ring = mapOf("2026-12-20" to 52.0)
        val hrv = RingHealthVitals.forRing(all, ring, dayKey = "2026-12-19").first { it.key == "hrv" }
        assertNull(hrv.value)
        assertEquals(RingHealthVitals.NOT_FROM_RING_CAPTION, hrv.stateCaption)
        assertEquals(52.0, RingHealthVitals.forRing(all, ring, dayKey = "2026-12-20").first { it.key == "hrv" }.value!!, 0.0)
    }

    @Test
    fun theFirstNightHasNoDelta() {
        val hrv = RingHealthVitals.forRing(all, mapOf("2026-12-20" to 52.0)).first { it.key == "hrv" }
        assertNull(hrv.deltaText)
    }
}
