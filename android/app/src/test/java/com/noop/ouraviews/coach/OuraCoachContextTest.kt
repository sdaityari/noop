package com.noop.ouraviews.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins what the AI Coach is told about an Oura ring. The block is built from the same states the Sleep and
 * Today screens render, so these tests cover the text only: that the ring's figures reach the prompt, that an
 * absent signal is left out rather than zeroed, and that the HRV limit is stated so the model does not go
 * looking for a number the ring cannot supply.
 */
class OuraCoachContextTest {

    /** A UTC midnight, so clock times in these tests are easy to read. */
    private val base = 86_400L * 19_000L

    private fun night(
        day: String = "Sat 12 Dec",
        score: Int? = 81,
        band: String? = "Good",
        segments: List<OuraCoachSegment> = emptyList(),
    ) = OuraCoachNight(
        dayLabel = day,
        score = score,
        band = band,
        scoreBelowGood = false,
        stagesEstimated = false,
        asleepMin = 432,
        inBedMin = 474,
        efficiencyPct = 91,
        latencyMin = 12,
        awakenings = 2,
        awakeMin = 42,
        lightMin = 234,
        deepMin = 84,
        remMin = 114,
        restingBpm = 52,
        lowestBpm = 47,
        tempDeviationC = 0.24,
        segments = segments,
        onsetTs = base + 22 * 3600L,
        wakeTs = base + 30 * 3600L,
    )

    private fun snapshot(vararg nights: OuraCoachNight, readiness: OuraCoachReadiness? = null) =
        OuraCoachSnapshot(nights = nights.toList(), readiness = readiness, utcOffsetSec = 0)

    @Test
    fun ringSleepFiguresReachTheCoach() {
        val text = OuraCoachContext.format(snapshot(night()))
        assertTrue(text, "Sat 12 Dec: sleep score 81 (Good), asleep 7.2h, in bed 7.9h" in text)
        assertTrue(text, "efficiency 91%, latency 12 min, 2 awakenings" in text)
        assertTrue(text, "awake 0.7h, light 3.9h, deep 1.4h, REM 1.9h" in text)
        assertTrue(text, "resting HR 52, lowest HR 47, skin temp +0.2°C vs baseline" in text)
    }

    @Test
    fun hrvLimitIsStatedSoTheModelDoesNotAskForIt() {
        val text = OuraCoachContext.format(snapshot(night()))
        assertTrue(text, "Nightly HRV and respiratory rate are NOT available from this ring" in text)
        assertTrue(text, "never cite, estimate or ask about the user's HRV" in text)
        assertTrue(text, "none is Oura's own app score" in text)
    }

    @Test
    fun anAbsentSignalIsLeftOutNotZeroed() {
        val sparse = night().copy(
            efficiencyPct = null, latencyMin = null, awakenings = null, restingBpm = null,
            lowestBpm = null, tempDeviationC = null, deepMin = null, remMin = null,
            awakeMin = null, lightMin = null, inBedMin = null,
        )
        val line = OuraCoachContext.nightLine(sparse)
        assertEquals("Sat 12 Dec: sleep score 81 (Good), asleep 7.2h", line)
    }

    @Test
    fun anUnscoredNightSaysSoRatherThanInventingAScore() {
        val line = OuraCoachContext.nightLine(night(score = null, band = null))
        assertTrue(line, line.startsWith("Sat 12 Dec: sleep score n/a, asleep 7.2h"))
    }

    @Test
    fun estimatedStagesAreFlaggedAsLowerConfidence() {
        val line = OuraCoachContext.nightLine(night().copy(stagesEstimated = true))
        assertTrue(line, "stages ESTIMATED on the phone, lower confidence" in line)
    }

    @Test
    fun noNightsAndNoReadinessSaysThereIsNothingToCite() {
        val text = OuraCoachContext.format(snapshot())
        assertTrue(text, "No usable Oura nights are banked yet" in text)
        assertFalse(text, "Sleep, last" in text)
    }

    @Test
    fun aBuildingBaselineReadinessIsReportedNotInvented() {
        val readiness = OuraCoachReadiness(
            score = null, band = null, tier = null, confidence = null,
            note = "3 of 4 inputs available.",
        )
        val text = OuraCoachContext.format(snapshot(night(), readiness = readiness))
        assertTrue(text, "Readiness (est.): not available yet (3 of 4 inputs available.)." in text)
    }

    @Test
    fun readinessAndContributorsAreListed() {
        val readiness = OuraCoachReadiness(
            score = 72, band = "Moderate", tier = OuraCoachTier.MODERATE, confidence = "Medium", note = "",
            contributors = listOf(
                OuraCoachContributor("previous_night", 78, "Good", "Last night's sleep score was 78."),
                OuraCoachContributor("hrv_balance", null, null, "Not available from ring."),
            ),
        )
        val text = OuraCoachContext.format(snapshot(night(), readiness = readiness))
        assertTrue(text, "Readiness (est.): 72 (Moderate, confidence Medium)." in text)
        assertTrue(text, "- previous night: 78 Good — Last night's sleep score was 78." in text)
        assertTrue(text, "- hrv balance: not available — Not available from ring." in text)
    }

    @Test
    fun theHypnogramMergesRunsAndDropsShortOnes() {
        fun seg(startMin: Int, endMin: Int, stage: Char) =
            OuraCoachSegment(base + 22 * 3600L + startMin * 60L, base + 22 * 3600L + endMin * 60L, stage)
        val night = night(
            segments = listOf(
                seg(0, 30, 'L'),
                seg(30, 45, 'L'), // contiguous with the one above: one 45-minute run
                seg(45, 48, 'W'), // 3 minutes: under the 5-minute floor
                seg(48, 100, 'D'),
            ),
        )
        val block = OuraCoachContext.hypnogramBlock(night, utcOffsetSec = 0)
        assertEquals(
            "Latest night's hypnogram (22:00–06:00; W awake, L light, D deep, R REM; " +
                "runs under 5 min omitted):\n  22:00 L 45m | 22:48 D 52m",
            block,
        )
    }

    @Test
    fun noSegmentsMeansNoHypnogramBlock() {
        assertNull(OuraCoachContext.hypnogramBlock(night(), utcOffsetSec = 0))
    }

    @Test
    fun clockTimesFollowTheOffsetAndWrapAtMidnight() {
        assertEquals("00:30", OuraCoachContext.clock(base + 23 * 3600L + 30 * 60L, 3_600))
        assertEquals("23:59", OuraCoachContext.clock(base + 60L, -120))
    }

    @Test
    fun onlyTheNewestNightGetsContributors() {
        val contributors = listOf(OuraCoachContributor("efficiency", 88, "Good", "91% efficient."))
        val newest = night(day = "Sat 12 Dec").copy(contributors = contributors)
        val older = night(day = "Fri 11 Dec").copy(contributors = contributors)
        val text = OuraCoachContext.format(snapshot(newest, older))
        assertEquals(1, Regex("Latest night's sleep score contributors").findAll(text).count())
        assertTrue(text, "Sleep, last 2 nights (newest first, by wake day):" in text)
    }
}
