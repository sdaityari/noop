package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EstimatedHypnogramTest {
    private val start = 1_800_000_000L
    private val hours = 4
    private val end = start + hours * 3600L
    private val epochs = hours * 12

    /** One reading per minute; [bpm] gives the heart rate for the epoch index. */
    private fun hr(bpm: (Int) -> Int): List<HrPoint> =
        (0 until hours * 60).map { m -> HrPoint(start + m * 60L, bpm(m / 5)) }

    private fun motion(vararg byEpoch: Pair<Int, Int>) =
        byEpoch.map { (e, s) -> MotionWindow(start + e * 300L, s) }

    private fun letters(r: EstimatedHypnogram.Result, n: Int = epochs): String {
        val sb = StringBuilder()
        for (s in r.segments) {
            val c = when (s.stage) {
                SleepStage.WAKE -> 'W'; SleepStage.LIGHT -> 'L'; SleepStage.DEEP -> 'D'; SleepStage.REM -> 'R'
            }
            repeat(((s.endTs - s.startTs) / 300L).toInt().coerceAtLeast(1)) { sb.append(c) }
        }
        return sb.toString().take(n)
    }

    private fun at(r: EstimatedHypnogram.Result, epoch: Int): SleepStage =
        r.segments.first { start + epoch * 300L >= it.startTs && start + epoch * 300L < it.endTs }.stage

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
    fun segmentsTileTheWindowExactlyAndNeighboursDiffer() {
        val r = EstimatedHypnogram.estimate(start, end + 100, hr { 55 + (it % 7) }, null)!!
        assertEquals(start, r.segments.first().startTs)
        assertEquals(end + 100, r.segments.last().endTs)
        r.segments.zipWithNext().forEach { (a, b) ->
            assertEquals(a.endTs, b.startTs)
            assertTrue(a.stage != b.stage)
        }
    }

    @Test
    fun noisyHeartRateInsideAnEpochDoesNotMakeRem() {
        // The v1 bug: a wide spread of readings inside each epoch read as REM all night.
        val noisy = (0 until hours * 60).flatMap { m ->
            listOf(HrPoint(start + m * 60L, 62), HrPoint(start + m * 60L + 20, 87), HrPoint(start + m * 60L + 40, 47))
        }
        val r = EstimatedHypnogram.estimate(start, end, noisy, null)!!
        assertEquals("L".repeat(epochs), letters(r))
    }

    @Test
    fun aSingleBurstOfModerateMotionIsNotAnAwakening() {
        val r = EstimatedHypnogram.estimate(start, end, hr { 60 }, motion(20 to 20))!!
        assertTrue(r.segments.none { it.stage == SleepStage.WAKE })
    }

    @Test
    fun sustainedMotionWithAnElevatedHeartRateInTheMiddleIsAWake() {
        val h = hr { e -> if (e in 20..23) 70 else 60 }
        val r = EstimatedHypnogram.estimate(start, end, h, motion(20 to 20, 21 to 20, 22 to 20, 23 to 20))!!
        assertEquals(SleepStage.WAKE, at(r, 21))
    }

    @Test
    fun sustainedMotionWithACalmHeartRateInTheMiddleIsNotAWake() {
        // Restless but the heart is below its trend: turning over, not waking.
        val h = hr { e -> if (e in 20..23) 55 else 62 }
        val r = EstimatedHypnogram.estimate(start, end, h, motion(20 to 20, 21 to 20, 22 to 20, 23 to 20))!!
        assertTrue(r.segments.none { it.stage == SleepStage.WAKE })
    }

    @Test
    fun motionAtTheEdgeOfTheWindowIsEnoughForAWake() {
        val r = EstimatedHypnogram.estimate(start, end, hr { 60 }, motion(0 to 20, 1 to 20, epochs - 2 to 20, epochs - 1 to 20))!!
        assertEquals(SleepStage.WAKE, at(r, 0))
        assertEquals(SleepStage.WAKE, at(r, epochs - 1))
    }

    @Test
    fun remNeverFollowsAWakeDirectlyOrAppearsInTheFirstHour() {
        val h = hr { e -> if (e in 3..9) 66 else if (e in 10..30) 60 else 62 + (e % 3) }
        val r = EstimatedHypnogram.estimate(start, end, h, motion(0 to 25, 1 to 25, 2 to 25))!!
        for (e in 0 until 12) assertFalse(at(r, e) == SleepStage.REM)
        for (e in 1 until epochs) if (at(r, e - 1) == SleepStage.WAKE) assertFalse(at(r, e) == SleepStage.REM)
    }

    @Test
    fun isDeterministicAndIgnoresSamplesOutsideTheWindow() {
        val h = hr { 55 + (it % 7) } + listOf(HrPoint(start - 600, 200), HrPoint(end + 600, 200))
        val a = EstimatedHypnogram.estimate(start, end, h, null)
        assertEquals(a, EstimatedHypnogram.estimate(start, end, h, null))
        assertNotNull(a)
    }

    @Test
    fun aLongLateWakeEndsTheNight() {
        val h = hr { e -> if (e in 38..44) 76 else 60 }
        val m = motion(*(38..44).map { it to 80 }.toTypedArray())
        val r = EstimatedHypnogram.estimate(start, end, h, m)!!
        // One epoch before the movement: the 1-2-1 motion smoothing reaches it at the window edge.
        assertEquals(start + 37 * 300L, r.wakeTs)
        assertEquals(r.wakeTs, r.segments.last().endTs)
    }

    @Test
    fun aShortLateWakeDoesNotEndTheNight() {
        val h = hr { e -> if (e in 38..40) 76 else 60 }
        val r = EstimatedHypnogram.estimate(start, end, h, motion(38 to 80, 39 to 80, 40 to 80))!!
        assertEquals(end, r.wakeTs)
        assertEquals(SleepStage.WAKE, at(r, 39))
    }

    /**
     * Golden: the per-epoch median heart rate and motion seconds of one real Ring 5 night (Fri 11 Dec 2026,
     * the ring's own 00:25-08:12 window). It pins the current output so a threshold change is
     * visible in review. It guards behaviour, not accuracy: there is no reference staging for this night.
     */
    @Test
    fun realNightGolden() {
        val med = doubleArrayOf(82.0, 81.0, 77.0, 76.5, 76.0, 75.0, 75.0, 75.0, 75.0, 73.0, 72.0, 72.0, 71.0, 72.0, 71.5, 72.0, 66.0, 67.0, 67.0, 71.0, 71.0, 71.0, 68.0, 68.0, 68.0, 67.0, 64.0, 67.0, 67.0, 67.0, 67.0, 68.0, 68.0, 64.0, 66.0, 63.0, 64.0, 64.0, 64.0, 65.0, 65.0, 67.0, 68.0, 69.0, 65.0, 67.0, 68.0, 60.0, 64.0, 65.0, 65.0, 65.5, 63.0, 67.0, 66.0, 65.0, 64.0, 61.0, 63.0, 66.0, 65.0, 59.0, 63.0, 63.0, 59.0, 61.0, 61.0, 59.0, 60.0, 61.0, 59.0, 58.0, 61.0, 58.0, 58.0, 58.0, 59.0, 57.0, 60.0, 63.0, 63.5, 63.0, 64.0, 63.0, 67.0, 63.0, 59.5, 61.0, 58.0, 68.0, 61.0, 59.0, 60.0)
        val mot = intArrayOf(64, 22, 7, 6, 9, 10, 0, 5, 8, 0, 0, 0, 21, 3, 11, 8, 21, 1, 0, 10, 1, 1, 10, 6, 0, 0, 12, 0, 0, 0, 0, 0, 0, 11, 28, 3, 25, 12, 35, 12, 10, 3, 0, 1, 0, 0, 2, 9, 0, 0, 0, 4, 0, 0, 0, 12, 13, 4, 0, 0, 24, 0, 6, 8, 9, 2, 5, 7, 0, 14, 0, 7, 7, 12, 0, 0, 20, 0, 0, 0, 0, 0, 0, 0, 0, 0, 7, 8, 8, 26, 21, 23, 1)
        val s0 = 1_796_966_700L
        val hrPts = ArrayList<HrPoint>()
        val mo = ArrayList<MotionWindow>()
        for (i in med.indices) {
            val t = s0 + i * 300L + 10
            val lo = Math.floor(med[i]).toInt()
            hrPts.add(HrPoint(t, lo))
            if (med[i] != lo.toDouble()) hrPts.add(HrPoint(t + 1, lo + 1))
            mo.add(MotionWindow(s0 + i * 300L, mot[i]))
        }
        val r = EstimatedHypnogram.estimate(s0, s0 + 28_020L, hrPts, mo)!!
        assertEquals("WWLLLDDDDDDDLLLLLDDRRRDDLLLDDDDRRLLLLLLLLRRRRRRLLLLLLRRLLLLLLLLLLLLLLLLLLDDLLLLRRRRRRRLLLWWWL", letters(r, med.size))
    }

    // MARK: - 0x72 accelerometer periods

    /** Thirty-second 0x72 periods for the whole window at [activity], with [bursts] (epoch -> activity) on top. */
    private fun acm(activity: Int, vararg bursts: Pair<Int, Int>): List<AcmWindow> {
        val over = bursts.toMap()
        return (0 until hours * 120).map { k ->
            val e = k / 10
            AcmWindow(start + k * 30L, over[e] ?: activity)
        }
    }

    @Test
    fun acmSecondsAreMonotoneAndHitTheCalibrationPoints() {
        assertEquals(0, EstimatedHypnogram.acmMotionSeconds(0))
        assertEquals(0, EstimatedHypnogram.acmMotionSeconds(1_500))
        assertEquals(3, EstimatedHypnogram.acmMotionSeconds(4_000))
        assertEquals(10, EstimatedHypnogram.acmMotionSeconds(11_700))
        assertEquals(20, EstimatedHypnogram.acmMotionSeconds(17_000))
        assertEquals(45, EstimatedHypnogram.acmMotionSeconds(38_000))
        assertEquals(60, EstimatedHypnogram.acmMotionSeconds(1_000_000))
        var prev = 0
        for (v in 0..120_000 step 50) {
            val s = EstimatedHypnogram.acmMotionSeconds(v)
            assertTrue("not monotone at $v", s >= prev)
            prev = s
        }
    }

    @Test
    fun aStillAcmStreamChangesNothing() {
        val h = hr { 55 + (it % 7) }
        val without = EstimatedHypnogram.estimate(start, end, h, null)!!
        val with = EstimatedHypnogram.estimate(start, end, h, null, acm(85))!!
        assertEquals(letters(without), letters(with))
    }

    @Test
    fun acmAddsAnAwakeningThatMotionMissed() {
        val h = hr { 60 }
        val none = EstimatedHypnogram.estimate(start, end, h, motion())!!
        assertTrue(at(none, 20) != SleepStage.WAKE)
        val r = EstimatedHypnogram.estimate(start, end, h, motion(), acm(85, 20 to 100_000))!!
        assertEquals(SleepStage.WAKE, at(r, 20))
    }

    @Test
    fun acmNeverHidesMotionTheRingReported() {
        val h = hr { 60 }
        val r = EstimatedHypnogram.estimate(start, end, h, motion(20 to 61), acm(85))!!
        assertEquals(SleepStage.WAKE, at(r, 20))
    }

    @Test
    fun aRestlessEndingWithACalmHeartDoesNotEndTheNight() {
        val h = hr { e -> if (e >= 38) 56 else 62 }
        val moves = (38 until epochs).map { it to 25 }.toTypedArray()
        val r = EstimatedHypnogram.estimate(start, end, h, motion(*moves))!!
        assertEquals(end, r.wakeTs)
        assertTrue(r.segments.none { it.stage == SleepStage.WAKE })
    }

    @Test
    fun aRestlessEndingWithARaisedHeartStillEndsTheNight() {
        val h = hr { e -> if (e >= 38) 72 else 60 }
        val moves = (38 until epochs).map { it to 25 }.toTypedArray()
        val r = EstimatedHypnogram.estimate(start, end, h, motion(*moves))!!
        assertTrue(r.wakeTs < end)
    }
}
