package com.noop.analytics.oura

import com.noop.analytics.oura.OuraFixtures.loads
import com.noop.analytics.oura.OuraFixtures.nights
import com.noop.analytics.oura.OuraFixtures.readinessInput
import com.noop.analytics.oura.OuraFixtures.regularPriors
import com.noop.analytics.oura.OuraFixtures.sleepTotals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HrvFreeReadinessTest {

    private fun ReadinessResult.c(key: String): Contributor = contributors.first { it.key == key }

    @Test
    fun goodDay_highBandHighConfidence() {
        val r = HrvFreeReadiness.score(readinessInput(previous = 91.0))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        // 0.25x91 + 0.15x100 + 0.20x90 (resting HR level with baseline) + 0.10x100 + 0.20x100 + 0.10x100 = 95.75
        assertEquals(95.75, r.scoreExact!!, 1e-9)
        assertEquals(96, r.score)
        assertEquals(ReadinessBand.HIGH, r.band)
        assertEquals(ScoreLabel.OPTIMAL, r.label)
        assertEquals(ReadinessConfidence.HIGH, r.confidence)
        assertEquals(14, r.baselineDays)
        assertEquals(6, r.contributors.size)
        assertEquals(6, r.availableContributors)
        assertTrue(r.contributors.all { it.reason.isNotBlank() && it.label != null })
        assertTrue(r.isEstimate)
        assertEquals(ScoringConfig.VERSION, r.configVersion)
    }

    @Test
    fun strainedDay_lowBandAndEachContributorSaysWhy() {
        val load = List(11) { DailyLoad("d$it", 100.0) } + List(3) { DailyLoad("e$it", 250.0) }
        val input = readinessInput(previous = 40.0, sleepMin = 330.0, rhrLast = 64.0, tempDevC = 0.9)
            .copy(dailyLoadHistory = load, sleepTimings = regularPriors(14, List(14) { if (it % 2 == 0) -150 else 150 }))
        val r = HrvFreeReadiness.score(input)
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertTrue(r.score!! < 40)
        assertEquals(ReadinessBand.LOW, r.band)
        assertEquals(ScoreLabel.PAY_ATTENTION, r.label)
        assertEquals(0.0, r.c("resting_hr").score!!, 1e-9)                 // +12 bpm vs median: floor of the curve
        assertTrue(r.c("resting_hr").reason.contains("+12"))
        assertTrue(r.c("activity_load").reason.contains("heavier"))
        assertTrue(r.c("sleep_balance").score!! < 15.0)
        assertTrue(r.c("regularity").score!! < 20.0)
    }

    @Test
    fun confidenceTiers_lowBelowSeven_mediumSevenToThirteen_highFromFourteen() {
        fun conf(n: Int) = HrvFreeReadiness.score(readinessInput(n = n)).confidence
        assertEquals(ReadinessConfidence.LOW, conf(6))
        assertEquals(ReadinessConfidence.MEDIUM, conf(7))
        assertEquals(ReadinessConfidence.MEDIUM, conf(13))
        assertEquals(ReadinessConfidence.HIGH, conf(14))
        assertEquals(ReadinessConfidence.HIGH, conf(30))     // only the last 14 count, none is "extra"
    }

    @Test
    fun confidenceFollowsTheWeakestBaseline() {
        val r = HrvFreeReadiness.score(readinessInput(n = 14).copy(priorRestingHr = nights(5, 52.0)))
        assertEquals(5, r.baselineDays)
        assertEquals(ReadinessConfidence.LOW, r.confidence)
    }

    @Test
    fun shortBaselines_threeNightsAreEnoughAndStayLowConfidence() {
        val r = HrvFreeReadiness.score(readinessInput(n = 4))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(ReadinessConfidence.LOW, r.confidence)
        assertEquals(5, r.availableContributors)             // activity needs 5 days of load; the other five are in
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.c("activity_load").state)
    }

    @Test
    fun firstEverNight_buildsBaselineWithNoNumber() {
        val input = ReadinessInput(
            previousNightScore = 70.0, sleepHistory = sleepTotals(1, 450.0), restingHrLastNight = 55.0,
            priorRestingHr = emptyList(), tempDeviation = null, dailyLoadHistory = emptyList(), sleepTimings = regularPriors(1),
        )
        val r = HrvFreeReadiness.score(input)
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.state)
        assertNull(r.score)
        assertNull(r.band)
        assertNull(r.label)
        assertEquals(1, r.availableContributors)
        assertEquals(4, r.requiredContributors)
        assertEquals("1 of 4 inputs available.", r.statusNote)
        assertEquals(ReadinessConfidence.LOW, r.confidence)
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.c("sleep_balance").state)
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.c("resting_hr").state)
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.c("regularity").state)
        assertEquals(OuraScoreState.NO_DATA_YET, r.c("temperature").state)
    }

    @Test
    fun missingPreviousNight_neverProducesANumber() {
        val r = HrvFreeReadiness.score(readinessInput(previous = null))
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.state)
        assertNull(r.score)
        assertEquals(5, r.availableContributors)
        assertTrue(r.statusNote.contains("last night's sleep score"))
        assertEquals(OuraScoreState.NO_DATA_YET, r.c("previous_night").state)
    }

    @Test
    fun missingData_everythingNullIsBuildingWithZeroInputs() {
        val r = HrvFreeReadiness.score(
            ReadinessInput(null, 480.0, emptyList(), null, emptyList(), null, emptyList(), emptyList()),
        )
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.state)
        assertEquals(0, r.availableContributors)
        assertNull(r.score)
        assertEquals(0, r.baselineDays)
    }

    @Test
    fun missingContributorsDropOutAndWeightsRenormalise() {
        // previous 80, balance 100, resting HR -1 bpm -> 100, regularity 100; temp and load unavailable.
        val input = ReadinessInput(
            previousNightScore = 80.0, sleepHistory = sleepTotals(3, 480.0), restingHrLastNight = 49.0,
            priorRestingHr = nights(3, 50.0), tempDeviation = null, dailyLoadHistory = emptyList(),
            sleepTimings = regularPriors(3),
        )
        val r = HrvFreeReadiness.score(input)
        assertEquals(4, r.availableContributors)
        assertEquals((0.25 * 80 + 0.15 * 100 + 0.20 * 100 + 0.10 * 100) / 0.70, r.scoreExact!!, 1e-9)
        assertEquals(93, r.score)
    }

    @Test
    fun temperatureStillBuilding_isItsOwnBuildingState() {
        val building = TempDeviation.compute(TempDeviationInput(TempNight("t", 34.0), emptyList()))
        val r = HrvFreeReadiness.score(readinessInput().copy(tempDeviation = building))
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.c("temperature").state)
        assertTrue(r.c("temperature").reason.contains("0 of 3"))
        assertEquals(5, r.availableContributors)
        val noData = HrvFreeReadiness.score(readinessInput().copy(tempDeviation = TempDeviation.compute(TempDeviationInput(null, emptyList()))))
        assertEquals(OuraScoreState.NO_DATA_YET, noData.c("temperature").state)
    }

    @Test
    fun sleepBalance_surplusNeverBanks_andNeedIsHonoured() {
        val surplus = HrvFreeReadiness.score(readinessInput(sleepMin = 600.0))
        assertEquals(100.0, surplus.c("sleep_balance").score!!, 1e-9)
        val deficit = HrvFreeReadiness.score(readinessInput(sleepMin = 480.0).copy(sleepNeedMin = 600.0))
        assertTrue(deficit.c("sleep_balance").score!! < 100.0)
    }

    @Test
    fun activityLoad_plateauScoresFull_extremesScoreLow_zeroLoadIsNoData() {
        fun load(h: List<DailyLoad>) = HrvFreeReadiness.score(readinessInput().copy(dailyLoadHistory = h)).c("activity_load")
        assertEquals(100.0, load(loads(14, 100.0)).score!!, 1e-9)
        val detrain = List(11) { DailyLoad("a$it", 100.0) } + List(3) { DailyLoad("b$it", 10.0) }
        assertTrue(load(detrain).score!! < 100.0)
        assertTrue(load(detrain).reason.contains("lighter"))
        val zero = load(loads(14, 0.0))
        assertEquals(OuraScoreState.NO_DATA_YET, zero.state)
        assertNull(zero.score)
        val nulls = load(List(14) { DailyLoad("n$it", null) })
        assertEquals(OuraScoreState.BUILDING_BASELINE, nulls.state)
    }

    @Test
    fun restingHr_lowerThanBaselineScoresFull_andNullsInHistoryAreSkipped() {
        val r = HrvFreeReadiness.score(
            readinessInput(rhrLast = 50.0).copy(priorRestingHr = listOf(null, 52.0, 52.0, null, 52.0, 52.0)),
        )
        assertEquals(100.0, r.c("resting_hr").score!!, 1e-9)                 // -2 bpm is past the curve's top
        assertTrue(r.c("resting_hr").reason.contains("4-night median"))
    }

    @Test
    fun regularity_perfectIsFull_wrapsAtMidnight() {
        val r = HrvFreeReadiness.score(readinessInput())
        assertEquals(100.0, r.c("regularity").score!!, 1e-9)
        // Midpoints 23:50 / 00:10 alternating: mean abs deviation 10 min, never ~12 h.
        val straddle = (14 downTo 1).map { k ->
            val mid = OuraFixtures.T0 - k * OuraFixtures.DAY + (if (k % 2 == 0) -600L else 600L)
            NightTiming(mid - 4 * 3600L, mid + 4 * 3600L, 0)
        }
        val s = HrvFreeReadiness.score(readinessInput().copy(sleepTimings = straddle))
        assertEquals(100.0, s.c("regularity").score!!, 1e-9)
    }

    @Test
    fun deterministic_sameInputSameResult() {
        assertEquals(HrvFreeReadiness.score(readinessInput()), HrvFreeReadiness.score(readinessInput()))
        assertNotNull(HrvFreeReadiness.score(readinessInput()).score)
    }
}
