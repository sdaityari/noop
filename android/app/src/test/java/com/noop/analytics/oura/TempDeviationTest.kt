package com.noop.analytics.oura

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TempDeviationTest {

    private fun nights(vararg v: Double?): List<TempNight> = v.mapIndexed { i, t -> TempNight("d$i", t) }

    private fun run(tonight: Double?, prior: List<TempNight>) =
        TempDeviation.compute(TempDeviationInput(tonight?.let { TempNight("t", it) }, prior))

    @Test
    fun goodNight_fullBaseline_reportsCAndF() {
        val prior = nights(*Array(14) { 34.0 + (it % 3 - 1) * 0.1 })   // median 34.0
        val r = run(34.2, prior)
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(34.0, r.baselineC!!, 1e-9)
        assertEquals(0.2, r.deviationC!!, 1e-9)
        assertEquals(0.36, r.deviationF!!, 1e-9)               // a difference: x1.8, no +32
        assertEquals(34.2 * 1.8 + 32.0, r.tonightF!!, 1e-9)
        assertEquals(34.0 * 1.8 + 32.0, r.baselineF!!, 1e-9)
        assertEquals(TempStatus.NEAR_BASELINE, r.status)
        assertEquals(14, r.baselineNights)
        assertFalse(r.baselineIsShort)
        assertTrue(r.isEstimate)
        assertEquals(ScoringConfig.VERSION, r.configVersion)
    }

    @Test
    fun shortBaseline_threeNightsIsEnoughButFlaggedShort() {
        val r = run(34.4, nights(34.0, 34.0, 34.0))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(0.4, r.deviationC!!, 1e-9)
        assertEquals(3, r.baselineNights)
        assertTrue(r.baselineIsShort)
    }

    @Test
    fun firstEverNight_buildsBaselineWithNoDeviation() {
        val r = run(34.0, emptyList())
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.state)
        assertEquals(TempStatus.BUILDING_BASELINE, r.status)
        assertEquals(0, r.baselineNights)
        assertEquals(3, r.nightsNeeded)
        assertNull(r.deviationC)
        assertNull(r.deviationF)
        assertEquals(34.0, r.tonightC!!, 1e-9)       // tonight's absolute value is still shown
    }

    @Test
    fun twoPriorNights_stillBuilding() {
        val r = run(34.0, nights(34.0, 34.1))
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.state)
        assertEquals(2, r.baselineNights)
        assertNull(r.baselineC)
    }

    @Test
    fun missingTonight_isNoData() {
        val r = run(null, nights(34.0, 34.0, 34.0, 34.0))
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
        assertEquals(TempStatus.NO_DATA, r.status)
        assertNull(r.deviationC)
    }

    @Test
    fun missingAndImplausibleNights_areSkippedNotFilled() {
        val prior = nights(34.0, null, 34.0, 80.0, 34.0, 2.0)
        val r = run(34.0, prior)
        assertEquals(3, r.baselineNights)
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(0.0, r.deviationC!!, 1e-9)
    }

    @Test
    fun onlyTheLastFourteenNightsAreUsed() {
        val prior = nights(*Array(20) { if (it < 6) 30.0 else 34.0 })
        val r = run(34.0, prior)
        assertEquals(14, r.baselineNights)
        assertEquals(34.0, r.baselineC!!, 1e-9)
    }

    @Test
    fun medianIgnoresAnOutlierNight() {
        val prior = nights(34.0, 34.0, 34.0, 34.0, 36.5)
        assertEquals(34.0, run(34.0, prior).baselineC!!, 1e-9)
    }

    @Test
    fun statusUsesNeutralThresholdsBothWays() {
        val p = nights(*Array(14) { 34.0 })
        assertEquals(TempStatus.NEAR_BASELINE, run(34.3, p).status)
        assertEquals(TempStatus.SLIGHTLY_ABOVE, run(34.5, p).status)
        assertEquals(TempStatus.ABOVE, run(35.0, p).status)
        assertEquals(TempStatus.SLIGHTLY_BELOW, run(33.5, p).status)
        assertEquals(TempStatus.BELOW, run(32.8, p).status)
        assertEquals("Near your baseline", TempStatus.NEAR_BASELINE.display)
    }
}
