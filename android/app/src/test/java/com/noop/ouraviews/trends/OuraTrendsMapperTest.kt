package com.noop.ouraviews.trends

import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraTrendsMapperTest {

    private fun series(block: (Int) -> TrendDay) = OuraTrendSeries(List(90) { block(it) })

    private val full = series { i ->
        TrendDay("d$i", i * 86_400L, sleepScore = 70.0 + i % 10, readiness = 60.0, restingHr = 55.0,
            tempDevC = 0.1, timeAsleepMin = 420.0, spo2Pct = 97.0)
    }

    private fun build(s: OuraTrendSeries, m: TrendMetric, r: TrendRange, spo2: Boolean = false) =
        OuraTrendsMapper.build(s, m, r, spo2) { "t$it" }

    @Test
    fun rangesTakeTheNewestDays() {
        for (range in TrendRange.entries) {
            val chart = build(full, TrendMetric.SLEEP_SCORE, range).chart!!
            assertEquals(range.days, chart.chart.points.size)
            assertEquals(range.days, chart.dayLabels.size)
            assertEquals("t${89 * 86_400L}", chart.dayLabels.last())
        }
    }

    @Test
    fun gapsStayNull_andCountsAreHonest() {
        val gappy = series { i ->
            TrendDay("d$i", i * 86_400L, sleepScore = if (i % 2 == 0) 80.0 else null)
        }
        val chart = build(gappy, TrendMetric.SLEEP_SCORE, TrendRange.WEEK).chart!!
        assertEquals(7, chart.requestedDays)
        assertEquals(chart.chart.points.count { it.y != null }, chart.daysWithValue)
        assertTrue(chart.chart.points.any { it.y == null })
        assertEquals(80.0, chart.average!!, 1e-9)
    }

    @Test
    fun latestIsTheNewestDayWithAValue() {
        val s = series { i -> TrendDay("d$i", i * 86_400L, readiness = if (i == 85) 77.0 else null) }
        val chart = build(s, TrendMetric.READINESS, TrendRange.WEEK).chart!!
        assertEquals(77.0, chart.latest!!, 0.0)
        assertEquals("t${85 * 86_400L}", chart.latestLabel)
    }

    @Test
    fun metricWithNoValuesInRange_hasNoLatestOrAverage() {
        val s = series { i -> TrendDay("d$i", i * 86_400L, sleepScore = if (i < 10) 70.0 else null, readiness = 60.0) }
        val state = build(s, TrendMetric.SLEEP_SCORE, TrendRange.WEEK)
        assertEquals(OuraScreenStatus.READY, state.status)
        assertNull(state.chart!!.latest)
        assertNull(state.chart!!.average)
        assertEquals(0, state.chart!!.daysWithValue)
    }

    @Test
    fun spo2IsOfferedOnlyWhileTheToggleIsOn() {
        assertFalse(OuraTrendsMapper.offered(false).contains(TrendMetric.SPO2_CANDIDATE))
        assertTrue(OuraTrendsMapper.offered(true).contains(TrendMetric.SPO2_CANDIDATE))
        val off = build(full, TrendMetric.SPO2_CANDIDATE, TrendRange.MONTH, spo2 = false)
        assertEquals(TrendMetric.SLEEP_SCORE, off.metric)
        assertFalse(off.metrics.contains(TrendMetric.SPO2_CANDIDATE))
        val on = build(full, TrendMetric.SPO2_CANDIDATE, TrendRange.MONTH, spo2 = true)
        assertEquals(TrendMetric.SPO2_CANDIDATE, on.metric)
    }

    @Test
    fun spo2AloneDoesNotMakeTheScreenReadyWhileOff() {
        val onlySpo2 = series { i -> TrendDay("d$i", i * 86_400L, spo2Pct = 97.0) }
        assertEquals(OuraScreenStatus.NO_DATA, build(onlySpo2, TrendMetric.SLEEP_SCORE, TrendRange.MONTH).status)
        assertEquals(OuraScreenStatus.READY, build(onlySpo2, TrendMetric.SPO2_CANDIDATE, TrendRange.MONTH, true).status)
    }

    @Test
    fun noValues_isNoData() {
        val empty = series { TrendDay("d$it", it * 86_400L) }
        assertEquals(OuraScreenStatus.NO_DATA, build(empty, TrendMetric.READINESS, TrendRange.QUARTER).status)
    }

    @Test
    fun weekAndTemperatureDrawBars_othersDrawLines() {
        assertEquals(SeriesStyle.BARS, build(full, TrendMetric.SLEEP_SCORE, TrendRange.WEEK).chart!!.chart.style)
        assertEquals(SeriesStyle.BARS, build(full, TrendMetric.TEMP_DEVIATION, TrendRange.MONTH).chart!!.chart.style)
        assertEquals(SeriesStyle.LINE, build(full, TrendMetric.READINESS, TrendRange.MONTH).chart!!.chart.style)
    }
}
