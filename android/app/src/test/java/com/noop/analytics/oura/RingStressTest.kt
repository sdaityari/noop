package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingStressTest {
    private val usual = listOf(50.0, 48.0, 52.0, 50.0, 49.0, 51.0)

    private fun inputs(
        hrv: Double? = 50.0, prior: List<Double> = usual,
        calm: Double? = 66.0, epochs: Int = 20, rest: Double? = 58.0,
        sleepMin: Double? = 480.0, eff: Double? = 92.0,
    ) = RingStress.Inputs(hrv, prior, calm, epochs, rest, sleepMin, eff)

    @Test fun anOrdinaryDayScoresLow() {
        val r = RingStress.score(inputs())!!
        assertTrue("score ${r.score}", r.score <= 30)
        assertEquals(3, r.components.size)
    }

    @Test fun lowHrvHighHrAndShortSleepScoresHigh() {
        val r = RingStress.score(inputs(hrv = 30.0, calm = 90.0, sleepMin = 300.0, eff = 70.0))!!
        assertEquals(RingStress.Level.HIGH, r.level)
    }

    @Test fun componentsHitTheirDocumentedAnchors() {
        val r = RingStress.score(inputs())!!
        val byKey = r.components.associateBy { it.key }
        assertEquals(50, byKey[RingStress.Key.HRV]!!.stress)          // last night == usual
        assertEquals(0, byKey[RingStress.Key.HEART_RATE]!!.stress)    // 8 bpm above resting
        assertEquals(0, byKey[RingStress.Key.SLEEP]!!.stress)         // 8 h, 92 %
        val worst = RingStress.score(inputs(calm = 88.0, sleepMin = 300.0, eff = 65.0))!!.components.associateBy { it.key }
        assertEquals(100, worst[RingStress.Key.HEART_RATE]!!.stress)
        assertEquals(100, worst[RingStress.Key.SLEEP]!!.stress)
    }

    @Test fun moreHrvThanUsualLowersStressAndLessRaisesIt() {
        val up = RingStress.score(inputs(hrv = 62.0))!!.components.first { it.key == RingStress.Key.HRV }.stress
        val down = RingStress.score(inputs(hrv = 38.0))!!.components.first { it.key == RingStress.Key.HRV }.stress
        assertTrue(up < 50 && down > 50)
    }

    @Test fun aMissingComponentIsLeftOutAndTheRestReweighted() {
        val r = RingStress.score(inputs(hrv = null))!!
        assertEquals(listOf(RingStress.Key.HEART_RATE, RingStress.Key.SLEEP), r.components.map { it.key })
    }

    @Test fun tooFewComponentsIsNullNotAGuess() {
        assertNull(RingStress.score(inputs(hrv = null, calm = null)))
        assertNull(RingStress.score(inputs(prior = listOf(50.0, 51.0), calm = null)))   // short HRV baseline
        assertNull(RingStress.score(inputs(epochs = 3, hrv = null)))                    // too little calm HR
    }

    @Test fun scoreIsMonotoneInEachInput() {
        var prev = -1
        for (hrv in listOf(70.0, 60.0, 50.0, 40.0, 30.0)) {
            val s = RingStress.score(inputs(hrv = hrv))!!.score
            assertTrue(s >= prev); prev = s
        }
        prev = -1
        for (calm in listOf(60.0, 70.0, 80.0, 90.0)) {
            val s = RingStress.score(inputs(calm = calm))!!.score
            assertTrue(s >= prev); prev = s
        }
        prev = -1
        for (m in listOf(520.0, 480.0, 420.0, 360.0, 300.0)) {
            val s = RingStress.score(inputs(sleepMin = m))!!.score
            assertTrue(s >= prev); prev = s
        }
    }

    @Test fun levelBoundaries() {
        assertEquals(RingStress.Level.RELAXED, RingStress.level(24))
        assertEquals(RingStress.Level.STEADY, RingStress.level(25))
        assertEquals(RingStress.Level.ELEVATED, RingStress.level(50))
        assertEquals(RingStress.Level.HIGH, RingStress.level(75))
    }

    // MARK: calm daytime heart rate

    private val from = 1_800_000_000L
    private fun hrAt(epoch: Int, bpm: Int) = (0 until 4).map { HrPoint(from + epoch * 300L + it * 60L, bpm) }

    @Test fun calmEpochsExcludeMotionTheNextEpochAndSleep() {
        val hr = (0 until 12).flatMap { hrAt(it, 60 + it) }
        val motion = listOf(MotionWindow(from + 3 * 300L + 10, 30), MotionWindow(from + 3 * 300L + 40, 30), MotionWindow(from + 7 * 300L, 5))
        val sleep = listOf((from + 10 * 300L)..(from + 12 * 300L))         // epochs 10, 11 asleep
        val calm = RingStress.calmDaytimeHr(hr, motion, sleep, from, from + 12 * 300L)
        // Epoch 3 moves, so 3 and 4 go; the 5 s twitch in epoch 7 does not. Left: 0,1,2,5,6,7,8,9.
        assertEquals(8, calm.epochs)
        assertEquals(12, calm.withHr)
        assertEquals(2, calm.asleep)
        assertEquals(2, calm.moving)
        assertNotNull(calm.median)
    }

    @Test fun oneReadingInAnEpochIsEnough() {
        val hr = (0 until 6).map { HrPoint(from + it * 300L, 70) }
        assertEquals(6, RingStress.calmDaytimeHr(hr, emptyList(), emptyList(), from, from + 6 * 300L).epochs)
    }

    @Test fun noHeartRateIsNullAndZero() {
        val (med, n) = RingStress.calmDaytimeHr(emptyList(), emptyList(), emptyList(), from, from + 3600)
        assertNull(med); assertEquals(0, n)
    }
}
