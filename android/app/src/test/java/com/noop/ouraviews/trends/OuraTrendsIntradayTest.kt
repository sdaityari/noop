package com.noop.ouraviews.trends

import com.noop.ouraviews.common.OuraScreenStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraTrendsIntradayTest {

    private val now = 1_800_000_000L

    private fun hr(range: TrendRange, samples: List<Pair<Long, Int>>) =
        OuraTrendsMapper.buildIntraday(TrendMetric.HEART_RATE, range, samples, now, spo2On = false)

    @Test
    fun rangePickerOffersTwentyFourHoursFirst() {
        assertEquals(listOf(1, 7, 30, 90), TrendRange.entries.map { it.days })
    }

    @Test
    fun onlyHeartRateAndBatteryAreIntraday() {
        assertEquals(setOf(TrendMetric.HEART_RATE, TrendMetric.BATTERY), TrendMetric.entries.filter { it.isIntraday }.toSet())
    }

    @Test
    fun dayRangeBucketsHalfHourlyAndKeepsGaps() {
        val state = hr(TrendRange.DAY, listOf(now - 3_600L to 60, now - 3_500L to 64, now - 600L to 90))
        val chart = state.chart!!
        assertEquals(OuraScreenStatus.READY, state.status)
        assertTrue(chart.timeAxis)
        assertEquals(2, chart.chart.points.size) // two buckets with data, the hour between is a gap
        assertEquals(62.0, chart.chart.points.first().y!!, 0.001) // median of 60 and 64
        assertEquals(90.0, chart.latest!!, 0.001)
        assertEquals(now - 24 * 3_600L, chart.chart.xStart)
        assertEquals(now, chart.chart.xEnd)
    }

    @Test
    fun readingsOutsideTheWindowAreIgnored() {
        val chart = hr(TrendRange.DAY, listOf(now - 90_000L to 50, now + 100L to 50, now - 60L to 70)).chart!!
        assertEquals(1, chart.chart.points.size)
        assertEquals(70.0, chart.latest!!, 0.001)
    }

    @Test
    fun emptyIntradayStaysReadySoThePickerStaysUsable() {
        val state = OuraTrendsMapper.buildIntraday(TrendMetric.BATTERY, TrendRange.WEEK, emptyList(), now, false)
        assertEquals(OuraScreenStatus.READY, state.status)
        assertNull(state.chart!!.latest)
        assertEquals(TrendRange.WEEK, state.range)
    }

    @Test
    fun bucketsGrowWithTheRange() {
        assertEquals(listOf(1_800L, 7_200L, 21_600L, 86_400L), TrendRange.entries.map { OuraTrendsMapper.bucketSec(it) })
    }

    @Test
    fun nightlyMetricOnTheDayRangeAsksForALongerRange() {
        val s = OuraTrendSeries(List(90) { TrendDay("d$it", it * 86_400L, restingHr = 55.0 + it % 3) })
        val state = OuraTrendsMapper.build(s, TrendMetric.RESTING_HR, TrendRange.DAY, false) { "t$it" }
        assertTrue(state.needsLongerRange)
        assertEquals(55.0 + 89 % 3, state.chart!!.latest!!, 0.001)
        assertFalse(OuraTrendsMapper.build(s, TrendMetric.RESTING_HR, TrendRange.WEEK, false) { "" }.needsLongerRange)
    }

    @Test
    fun pickerListsHeartRateAndBattery() {
        assertTrue(OuraTrendsMapper.offered(false).containsAll(listOf(TrendMetric.HEART_RATE, TrendMetric.BATTERY)))
    }
}
