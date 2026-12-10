package com.noop.ouraviews.insights

import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.trends.OuraTrendSeries
import com.noop.ouraviews.trends.TrendDay
import kotlin.math.abs

/*
 * OuraInsightsMapper.kt — correlations between the ring-derived daily series. Pure.
 *
 * Every pairing looks one day ahead (an earlier day's value against the following day's), so a pair never
 * correlates a night with the readiness that night itself fed into. Readiness (est.) is still partly built
 * from sleep, so the screen says that some link between those series is by design.
 *
 * An insight with fewer than [MIN_PAIRS] day pairs is hidden: no r, no strength word.
 */

object OuraInsightsMapper {

    /** Fewest aligned day pairs before a correlation is shown. */
    const val MIN_PAIRS = 14

    /** Days between the two values of a pair. */
    const val LAG_DAYS = 1

    private class Spec(val kind: InsightKind, val x: (TrendDay) -> Double?, val y: (TrendDay) -> Double?)

    private val specs = listOf(
        Spec(InsightKind.SLEEP_TO_READINESS, { it.sleepScore }, { it.readiness }),
        Spec(InsightKind.ASLEEP_TO_READINESS, { it.timeAsleepMin }, { it.readiness }),
        Spec(InsightKind.ASLEEP_TO_RESTING_HR, { it.timeAsleepMin }, { it.restingHr }),
        Spec(InsightKind.READINESS_CARRYOVER, { it.readiness }, { it.readiness }),
    )

    fun build(series: OuraTrendSeries): OuraInsightsUiState {
        if (series.days.none { !it.isEmpty }) return OuraInsightsUiState(OuraScreenStatus.NO_DATA)

        val shown = ArrayList<InsightUi>()
        val waiting = ArrayList<WaitingInsightUi>()
        for (spec in specs) {
            val pairs = OuraCorrelationStats.pairs(series.days, LAG_DAYS, spec.x, spec.y)
            if (pairs.size < MIN_PAIRS) {
                waiting.add(WaitingInsightUi(spec.kind, pairs.size, WaitingReason.TOO_FEW_DAYS))
                continue
            }
            val c = OuraCorrelationStats.pearson(pairs)
            if (c == null) {
                waiting.add(WaitingInsightUi(spec.kind, pairs.size, WaitingReason.NO_VARIATION))
                continue
            }
            shown.add(
                InsightUi(
                    kind = spec.kind,
                    r = c.r,
                    n = c.n,
                    strength = OuraCorrelationStats.strength(c.r),
                    positive = c.r > 0.0,
                    beyondChance = abs(c.r) >= OuraCorrelationStats.significanceThreshold(c.n),
                ),
            )
        }
        return OuraInsightsUiState(
            status = OuraScreenStatus.READY,
            insights = shown.sortedByDescending { abs(it.r) },
            waiting = waiting,
        )
    }
}
