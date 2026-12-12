package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimatedHypnogramTest {
    private val start = 1_800_000_000L
    private val hours = 4
    private val end = start + hours * 3600L

    /** One reading per minute; [bpm] gives the heart rate for the epoch index. */
    private fun hr(bpm: (Int) -> Int): List<HrPoint> =
        (0 until hours * 60).map { m -> HrPoint(start + m * 60L, bpm(m / 5)) }

    @Test
    fun tooShortAWindowIsNull() {
        assertNull(EstimatedHypnogram.estimate(start, start + 20 * 60, hr { 60 }, null))
    }

    @Test
    fun thinHeartRateIsNullNotAGuess() {
        val sparse = hr { 60 }.filter { (it.ts - start) / 300 % 3 == 0L }
        assertNull(EstimatedHypnogram.estimate(start, end, sparse, null))
    }

    @Test
    fun segmentsTileTheWindowExactly() {
        val r = EstimatedHypnogram.estimate(start, end + 100, hr { 55 + (it % 7) }, null)!!
        assertEquals(start, r.segments.first().startTs)
        assertEquals(end + 100, r.segments.last().endTs)
        r.segments.zipWithNext().forEach { (a, b) ->
            assertEquals(a.endTs, b.startTs)
            assertTrue(a.stage != b.stage)
        }
    }

    @Test
    fun aStillLowSteadyBlockReadsDeepAndAnElevatedMovingBlockReadsAwake() {
        val h = hr { e -> if (e < 10) 75 else if (e < 30) 50 else 60 }
        val motion = (0 until 10).map { MotionWindow(start + it * 300L, 40) }
        val r = EstimatedHypnogram.estimate(start, end, h, motion)!!
        fun stageAt(ts: Long) = r.segments.first { ts >= it.startTs && ts < it.endTs }.stage
        assertEquals(SleepStage.WAKE, stageAt(start + 60))
        assertEquals(SleepStage.DEEP, stageAt(start + 20 * 300L))
        assertEquals(SleepStage.LIGHT, stageAt(start + 40 * 300L))
    }

    @Test
    fun swingingHeartRateWithoutMotionReadsRem() {
        val h = (0 until hours * 60).map { m ->
            val e = m / 5
            val bpm = if (e in 20..30) (if (m % 2 == 0) 58 else 70) else 56
            HrPoint(start + m * 60L, bpm)
        }
        val r = EstimatedHypnogram.estimate(start, end, h, null)!!
        assertTrue(r.segments.any { it.stage == SleepStage.REM })
    }

    @Test
    fun isDeterministicAndIgnoresSamplesOutsideTheWindow() {
        val h = hr { 55 + (it % 7) } + listOf(HrPoint(start - 600, 200), HrPoint(end + 600, 200))
        val a = EstimatedHypnogram.estimate(start, end, h, null)
        assertEquals(a, EstimatedHypnogram.estimate(start, end, h, null))
        assertNotNull(a)
    }
}
