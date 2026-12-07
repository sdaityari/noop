package com.noop.analytics.oura

import com.noop.analytics.oura.OuraFixtures.DAY
import com.noop.analytics.oura.OuraFixtures.GOOD
import com.noop.analytics.oura.OuraFixtures.FRAGMENTED
import com.noop.analytics.oura.OuraFixtures.SHORT
import com.noop.analytics.oura.OuraFixtures.TONIGHT_START
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepScoreTest {

    private fun SleepScoreResult.c(key: String): Contributor = contributors.first { it.key == key }

    @Test
    fun goodNight_scoresOptimalWithAllSevenContributors() {
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertTrue(r.score!! in 92..100)
        assertEquals(ScoreLabel.OPTIMAL, r.label)
        assertEquals(7, r.contributors.size)
        assertEquals(7, r.availableContributors)
        assertTrue(r.contributors.all { it.state == OuraScoreState.ESTIMATE && it.score != null && it.label != null })
        assertTrue(r.contributors.all { it.reason.isNotBlank() && it.reasonCode.isNotBlank() })
        assertTrue(r.isEstimate)
        assertEquals(ScoringConfig.VERSION, r.configVersion)
    }

    @Test
    fun goodNight_summaryMatchesTheHypnogram() {
        val s = SleepScore.score(OuraFixtures.sleepInput(GOOD)).summary!!
        assertEquals(464.0, s.totalSleepMin, 1e-9)
        assertEquals(480.0, s.timeInBedMin, 1e-9)
        assertEquals(464.0 / 480.0, s.efficiency!!, 1e-9)
        assertEquals(10.0, s.latencyMin!!, 1e-9)
        assertEquals(2, s.awakenings)             // the leading 10-minute wake is latency, not an awakening
        assertEquals(80.0, s.deepMin, 1e-9)
        assertEquals(100.0, s.remMin, 1e-9)
        assertEquals(284.0, s.lightMin, 1e-9)
        assertEquals(16.0, s.awakeMin, 1e-9)
    }

    @Test
    fun goodNight_contributorsAreWeightedByConfig() {
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD))
        val manual = r.contributors.sumOf { it.weight * it.score!! } / r.contributors.sumOf { it.weight }
        assertEquals(manual, r.scoreExact!!, 1e-9)
        assertEquals(ScoringConfig.Sleep.wTotalSleep, r.c("total_sleep").weight, 1e-12)
    }

    @Test
    fun shortNight_scoresLowAndTotalSleepSaysPayAttention() {
        val r = SleepScore.score(OuraFixtures.sleepInput(SHORT))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertTrue(r.score!! in 40..65)
        assertEquals(ScoreLabel.PAY_ATTENTION, r.c("total_sleep").label)
        assertEquals(250.0, r.summary!!.totalSleepMin, 1e-9)
        assertEquals(0, r.summary!!.awakenings)
        assertTrue(r.c("timing_regularity").score!! < 70.0)      // a 4.5 h night shifts the midpoint
        val good = SleepScore.score(OuraFixtures.sleepInput(GOOD)).score!!
        assertTrue(r.score!! < good)
    }

    @Test
    fun fragmentedNight_hasLowEfficiencyAndRestfulness() {
        val motion = OuraFixtures.motion(TONIGHT_START, 120, 200, 25)   // 3000 s of motion
        val r = SleepScore.score(OuraFixtures.sleepInput(FRAGMENTED, motion = motion))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals(10, r.summary!!.awakenings)
        assertTrue(r.score!! < 50)
        assertEquals(ScoreLabel.PAY_ATTENTION, r.c("efficiency").label)
        assertEquals(ScoreLabel.PAY_ATTENTION, r.c("restfulness").label)
        assertEquals(ScoreLabel.PAY_ATTENTION, r.c("deep").label)
        assertTrue(r.c("restfulness").reason.contains("10 awakenings"))
    }

    @Test
    fun missingData_noSegmentsIsNoDataYet() {
        val input = OuraFixtures.sleepInput(GOOD).copy(segments = emptyList())
        val r = SleepScore.score(input)
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
        assertNull(r.score)
        assertNull(r.label)
        assertNull(r.summary)
        assertEquals(7, r.contributors.size)
        assertTrue(r.contributors.all { it.score == null && it.state == OuraScoreState.NO_DATA_YET })
        assertEquals(0, r.availableContributors)
    }

    @Test
    fun missingData_awakeOnlySessionIsNoDataYet() {
        val r = SleepScore.score(OuraFixtures.sleepInput(listOf(SleepStage.WAKE to 60)))
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
        assertNull(r.score)
    }

    @Test
    fun missingMotion_fallsBackToAwakeningsAlone() {
        val withMotion = SleepScore.score(OuraFixtures.sleepInput(GOOD)).c("restfulness")
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD, motion = null))
        val rest = r.c("restfulness")
        assertEquals("restfulness_awakenings_only", rest.reasonCode)
        assertEquals(OuraScoreState.ESTIMATE, rest.state)
        assertTrue(rest.reason.contains("no motion data"))
        assertNotNull(r.score)
        assertTrue(withMotion.reasonCode == "restfulness")
    }

    @Test
    fun emptyMotionList_meansNoMotionNotMissing() {
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD, motion = emptyList()))
        assertEquals("restfulness", r.c("restfulness").reasonCode)
    }

    @Test
    fun sparseStaging_dropsRemAndDeepButStillScores() {
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD, sparse = true))
        assertEquals(OuraScoreState.NO_DATA_YET, r.c("rem").state)
        assertEquals(OuraScoreState.NO_DATA_YET, r.c("deep").state)
        assertNull(r.c("rem").score)
        assertEquals(5, r.availableContributors)
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertNotNull(r.score)
    }

    @Test
    fun tooFewContributors_isBuildingBaselineWithNoNumber() {
        // Sparse staging + first-ever night + a session that starts already asleep: only 3 inputs.
        val parts = listOf(SleepStage.LIGHT to 240, SleepStage.DEEP to 60, SleepStage.LIGHT to 180)
        val r = SleepScore.score(OuraFixtures.sleepInput(parts, priors = emptyList(), sparse = true))
        assertEquals(OuraScoreState.BUILDING_BASELINE, r.state)
        assertNull(r.score)
        assertEquals(3, r.availableContributors)
        assertEquals("3 of 4 inputs available.", r.statusNote)
        assertNotNull(r.summary)
    }

    @Test
    fun firstEverNight_timingIsBuildingAndTheRestRenormalise() {
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD, priors = emptyList()))
        val timing = r.c("timing_regularity")
        assertEquals(OuraScoreState.BUILDING_BASELINE, timing.state)
        assertNull(timing.score)
        assertEquals(ScoringConfig.Sleep.wTiming, timing.weight, 1e-12)
        assertEquals(6, r.availableContributors)
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertTrue(timing.reason.contains("0 of 3"))
        assertTrue(r.score!! in 88..100)
    }

    @Test
    fun twoPriorNights_timingStillBuilding_threeIsEnough() {
        assertEquals(
            OuraScoreState.BUILDING_BASELINE,
            SleepScore.score(OuraFixtures.sleepInput(GOOD, priors = OuraFixtures.regularPriors(2))).c("timing_regularity").state,
        )
        assertEquals(
            OuraScoreState.ESTIMATE,
            SleepScore.score(OuraFixtures.sleepInput(GOOD, priors = OuraFixtures.regularPriors(3))).c("timing_regularity").state,
        )
    }

    @Test
    fun latency_unobservableWhenSessionStartsAsleep() {
        val parts = listOf(SleepStage.LIGHT to 60) + GOOD.drop(1)
        val r = SleepScore.score(OuraFixtures.sleepInput(parts))
        assertEquals(OuraScoreState.NO_DATA_YET, r.c("latency").state)
        assertEquals("latency_unobservable", r.c("latency").reasonCode)
        assertNull(r.summary!!.latencyMin)               // unknown, never scored as 0
    }

    @Test
    fun latency_needsASustainedStretch() {
        // 5 min of light, wake again, then real sleep at minute 30: onset is minute 30, not 10.
        val parts = listOf(
            SleepStage.WAKE to 10, SleepStage.LIGHT to 5, SleepStage.WAKE to 15, SleepStage.LIGHT to 120,
        )
        val s = SleepScore.score(OuraFixtures.sleepInput(parts)).summary!!
        assertEquals(30.0, s.latencyMin!!, 1e-9)
    }

    @Test
    fun awakenings_shortInteriorWakeIsNotCounted() {
        val parts = listOf(SleepStage.WAKE to 5, SleepStage.LIGHT to 100)
        // A 30-second wake between two sleep stretches: below the 60 s floor.
        val segs = OuraFixtures.segments(TONIGHT_START, listOf(SleepStage.WAKE to 5, SleepStage.LIGHT to 100)).toMutableList()
        val t = segs.last().endTs
        segs.add(SleepSegment(t, t + 30, SleepStage.WAKE))
        segs.add(SleepSegment(t + 30, t + 30 + 6000, SleepStage.LIGHT))
        val input = OuraFixtures.sleepInput(parts).copy(segments = segs, sessionEndTs = t + 30 + 6000)
        assertEquals(0, SleepScore.score(input).summary!!.awakenings)
    }

    @Test
    fun timing_respectsTheLocalClockAndMidnightWrap() {
        // Same local night at UTC-5, priors on the same clock: no deviation even though UTC differs.
        val offset = -5 * 3600
        val r = SleepScore.score(
            OuraFixtures.sleepInput(GOOD, offsetSec = offset, priors = OuraFixtures.regularPriors(7, offsetSec = offset)),
        )
        assertEquals(100.0, r.c("timing_regularity").score!!, 1e-9)
        assertTrue(r.c("timing_regularity").reason.contains("right on"))
    }

    @Test
    fun timing_lateBedtimeIsReportedLaterAndScoredDown() {
        // Tonight starts 2 h later than every prior night.
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD, startTs = TONIGHT_START + 2 * 3600L))
        val t = r.c("timing_regularity")
        assertEquals(40.0, t.score!!, 1e-6)                          // 120 min off -> curve point (120 -> 40)
        assertTrue(t.reason.contains("120 min later"))
        assertEquals(ScoreLabel.PAY_ATTENTION, t.label)
    }

    @Test
    fun timing_midnightStraddlingPriorsDoNotAverageToNoon() {
        // Prior midpoints alternate 23:50 / 00:10; tonight's midpoint is midnight, so it is ~0-10 min off, not ~12 h.
        val priors = (7 downTo 1).map { k ->
            val mid = TONIGHT_START + 1 * 3600L - k * DAY + (if (k % 2 == 0) -600L else 600L)   // 00:00 +- 10 min
            NightTiming(mid - 4 * 3600L, mid + 4 * 3600L, 0)
        }
        val r = SleepScore.score(OuraFixtures.sleepInput(GOOD, startTs = TONIGHT_START - 3 * 3600L, priors = priors))
        assertTrue(r.c("timing_regularity").score!! >= 99.0)
    }

    @Test
    fun surplusSleepNeverScoresAboveOneHundred_andNeedIsHonoured() {
        val lowNeed = SleepScore.score(OuraFixtures.sleepInput(SHORT, needMin = 240.0))
        assertEquals(100.0, lowNeed.c("total_sleep").score!!, 1e-9)
        val highNeed = SleepScore.score(OuraFixtures.sleepInput(GOOD, needMin = 600.0))
        assertTrue(highNeed.c("total_sleep").score!! < SleepScore.score(OuraFixtures.sleepInput(GOOD)).c("total_sleep").score!!)
    }

    @Test
    fun unsortedAndOutOfSessionSegmentsAreHandled() {
        val input = OuraFixtures.sleepInput(GOOD)
        val before = SleepSegment(input.sessionStartTs - 3600, input.sessionStartTs - 60, SleepStage.DEEP)
        val after = SleepSegment(input.sessionEndTs, input.sessionEndTs + 3600, SleepStage.DEEP)
        val shuffled = (input.segments + before + after).shuffled(java.util.Random(7))
        val r = SleepScore.score(input.copy(segments = shuffled))
        // Segments outside the session are ignored and input order does not matter.
        assertEquals(464.0, r.summary!!.totalSleepMin, 1e-9)
        assertEquals(80.0, r.summary!!.deepMin, 1e-9)
    }

    @Test
    fun overlappingSegments_cannotDoubleCountTime() {
        val input = OuraFixtures.sleepInput(listOf(SleepStage.WAKE to 10, SleepStage.LIGHT to 100))
        val dup = input.segments + SleepSegment(input.sessionStartTs + 700, input.sessionStartTs + 3000, SleepStage.DEEP)
        val r = SleepScore.score(input.copy(segments = dup))
        assertEquals(100.0, r.summary!!.totalSleepMin, 1e-9)       // asleep time never exceeds the session
    }

    @Test
    fun deterministic_sameInputSameResult() {
        val a = SleepScore.score(OuraFixtures.sleepInput(GOOD))
        val b = SleepScore.score(OuraFixtures.sleepInput(GOOD))
        assertEquals(a, b)
        assertFalse(a.contributors.isEmpty())
    }
}
