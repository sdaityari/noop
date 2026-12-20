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
    fun anActiveDayYieldsSeveralPocketsNotOneLine() {
        // 70 calm, 105 active, 72 calm, 95 active, 68 calm (each 6 buckets).
        val levels = listOf(70.0, 105.0, 72.0, 95.0, 68.0)
        val points = levels.flatMapIndexed { li, v -> (0 until 6).map { bucket(li * 6 + it, v + (it % 2)) } }
        val a = OuraHeartRateTrendLines.forDay(points, step, emptyList(), emptyList(), 55, start, end)
            .filter { it.kind == TrendKind.ACTIVITY }
        assertEquals(2, a.size)
        assertEquals(105.5, a[0].y, 0.01)
        assertEquals(95.5, a[1].y, 0.01)
        assertEquals(start + 6 * step, a[0].startX)
        assertEquals(start + 12 * step, a[0].endX)
    }

    @Test
    fun motionLowersTheBarForAModerateRise() {
        val points = (0 until 12).map { bucket(it, if (it < 6) 70.0 else 79.0) }
        val withoutMotion = OuraHeartRateTrendLines.forDay(points, step, emptyList(), emptyList(), 55, start, end)
        assertTrue(withoutMotion.none { it.kind == TrendKind.ACTIVITY })
        val motion = (6 until 12).map { MotionWindow(start + it * step, 120) }
        val withMotion = OuraHeartRateTrendLines.forDay(points, step, emptyList(), motion, 55, start, end)
            .filter { it.kind == TrendKind.ACTIVITY }
        assertEquals(1, withMotion.size)
        assertEquals(79.0, withMotion[0].y, 1e-9)
    }

    @Test
    fun tooFewBucketsIsNotALine() {
        val points = (0 until 2).map { bucket(it, 120.0) }
        val lines = OuraHeartRateTrendLines.forDay(points, step, emptyList(), emptyList(), 55, start, end)
        assertTrue(lines.none { it.kind == TrendKind.ACTIVITY })
    }

    @Test
    fun aFlatDayHasNoActivityLines() {
        val points = (0 until 30).map { bucket(it, 72.0 + it % 3) }
        val lines = OuraHeartRateTrendLines.forDay(points, step, emptyList(), emptyList(), 55, start, end)
        assertTrue(lines.none { it.kind == TrendKind.ACTIVITY })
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
