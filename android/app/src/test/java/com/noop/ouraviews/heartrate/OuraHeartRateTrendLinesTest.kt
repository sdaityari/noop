package com.noop.ouraviews.heartrate

import com.noop.analytics.oura.MotionWindow
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.TrendKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraHeartRateTrendLinesTest {

    private val start = 20_000L * 86_400L
    private val end = start + 86_400L
    private val step = OuraHeartRateMapper.BUCKET_SEC

    private fun bucket(i: Int, bpm: Double) = SeriesPoint(start + i * step, bpm)

    @Test
    fun sleepIsOneLineAveragedOverTheLongestStretch() {
        val points = (0 until 12).map { bucket(it, 50.0 + it % 2) }
        val sleep = listOf((start..start + 12 * step), (start + 20 * step..start + 21 * step))
        val lines = OuraHeartRateTrendLines.forDay(points, step, sleep, emptyList(), null, start, end)
        val s = lines.filter { it.kind == TrendKind.SLEEP }
        assertEquals(1, s.size)
        assertEquals(50.5, s[0].y, 1e-9)
    }

    @Test
    fun motionStretchBecomesOneActivityLineAndBridgesShortGaps() {
        val points = (0 until 10).map { bucket(it, if (it in 2..7) 100.0 else 70.0) }
        // Buckets 2,3,5,6,7 have motion; bucket 4 is a one-bucket gap that gets bridged.
        val motion = listOf(2, 3, 5, 6, 7).map { MotionWindow(start + it * step, 120) }
        val lines = OuraHeartRateTrendLines.forDay(points, step, emptyList(), motion, null, start, end)
        val a = lines.filter { it.kind == TrendKind.ACTIVITY }
        assertEquals(1, a.size)
        assertEquals(start + 2 * step, a[0].startX)
        assertEquals(start + 8 * step, a[0].endX)
        assertEquals(100.0, a[0].y, 1e-9)
    }

    @Test
    fun aShortBurstIsNotALine() {
        val points = (0 until 6).map { bucket(it, 110.0) }
        val motion = listOf(1, 2).map { MotionWindow(start + it * step, 120) }
        val lines = OuraHeartRateTrendLines.forDay(points, step, emptyList(), motion, null, start, end)
        assertTrue(lines.none { it.kind == TrendKind.ACTIVITY })
    }

    @Test
    fun withoutMotionElevatedHrAboveRestingCountsAsActive() {
        val points = (0 until 8).map { bucket(it, if (it in 2..5) 110.0 else 60.0) }
        val lines = OuraHeartRateTrendLines.forDay(points, step, emptyList(), emptyList(), 55, start, end)
        val a = lines.single { it.kind == TrendKind.ACTIVITY }
        assertEquals(110.0, a.y, 1e-9)
    }

    @Test
    fun restingIsAFullWidthDashedReference() {
        val points = (0 until 4).map { bucket(it, 60.0) }
        val r = OuraHeartRateTrendLines.forDay(points, step, emptyList(), emptyList(), 52, start, end)
            .single { it.kind == TrendKind.RESTING }
        assertTrue(r.dashed)
        assertEquals(52.0, r.y, 1e-9)
        assertEquals(start, r.startX)
        assertEquals(end, r.endX)
    }

    @Test
    fun trendWeekIsOneAverageAndMonthIsWeeklyBlocksFromTheNewestDay() {
        val week = List<Double?>(7) { 50.0 + it }
        val one = OuraHeartRateTrendLines.forTrend(week, RestingRange.WEEK)
        assertEquals(1, one.size)
        assertEquals(53.0, one[0].y, 1e-9)

        val month = List<Double?>(30) { 60.0 }
        val blocks = OuraHeartRateTrendLines.forTrend(month, RestingRange.MONTH)
        // 4 full weeks + a 2-day remainder that is too thin to draw.
        assertEquals(4, blocks.size)
        assertEquals(29L, blocks.last().endX)
        assertEquals(2L, blocks.first().startX)
    }

    @Test
    fun trendBlockWithTooFewNightsIsSkipped() {
        val values = List<Double?>(7) { if (it < 2) 55.0 else null }
        assertTrue(OuraHeartRateTrendLines.forTrend(values, RestingRange.WEEK).isEmpty())
    }
}
