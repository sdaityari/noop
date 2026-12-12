package com.noop.ouraviews.sleep

import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ScoringConfig
import com.noop.data.SleepSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraSleepMapperTest {

    private val day = 86_400L
    private val dayKeyOf: (Long) -> String = { (it / day).toString() }
    private val labelOf: (Long) -> String = { "night ${it / day}" }

    /** A night waking at 07:00 on [wakeDay] (a day number), [hours] long, with a 15-minute awake lead-in. */
    private fun night(wakeDay: Long, hours: Double = 8.0, sparse: Boolean? = null, json: String? = null): SleepSession {
        val end = wakeDay * day + 7 * 3600
        val start = end - (hours * 3600).toLong()
        return SleepSession(
            deviceId = "oura-test",
            startTs = start,
            endTs = end,
            stagesJSON = json ?: stagesJson(start, end),
            stagingSparse = sparse,
        )
    }

    private fun stagesJson(start: Long, end: Long): String {
        val parts = ArrayList<String>()
        fun add(from: Long, to: Long, stage: String) {
            if (to > from) parts.add("""{"start":$from,"end":$to,"stage":"$stage"}""")
        }
        var t = start
        add(t, minOf(t + 15 * 60, end), "wake")
        t = minOf(t + 15 * 60, end)
        val cycle = listOf("light" to 40, "deep" to 30, "light" to 25, "rem" to 20)
        var i = 0
        while (t < end) {
            val (stage, min) = cycle[i % cycle.size]
            val to = minOf(t + min * 60L, end)
            add(t, to, stage)
            t = to
            i++
        }
        return parts.joinToString(prefix = "[", postfix = "]", separator = ",")
    }

    private fun inputs(
        nights: List<SleepSession>,
        offset: Int = 0,
        hr: List<HrPoint> = emptyList(),
        temps: Map<String, Double> = emptyMap(),
    ) = OuraSleepInputs(
        nights = nights, selectedOffset = offset, hr = hr, motion = null, skinTempByDay = temps,
        utcOffsetSec = 0, dayKeyOf = dayKeyOf, dateLabelOf = labelOf,
    )

    /** One reading per minute, 55-64 bpm, with one 5-minute bucket (index 40) planted at 48 bpm. */
    private fun hrFor(n: SleepSession): List<HrPoint> {
        val out = ArrayList<HrPoint>()
        var ts = n.effectiveStartTs
        var i = 0
        while (ts < n.endTs) {
            val bucket = (ts - n.effectiveStartTs) / 300
            out.add(HrPoint(ts, if (bucket == 40L) 48 else 55 + (i % 10)))
            ts += 60
            i++
        }
        return out
    }

    // MARK: - selectNights

    @Test
    fun selectNights_oneNightPerDay_longestWins_blipsDropped_newestFirst() {
        val main10 = night(10)
        val nap10 = SleepSession("oura-test", 10 * day + 13 * 3600, 10 * day + 14 * 3600)
        val blip9 = SleepSession("oura-test", 9 * day + 3 * 3600, 9 * day + 3 * 3600 + 600)
        val main9 = night(9)
        val picked = OuraSleepMapper.selectNights(listOf(nap10, blip9, main9, main10), dayKeyOf)
        assertEquals(listOf(main10, main9), picked)
    }

    // MARK: - build

    @Test
    fun normalNight_scoresAnEstimateAndShapesTheSummary() {
        val nights = listOf(night(10), night(9), night(8), night(7))
        val s = OuraSleepMapper.build(inputs(nights, hr = hrFor(nights[0])))

        assertEquals(OuraSleepStatus.READY, s.status)
        val score = s.score!!
        assertEquals(OuraScoreState.ESTIMATE, score.state)
        assertTrue(score.isEstimate)
        assertNotNull(score.value)
        assertTrue(score.value!! in 0..100)

        val sum = s.summary!!
        assertEquals(480, sum.timeInBedMin)
        assertEquals(465, sum.totalSleepMin)
        assertEquals(97, sum.efficiencyPercent)      // 465 / 480, asleep / (asleep + awake)
        assertEquals(15, sum.latencyMin)
        assertEquals(ScoringConfig.VERSION, s.configVersion)

        val st = s.stages!!
        assertEquals(15.0, st.awakeMin, 1e-9)
        assertEquals(465.0, st.lightMin + st.deepMin + st.remMin, 1e-9)

        assertEquals(7, s.contributors.size)
        assertEquals(100, s.contributors.sumOf { it.weightPercent })
        assertTrue(s.partialReasons.isEmpty())
    }

    @Test
    fun selector_reflectsPositionAndClampsOutOfRangeOffsets() {
        val nights = listOf(night(10), night(9), night(8))
        val newest = OuraSleepMapper.build(inputs(nights, offset = 0)).selector
        assertFalse(newest.canGoNewer)
        assertTrue(newest.canGoOlder)
        assertEquals("night 10", newest.dateLabel)

        val oldest = OuraSleepMapper.build(inputs(nights, offset = 99)).selector
        assertEquals(2, oldest.offset)
        assertTrue(oldest.canGoNewer)
        assertFalse(oldest.canGoOlder)
        assertEquals(3, oldest.nightCount)
    }

    @Test
    fun noSessions_isNoRingData() {
        val s = OuraSleepMapper.build(inputs(emptyList()))
        assertEquals(OuraSleepStatus.NO_RING_DATA, s.status)
        assertNull(s.score)
        assertEquals(0, s.selector.nightCount)
    }

    @Test
    fun sessionWithoutAHypnogram_isNoRingData_butStillNavigable() {
        val nights = listOf(night(10, json = "not json"), night(9))
        val s = OuraSleepMapper.build(inputs(nights, offset = 0))
        assertEquals(OuraSleepStatus.NO_RING_DATA, s.status)
        assertNull(s.score)
        assertNull(s.summary)
        assertNull(s.stages)
        assertEquals(2, s.selector.nightCount)
        assertTrue(s.selector.canGoOlder)
    }

    @Test
    fun partialNight_isFlagged_andNeverFabricatesHr() {
        val nights = listOf(night(10, hours = 3.0, sparse = true), night(9))
        val s = OuraSleepMapper.build(inputs(nights, hr = emptyList()))

        assertEquals(OuraSleepStatus.READY, s.status)
        assertTrue(PartialReason.SHORT_SESSION in s.partialReasons)
        assertTrue(PartialReason.SPARSE_STAGING in s.partialReasons)
        assertTrue(PartialReason.LOW_HR_COVERAGE in s.partialReasons)

        val hr = s.hr!!
        assertTrue(hr.buckets.isEmpty())
        assertNull(hr.lowestBpm)
        assertNull(hr.lowestTs)
        assertNull(hr.restingBpm)
        // REM and deep are unscored on sparse staging, not zero-filled.
        val rem = s.contributors.first { it.key == "rem" }
        assertNull(rem.score)
        assertNull(rem.bandLabel)
    }

    @Test
    fun fewScorableInputs_isBuildingBaseline_withNoNumber() {
        // Sparse staging (no REM / deep) and a session that starts asleep (no latency): three inputs left.
        val start = 10 * day - 3600
        val end = start + 8 * 3600
        val json = """[{"start":$start,"end":${start + 4 * 3600},"stage":"light"},""" +
            """{"start":${start + 4 * 3600},"end":$end,"stage":"light"}]"""
        val n = SleepSession("oura-test", start, end, stagesJSON = json, stagingSparse = true)
        val s = OuraSleepMapper.build(inputs(listOf(n)))

        assertEquals(OuraSleepStatus.READY, s.status)
        val score = s.score!!
        assertEquals(OuraScoreState.BUILDING_BASELINE, score.state)
        assertNull(score.value)
        assertEquals(3, score.availableContributors)
        assertEquals(ScoringConfig.Sleep.minContributors, score.requiredContributors)
    }

    // MARK: - HR

    @Test
    fun lowestHrMarker_landsOnADrawnBucketWithTheSameValue() {
        val nights = listOf(night(10))
        val s = OuraSleepMapper.build(inputs(nights, hr = hrFor(nights[0])))
        val hr = s.hr!!

        assertEquals(OuraScoreState.ESTIMATE, hr.state)
        assertEquals(48, hr.lowestBpm)
        val marked = hr.buckets.first { it.ts == hr.lowestTs }
        assertEquals(48.0, marked.bpm, 1e-9)
        assertEquals(nights[0].effectiveStartTs + 40 * 300L, hr.lowestTs)
        assertTrue(hr.coveragePercent >= 99)
    }

    @Test
    fun hrGaps_stayGaps() {
        val n = night(10)
        // Drop buckets 20..29 entirely.
        val kept = hrFor(n).filter { (it.ts - n.effectiveStartTs) / 300 !in 20L..29L }
        val buckets = OuraSleepMapper.hrBuckets(kept, n.effectiveStartTs, n.endTs)
        val idx = buckets.map { (it.ts - n.effectiveStartTs) / 300 }
        assertTrue(idx.none { it in 20L..29L })
        assertEquals(idx.sorted(), idx)
        assertEquals(96 - 10, buckets.size)
    }

    @Test
    fun implausibleHr_isDropped() {
        val n = night(10)
        val bad = listOf(HrPoint(n.effectiveStartTs + 10, 5), HrPoint(n.effectiveStartTs + 20, 250))
        assertTrue(OuraSleepMapper.hrBuckets(bad, n.effectiveStartTs, n.endTs).isEmpty())
    }

    // MARK: - Skin temperature

    @Test
    fun skinTemp_buildsABaselineBeforeShowingADeviation() {
        val nights = listOf(night(10), night(9), night(8))        // two prior nights: not enough
        val temps = mapOf("10" to 34.4, "9" to 34.0, "8" to 34.0)
        val t = OuraSleepMapper.build(inputs(nights, temps = temps)).skinTemp!!
        assertEquals(OuraScoreState.BUILDING_BASELINE, t.state)
        assertNull(t.deviationC)
        assertEquals(2, t.baselineNights)
        assertEquals(ScoringConfig.Baseline.minNights, t.nightsNeeded)
    }

    @Test
    fun skinTemp_reportsDeviationOnceBaselineExists() {
        val nights = listOf(night(10), night(9), night(8), night(7), night(6))
        val temps = mapOf("10" to 34.4, "9" to 34.0, "8" to 34.0, "7" to 34.0, "6" to 34.0)
        val t = OuraSleepMapper.build(inputs(nights, temps = temps)).skinTemp!!
        assertEquals(OuraScoreState.ESTIMATE, t.state)
        assertEquals(0.4, t.deviationC!!, 1e-9)
        assertEquals(4, t.baselineNights)
    }

    @Test
    fun skinTemp_missingTonight_isNotInvented() {
        val nights = listOf(night(10), night(9), night(8), night(7), night(6))
        val temps = mapOf("9" to 34.0, "8" to 34.0, "7" to 34.0, "6" to 34.0)   // none for night 10
        val t = OuraSleepMapper.build(inputs(nights, temps = temps)).skinTemp!!
        assertNull(t.deviationC)
        assertNull(t.tonightC)
    }
    // MARK: - empty reasons

    @Test
    fun noSessionsAtAll_isNoSession() {
        val s = OuraSleepMapper.build(inputs(emptyList()).copy(rawSessionCount = 0))
        assertEquals(OuraSleepStatus.NO_RING_DATA, s.status)
        assertEquals(OuraSleepEmptyReason.NO_SESSION, s.emptyReason)
    }

    @Test
    fun uncountedCaller_staysNoSession() {
        val s = OuraSleepMapper.build(inputs(emptyList()))
        assertEquals(OuraSleepEmptyReason.NO_SESSION, s.emptyReason)
    }

    @Test
    fun sessionsStoredButAllTooShort_isNoUsableStages() {
        val s = OuraSleepMapper.build(inputs(emptyList()).copy(rawSessionCount = 3))
        assertEquals(OuraSleepStatus.NO_RING_DATA, s.status)
        assertEquals(OuraSleepEmptyReason.NO_USABLE_STAGES, s.emptyReason)
    }

    @Test
    fun aRealNight_isReadyAndIgnoresTheReason() {
        val nights = listOf(night(10), night(9), night(8), night(7))
        val s = OuraSleepMapper.build(inputs(nights, hr = hrFor(nights[0])).copy(rawSessionCount = 4))
        assertEquals(OuraSleepStatus.READY, s.status)
    }

    // MARK: - ring window without stages

    private fun windowOnly(wakeDay: Long, hours: Double = 8.0) = night(wakeDay, hours, json = "[]")

    @Test
    fun aRingWindowWithNoStagesShowsTheWindowAndNoScore() {
        val n = windowOnly(10)
        val s = OuraSleepMapper.build(inputs(listOf(n), hr = hrFor(n)).copy(rawSessionCount = 1))
        assertEquals(OuraSleepStatus.NO_RING_DATA, s.status)
        assertEquals(OuraSleepEmptyReason.WINDOW_ONLY, s.emptyReason)
        assertEquals(n.startTs, s.window!!.startTs)
        assertEquals(n.endTs, s.window!!.endTs)
        assertEquals(480, s.window!!.timeInBedMin)
        assertFalse(s.stagesEstimated)
        assertNull(s.stages)
    }

    @Test
    fun theSwitchOnGivesAnEstimatedHypnogramThroughTheNormalScoring() {
        val n = windowOnly(10)
        val s = OuraSleepMapper.build(inputs(listOf(n, night(9), night(8), night(7)), hr = hrFor(n)).copy(estimateStages = true))
        assertEquals(OuraSleepStatus.READY, s.status)
        assertTrue(s.stagesEstimated)
        assertNotNull(s.stages)
        assertEquals(480, s.summary!!.timeInBedMin)
        assertTrue(s.contributors.isNotEmpty())
    }

    @Test
    fun theSwitchOnButNoHeartRateFallsBackToTheWindow() {
        val s = OuraSleepMapper.build(inputs(listOf(windowOnly(10))).copy(estimateStages = true))
        assertEquals(OuraSleepEmptyReason.WINDOW_ONLY, s.emptyReason)
        assertFalse(s.stagesEstimated)
    }

    @Test
    fun ringSuppliedStagesAreNeverReplacedByTheEstimate() {
        val n = night(10)
        val s = OuraSleepMapper.build(inputs(listOf(n, night(9), night(8)), hr = hrFor(n)).copy(estimateStages = true))
        assertEquals(OuraSleepStatus.READY, s.status)
        assertFalse(s.stagesEstimated)
    }
}
