package com.noop.ouraviews.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the Oura suggestion chips. The Whoop chips key off charge, HRV and Effort, which the Oura views do not
 * produce, so a ring wearer saw only the generic fallback, including an HRV question the coach could not
 * answer. These chips key off the ring's own sleep score, Readiness (est.) and time asleep.
 */
class OuraCoachSuggestionsTest {

    private fun night(
        asleepMin: Int? = 450,
        belowGood: Boolean = false,
        segments: List<OuraCoachSegment> = emptyList(),
    ) = OuraCoachNight(
        dayLabel = "Sat 12 Dec", score = 80, band = "Good", scoreBelowGood = belowGood, stagesEstimated = false,
        asleepMin = asleepMin, inBedMin = null, efficiencyPct = null, latencyMin = null, awakenings = null,
        awakeMin = null, lightMin = null, deepMin = null, remMin = null, restingBpm = null, lowestBpm = null,
        tempDeviationC = null, segments = segments,
    )

    private fun readiness(tier: OuraCoachTier?) =
        OuraCoachReadiness(score = null, band = null, tier = tier, confidence = null, note = "")

    private fun snap(night: OuraCoachNight?, tier: OuraCoachTier? = null) = OuraCoachSnapshot(
        nights = listOfNotNull(night), readiness = tier?.let { readiness(it) }, utcOffsetSec = 0,
    )

    private val stageSegment = listOf(OuraCoachSegment(0L, 3_600L, 'D'))

    @Test
    fun noSnapshotFallsBackToTheGenericOuraSet() {
        assertEquals(OuraCoachSuggestions.fallback, OuraCoachSuggestions.suggestions(null))
        assertEquals(OuraCoachSuggestions.fallback, OuraCoachSuggestions.suggestions(snap(null)))
    }

    @Test
    fun theFallbackNeverAsksAboutHrv() {
        assertTrue(OuraCoachSuggestions.fallback.none { it.contains("HRV", ignoreCase = true) })
        assertEquals(4, OuraCoachSuggestions.fallback.size)
    }

    @Test
    fun aGoodNightWithNoReadinessTierHasNothingContextualToSay() {
        assertEquals(OuraCoachSuggestions.fallback, OuraCoachSuggestions.suggestions(snap(night())))
    }

    @Test
    fun readinessTierPicksOnePrescriptionChip() {
        fun first(tier: OuraCoachTier) = OuraCoachSuggestions.suggestions(snap(night(), tier)).first()
        assertEquals("Readiness is low today — what should I do?", first(OuraCoachTier.LOW))
        assertEquals("Quality over volume today — plan my session", first(OuraCoachTier.MODERATE))
        assertEquals("Green light — how hard can I push today?", first(OuraCoachTier.HIGH))
    }

    @Test
    fun aBelowGoodScoreAndShortSleepEachAddTheirChip() {
        val chips = OuraCoachSuggestions.suggestions(
            snap(night(asleepMin = 330, belowGood = true, segments = stageSegment), OuraCoachTier.LOW),
        )
        assertEquals(
            listOf(
                "Readiness is low today — what should I do?",
                "What dragged my sleep score down last night?",
                "I slept poorly — how do I recover today?",
                "Walk me through last night's sleep stages",
            ),
            chips,
        )
    }

    @Test
    fun exactlySixHoursIsNotPoorSleep() {
        val chips = OuraCoachSuggestions.suggestions(snap(night(asleepMin = 360), OuraCoachTier.HIGH))
        assertFalse(chips.any { it.startsWith("I slept poorly") })
    }

    @Test
    fun theStagesChipNeedsAHypnogramToAnswerFrom() {
        val withStages = OuraCoachSuggestions.suggestions(snap(night(segments = stageSegment), OuraCoachTier.HIGH))
        val without = OuraCoachSuggestions.suggestions(snap(night(), OuraCoachTier.HIGH))
        assertEquals("Walk me through last night's sleep stages", withStages.last())
        assertEquals("Analyse my sleep", without.last())
    }

    @Test
    fun neverMoreThanFourChipsAndTheStableOneIsLast() {
        val chips = OuraCoachSuggestions.suggestions(
            snap(night(asleepMin = 300, belowGood = true), OuraCoachTier.LOW),
        )
        assertTrue(chips.size <= 4)
        assertEquals("Analyse my sleep", chips.last())
    }
}
