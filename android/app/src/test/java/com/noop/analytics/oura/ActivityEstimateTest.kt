package com.noop.analytics.oura

import com.noop.analytics.oura.OuraFixtures.T0
import com.noop.analytics.oura.OuraFixtures.hm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityEstimateTest {

    private val dayStart = T0
    private val dayEnd = T0 + OuraFixtures.DAY
    private val sleep = listOf(TsRange(T0, T0 + hm(7)), TsRange(T0 + hm(23), dayEnd))

    /** A 30-minute walk 09:00-09:30 (HR 130, a window every 30 s), then stillness, then two sparse windows. */
    private fun activeDay(): Pair<List<MotionWindow>, List<HrPoint>> {
        val motion = List(60) { MotionWindow(T0 + hm(9) + it * 30L, 20) } +
            MotionWindow(T0 + hm(11), 5) + MotionWindow(T0 + hm(12), 5)
        val workout = OuraFixtures.hrSeries(T0 + hm(9), T0 + hm(9, 30), 60) { 130 }
        val resting = OuraFixtures.hrSeries(T0 + hm(9, 30), T0 + hm(11), 120) { 60 }
        return Pair(motion, workout + resting)
    }

    private fun input(
        motion: List<MotionWindow>, hr: List<HrPoint>,
        rest: Double? = 55.0, max: Double? = 185.0, excluded: List<TsRange> = sleep, met: List<MetMinute> = emptyList(),
    ) = ActivityInput(dayStart, dayEnd, excluded, motion, hr, rest, max, met)

    @Test
    fun activeDay_motionMinutesActiveMinutesAndLoad() {
        val (m, h) = activeDay()
        val r = ActivityEstimate.estimate(input(m, h, met = List(30) { MetMinute(T0 + hm(9) + it * 60L, 3.0) }))
        assertEquals(OuraScoreState.ESTIMATE, r.state)
        assertEquals((60 * 20 + 5 + 5) / 60.0, r.motionMinutes, 1e-9)     // summed motion_seconds, not samples x cadence
        assertEquals(30, r.activeMinutes)                                  // the 30 minutes of MET
        assertEquals(30.0, r.zoneMinutes[0], 1e-9)                         // 130 bpm = 58% of reserve -> zone 1
        assertEquals(30.0, r.hrLoad!!, 1e-9)                               // 30 min x weight 1
        assertEquals("", r.loadNote)
        assertTrue(r.isEstimate)
        assertEquals(ScoringConfig.VERSION, r.configVersion)
    }

    @Test
    fun steps_areEstimatedFromMet_cappedAndCountedOncePerMinute() {
        val walk = List(10) { MetMinute(T0 + hm(9) + it * 60L, 4.5) }            // (4.5 - 1.5) x 27 = 81 a minute
        val others = listOf(MetMinute(T0 + hm(10), 1.2), MetMinute(T0 + hm(10, 1), 12.0))  // 0, then capped at 130
        val r = ActivityEstimate.estimate(input(emptyList(), emptyList(), met = walk + walk + others))
        assertEquals(10 * 81 + 130, r.steps)
        assertEquals(r.steps!!.toDouble(), r.stepMinutes.sumOf { it.second }, 0.5)
        assertEquals(OuraScoreState.ESTIMATE, r.stepsState)
    }

    @Test
    fun noMet_noStepCount_andTheRowsAreNotFromRing() {
        val (m, h) = activeDay()
        val r = ActivityEstimate.estimate(input(m, h))
        assertEquals(OuraScoreState.NOT_FROM_RING, r.stepsState)
        assertEquals(OuraScoreState.NOT_FROM_RING, r.exerciseHrState)
    }

    @Test
    fun inactivityBlocks_stillWhenHrCoversTheGap_unknownWhenItDoesNot() {
        val (m, h) = activeDay()
        val r = ActivityEstimate.estimate(input(m, h))
        assertEquals(2, r.inactivityBlocks.size)
        val still = r.inactivityBlocks[0]
        assertEquals(InactivityKind.STILL_WORN, still.kind)
        assertEquals(T0 + hm(9, 29) + 30, still.startTs)
        assertEquals(T0 + hm(11), still.endTs)
        assertEquals(90.5, still.minutes, 1e-9)
        val unknown = r.inactivityBlocks[1]
        assertEquals(InactivityKind.UNKNOWN, unknown.kind)      // no HR 11:00-12:00: the ring may be off the finger
        assertEquals(60.0, unknown.minutes, 1e-9)
        assertEquals(90.5, r.longestStillMin!!, 1e-9)           // unknown time never counts as still
    }

    @Test
    fun leadingAndTrailingStretchesAreNotReported() {
        val (m, h) = activeDay()
        val r = ActivityEstimate.estimate(input(m, h))
        assertTrue(r.inactivityBlocks.all { it.startTs >= T0 + hm(9) && it.endTs <= T0 + hm(12) })
    }

    @Test
    fun hrCoverage_countsOnlyCoveredWakingTime() {
        val (m, h) = activeDay()
        val r = ActivityEstimate.estimate(input(m, h))
        assertEquals(123.0, r.hrCoveredMin, 1e-9)                          // 30 + 44 x 2 + 5 (last sample, capped)
        assertEquals(7380.0 / 57600.0, r.hrCoverage, 1e-9)                // waking = 24 h - 7 h - 1 h of sleep
    }

    @Test
    fun missingMaxOrRestingHr_noLoadButMotionStillCounts() {
        val (m, h) = activeDay()
        val noRest = ActivityEstimate.estimate(input(m, h, rest = null))
        assertNull(noRest.hrLoad)
        assertTrue(noRest.loadNote.contains("Resting HR"))
        assertEquals(0, noRest.activeMinutes)                              // motion alone no longer marks a walk
        val noMax = ActivityEstimate.estimate(input(m, h, max = null))
        assertNull(noMax.hrLoad)
        assertTrue(noMax.loadNote.contains("Max HR"))
        val narrow = ActivityEstimate.estimate(input(m, h, rest = 60.0, max = 65.0))
        assertNull(narrow.hrLoad)
        assertTrue(narrow.loadNote.contains("at least"))
    }

    @Test
    fun emptyDay_isNoDataYet() {
        val r = ActivityEstimate.estimate(input(emptyList(), emptyList()))
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
        assertEquals(0, r.activeMinutes)
        assertNull(r.hrLoad)
        assertEquals(5, r.zoneMinutes.size)
        assertEquals(OuraScoreState.NOT_FROM_RING, r.stepsState)
    }

    @Test
    fun sleepRangesAreExcludedFromEverything() {
        val inSleep = List(40) { MotionWindow(T0 + hm(2) + it * 30L, 30) }
        val hrSleep = OuraFixtures.hrSeries(T0 + hm(2), T0 + hm(3), 60) { 150 }
        val r = ActivityEstimate.estimate(input(inSleep, hrSleep))
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
    }

    @Test
    fun motionBelowThresholdIsNotAnActiveMinute() {
        val sparse = List(10) { MotionWindow(T0 + hm(10) + it * 60L, 5) }   // 5 s a minute
        val r = ActivityEstimate.estimate(input(sparse, emptyList()))
        assertEquals(0, r.activeMinutes)
        assertEquals(50 / 60.0, r.motionMinutes, 1e-9)
    }

    /** Two 30 s windows a minute, [sec] of motion in each, for the given minutes after 10:00. */
    private fun moving(minutes: Iterable<Int>, sec: Int = 27) =
        minutes.flatMap { m -> listOf(0L, 30L).map { MotionWindow(T0 + hm(10, m) + it, sec) } }

    @Test
    fun aWalkCountsButShortBurstsDoNot() {
        fun minutes(at: Iterable<Int>, level: Double = 3.0) = at.map { MetMinute(T0 + hm(9) + it * 60L, level) }
        fun active(m: List<MetMinute>) = ActivityEstimate.estimate(input(emptyList(), emptyList(), met = m)).activeMinutes
        assertEquals(5, active(minutes(0 until 5, 2.0)))
        assertEquals(0, active(minutes(0 until 4)))                             // too short
        assertEquals(0, active(minutes(listOf(0, 5, 10, 15, 20, 25))))          // scattered
        assertEquals(0, active(minutes(0 until 20, 1.9)))                       // sitting, driving
        assertEquals(9, active(minutes((0 until 4) + (5 until 9))))             // a one-minute pause is bridged
        assertEquals(5, active(minutes(0 until 5) + minutes(0 until 5)))        // a row stored twice counts once
    }

    @Test
    fun raisedHeartRateAloneIsNotAnActiveMinute() {
        val hr = OuraFixtures.hrSeries(T0 + hm(9), T0 + hm(9, 10), 60) { 130 }
        val r = ActivityEstimate.estimate(input(emptyList(), hr))
        assertEquals(0, r.activeMinutes)
        assertTrue(r.hrLoad!! > 0.0)
    }

    @Test
    fun gapsAreClippedAroundASleepNap() {
        val nap = TsRange(T0 + hm(12), T0 + hm(12, 30))
        val motion = listOf(MotionWindow(T0 + hm(11), 10), MotionWindow(T0 + hm(13), 10))
        val r = ActivityEstimate.estimate(input(motion, emptyList(), excluded = sleep + nap))
        assertEquals(2, r.inactivityBlocks.size)
        assertEquals(60.0, r.inactivityBlocks[0].minutes, 1e-9)            // 11:00-12:00
        assertEquals(30.0, r.inactivityBlocks[1].minutes, 1e-9)            // 12:30-13:00
        assertTrue(r.inactivityBlocks.all { it.kind == InactivityKind.UNKNOWN })
        assertNull(r.longestStillMin)
    }

    @Test
    fun withMet_theStillStretchComesFromRestingMinutes() {
        fun at(minutes: IntRange, level: Double) = minutes.map { MetMinute(T0 + hm(9) + it * 60L, level) }
        // 12 still minutes, a walk, 25 still, a hole with no MET, then 9 still (too short to count).
        val met = at(0..11, 1.1) + at(12..14, 3.0) + at(15..39, 1.2) + at(45..53, 1.0)
        val r = ActivityEstimate.estimate(input(emptyList(), emptyList(), met = met))
        assertEquals(listOf(12.0, 25.0), r.inactivityBlocks.map { it.minutes })
        assertEquals(25.0, r.longestStillMin!!, 1e-9)
    }

    @Test
    fun shortGapIsNotABlock() {
        val motion = listOf(MotionWindow(T0 + hm(11), 10), MotionWindow(T0 + hm(11, 9), 10))
        val r = ActivityEstimate.estimate(input(motion, emptyList()))
        assertTrue(r.inactivityBlocks.isEmpty())
    }

    @Test
    fun hardEffortLandsInTheTopZoneWithItsWeight() {
        // Rest 50, max 190 -> reserve 140; 176 bpm = 90% of reserve -> zone 5 (weight 5) for 10 minutes.
        val hr = OuraFixtures.hrSeries(T0 + hm(17), T0 + hm(17, 10), 60) { 176 } + HrPoint(T0 + hm(17, 10), 60)
        val r = ActivityEstimate.estimate(input(emptyList(), hr, rest = 50.0, max = 190.0))
        assertEquals(10.0, r.zoneMinutes[4], 1e-9)
        assertEquals(50.0, r.hrLoad!!, 1e-9)
    }

    @Test
    fun implausibleHrIsIgnored() {
        val hr = listOf(HrPoint(T0 + hm(10), 10), HrPoint(T0 + hm(10, 1), 300))
        val r = ActivityEstimate.estimate(input(emptyList(), hr))
        assertEquals(OuraScoreState.NO_DATA_YET, r.state)
    }

    @Test
    fun anHrGapIsNeverFilled() {
        // Two samples an hour apart: each covers at most 5 minutes, not the hour between.
        val hr = listOf(HrPoint(T0 + hm(10), 100), HrPoint(T0 + hm(11), 100))
        val r = ActivityEstimate.estimate(input(emptyList(), hr))
        assertEquals(10.0, r.hrCoveredMin, 1e-9)
    }
}
