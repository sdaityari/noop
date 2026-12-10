package com.noop.ouraviews.insights

import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.trends.OuraTrendSeries
import com.noop.ouraviews.trends.TrendDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OuraInsightsMapperTest {

    private fun series(days: Int, vary: Boolean = true) = OuraTrendSeries(
        List(days) { i ->
            TrendDay(
                key = "d$i",
                startTs = i * 86_400L,
                sleepScore = if (vary) 60.0 + (i * 7 % 13) else 70.0,
                readiness = if (vary) 50.0 + (i * 5 % 11) else 70.0,
                restingHr = 50.0 + (i * 3 % 7),
                timeAsleepMin = if (vary) 380.0 + (i * 11 % 17) else 420.0,
            )
        },
    )

    @Test
    fun noValuesAtAll_isNoData() {
        val empty = OuraTrendSeries(List(30) { TrendDay("d$it", it * 86_400L) })
        assertEquals(OuraScreenStatus.NO_DATA, OuraInsightsMapper.build(empty).status)
    }

    @Test
    fun thirteenPairs_areHidden_fourteenAreShown() {
        // One day ahead: N days give N - 1 pairs.
        val thirteen = OuraInsightsMapper.build(series(14))
        assertTrue(thirteen.insights.isEmpty())
        assertTrue(thirteen.waiting.all { it.pairs == 13 && it.reason == WaitingReason.TOO_FEW_DAYS })

        val fourteen = OuraInsightsMapper.build(series(15))
        assertEquals(4, fourteen.insights.size)
        assertTrue(fourteen.insights.all { it.n == 14 })
        assertTrue(fourteen.waiting.isEmpty())
    }

    @Test
    fun flatSeries_isWaitingForVariation_notShownAsZero() {
        val state = OuraInsightsMapper.build(series(30, vary = false))
        val flat = state.waiting.filter { it.reason == WaitingReason.NO_VARIATION }
        // Sleep score, time asleep and readiness never change; only resting HR does.
        assertEquals(4, state.waiting.size)
        assertEquals(4, flat.size)
        assertTrue(state.insights.isEmpty())
    }

    @Test
    fun shownInsights_areOrderedByStrengthAndCarryTheirSampleSize() {
        val state = OuraInsightsMapper.build(series(60))
        val abs = state.insights.map { kotlin.math.abs(it.r) }
        assertEquals(abs.sortedDescending(), abs)
        assertTrue(state.insights.all { it.n == 59 })
    }
}
