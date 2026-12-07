package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the single config object and the shared math, so a retune cannot silently break scoring. */
class ScoringConfigTest {

    @Test
    fun versionIsSet() {
        assertTrue(ScoringConfig.VERSION.startsWith("oura-scoring-"))
    }

    @Test
    fun sleepWeightsSumToOne() {
        val c = ScoringConfig.Sleep
        val sum = c.wTotalSleep + c.wEfficiency + c.wRestfulness + c.wRem + c.wDeep + c.wLatency + c.wTiming
        assertEquals(1.0, sum, 1e-9)
    }

    @Test
    fun readinessWeightsSumToOne() {
        val c = ScoringConfig.Readiness
        val sum = c.wPreviousNight + c.wSleepBalance + c.wRestingHr + c.wTemperature + c.wActivityLoad + c.wRegularity
        assertEquals(1.0, sum, 1e-9)
    }

    @Test
    fun bandsAndBaselinesAreOrdered() {
        assertTrue(ScoringConfig.Labels.optimalMin > ScoringConfig.Labels.goodMin)
        assertTrue(ScoringConfig.Labels.goodMin > ScoringConfig.Labels.fairMin)
        assertTrue(ScoringConfig.Readiness.bandHighMin > ScoringConfig.Readiness.bandModerateMin)
        assertTrue(ScoringConfig.Baseline.minNights < ScoringConfig.Baseline.targetNights)
        assertTrue(ScoringConfig.Baseline.confidenceMediumFromNights < ScoringConfig.Baseline.confidenceHighFromNights)
    }

    @Test
    fun activityZonesAreAscendingAndPaired() {
        val c = ScoringConfig.Activity
        assertEquals(c.zoneFloors.size, c.zoneWeights.size)
        assertEquals(c.zoneFloors.sorted(), c.zoneFloors)
        assertEquals(c.zoneWeights.sorted(), c.zoneWeights)
    }

    @Test
    fun labelBandsFollowTheCutoffs() {
        assertEquals(ScoreLabel.OPTIMAL, ScoreLabel.forScore(85.0))
        assertEquals(ScoreLabel.GOOD, ScoreLabel.forScore(84.9))
        assertEquals(ScoreLabel.GOOD, ScoreLabel.forScore(70.0))
        assertEquals(ScoreLabel.FAIR, ScoreLabel.forScore(69.9))
        assertEquals(ScoreLabel.FAIR, ScoreLabel.forScore(55.0))
        assertEquals(ScoreLabel.PAY_ATTENTION, ScoreLabel.forScore(54.9))
        assertEquals("Pay attention", ScoreLabel.PAY_ATTENTION.display)
    }

    @Test
    fun curveInterpolatesAndClamps() {
        val c = Curve(0.0 to 0.0, 10.0 to 100.0, 20.0 to 50.0)
        assertEquals(0.0, c.at(-5.0), 1e-9)
        assertEquals(50.0, c.at(5.0), 1e-9)
        assertEquals(75.0, c.at(15.0), 1e-9)
        assertEquals(50.0, c.at(99.0), 1e-9)
    }

    @Test
    fun medianHandlesOddEvenAndEmpty() {
        assertEquals(3.0, OuraScoringMath.median(listOf(5.0, 1.0, 3.0))!!, 1e-9)
        assertEquals(2.5, OuraScoringMath.median(listOf(4.0, 1.0, 2.0, 3.0))!!, 1e-9)
        assertEquals(null, OuraScoringMath.median(emptyList()))
    }

    @Test
    fun circularMathWrapsAtMidnight() {
        assertEquals(20.0, OuraScoringMath.circularDiffMin(10.0, 1430.0), 1e-9)
        assertEquals(-20.0, OuraScoringMath.circularDiffMin(1430.0, 10.0), 1e-9)
        // Midpoints 23:50 and 00:10 average to midnight, not noon.
        val mean = OuraScoringMath.circularMeanMin(listOf(1430.0, 10.0))!!
        assertEquals(0.0, OuraScoringMath.circularDiffMin(mean, 0.0), 1e-6)
        assertEquals(10.0, OuraScoringMath.meanAbsCircularDeviationMin(listOf(1430.0, 10.0))!!, 1e-6)
    }

    @Test
    fun midpointUsesTheLocalClock() {
        // 23:00-07:00 UTC has its midpoint at 03:00 UTC, which is 22:00 on a UTC-5 clock.
        val n = NightTiming(OuraFixtures.TONIGHT_START, OuraFixtures.TONIGHT_START + 8 * 3600L, -5 * 3600)
        assertEquals(22.0 * 60.0, OuraScoringMath.midpointMinuteOfDay(n), 1e-6)
        val utc = NightTiming(OuraFixtures.TONIGHT_START, OuraFixtures.TONIGHT_START + 8 * 3600L, 0)
        assertEquals(3.0 * 60.0, OuraScoringMath.midpointMinuteOfDay(utc), 1e-6)
    }
}
