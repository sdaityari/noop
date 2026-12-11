package com.noop.ouraviews.home

import com.noop.ouraviews.common.SeriesStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRangeTest {

    private val now = 1_800_000_000L

    @Test
    fun windowsAreTheDocumentedLengths() {
        assertEquals(86_400L, HomeRange.H24.seconds)
        assertEquals(7 * 86_400L, HomeRange.D7.seconds)
        assertEquals(30 * 86_400L, HomeRange.D30.seconds)
        assertEquals(now - 86_400L, HomeRangeFilter.windowStart(now, HomeRange.H24))
    }

    @Test
    fun sampleFilterKeepsBothEdgesAndDropsOutsiders() {
        val start = now - HomeRange.H24.seconds
        val samples = listOf(start - 1, start, start + 10, now, now + 1).map { it to 60 }
        val kept = HomeRangeFilter.samplesIn(samples, now, HomeRange.H24) { it.first }
        assertEquals(listOf(start, start + 10, now), kept.map { it.first })
    }

    @Test
    fun widerRangesKeepWhatNarrowerOnesDrop() {
        val twoDaysAgo = now - 2 * 86_400L
        val tenDaysAgo = now - 10 * 86_400L
        val samples = listOf(tenDaysAgo, twoDaysAgo, now - 60).map { it to 1 }
        fun n(r: HomeRange) = HomeRangeFilter.samplesIn(samples, now, r) { it.first }.size
        assertEquals(1, n(HomeRange.H24))
        assertEquals(2, n(HomeRange.D7))
        assertEquals(3, n(HomeRange.D30))
    }

    @Test
    fun dailyFilterTakesTheNewestDaysAndNothingFor24h() {
        val days = (1..90).toList()
        assertTrue(HomeRangeFilter.dailyIn(days, HomeRange.H24).isEmpty())
        assertEquals((84..90).toList(), HomeRangeFilter.dailyIn(days, HomeRange.D7))
        assertEquals((61..90).toList(), HomeRangeFilter.dailyIn(days, HomeRange.D30))
        assertEquals(listOf(1, 2), HomeRangeFilter.dailyIn(listOf(1, 2), HomeRange.D7))
    }

    @Test
    fun intradayChartIgnoresSamplesOutsideTheRange() {
        val samples = listOf(now - 3 * 86_400L to 90, now - 600 to 60)
        val chart = HomeSeries.intraday(samples, now, HomeRange.H24, HomeSeries.HR_BUCKET_SEC)
        assertEquals(1, chart.points.size)
        assertEquals(60.0, chart.points.single().y!!, 0.0)
        assertEquals(now - 86_400L, chart.xStart)
        assertEquals(now, chart.xEnd)
        assertEquals(SeriesStyle.LINE, chart.style)
    }

    @Test
    fun aMissingBucketIsAGapNotAJoin() {
        val b = HomeSeries.HR_BUCKET_SEC
        val start = now - HomeRange.H24.seconds
        // Buckets 0, 1 and 3 hold readings; bucket 2 is empty.
        val samples = listOf(start + 5 to 60, start + b + 5 to 62, start + 3 * b + 5 to 70)
        val chart = HomeSeries.intraday(samples, now, HomeRange.H24, b)
        val runs = com.noop.ouraviews.common.OuraSeries.segments(chart.points, chart.maxStep)
        assertEquals(2, runs.size)
        assertEquals(2, runs[0].size)
        assertEquals(1, runs[1].size)
    }

    @Test
    fun bucketsTakeTheMedianOfTheirReadings() {
        val start = now - HomeRange.H24.seconds
        val samples = listOf(start + 1 to 50, start + 2 to 90, start + 3 to 60)
        val chart = HomeSeries.intraday(samples, now, HomeRange.H24, HomeSeries.HR_BUCKET_SEC)
        assertEquals(60.0, chart.points.single().y!!, 0.0)
    }

    @Test
    fun dailyChartKeepsNullsAsGaps() {
        val chart = HomeSeries.daily(listOf(1.0, null, 3.0), bars = false)
        assertNull(chart.points[1].y)
        assertEquals(2L, chart.xEnd)
        val bars = HomeSeries.daily(listOf(1.0, null, 3.0), bars = true, includeZero = true)
        assertEquals(3L, bars.xEnd)
        assertEquals(SeriesStyle.BARS, bars.style)
    }
}
