package com.noop.ouraviews.insights

import com.noop.ouraviews.trends.TrendDay
import kotlin.math.abs
import kotlin.math.sqrt

/*
 * OuraCorrelation.kt — Pearson r over aligned day pairs, with the same cut-offs and the same rough
 * significance rule as the Insights screen's relationship engine (ui/InsightsScreen.kt: pearson,
 * significanceThreshold, strengthWord). Those helpers are private to that screen, so this is a small twin
 * kept in step by OuraCorrelationTest, which pins both to the same worked values. Android-only: the Oura
 * views have no Swift counterpart.
 */

/** r is in [-1, 1]; [n] is the number of day pairs behind it. */
data class OuraCorrelation(val r: Double, val n: Int)

/** Strength bands, cut at |r| 0.1, 0.3, 0.5 and 0.7, as the Insights screen words them. */
enum class CorrelationStrength { NONE, WEAK, MODERATE, STRONG, VERY_STRONG }

object OuraCorrelationStats {

    /** Pearson correlation of paired samples. Null with fewer than 3 pairs or no variance on either side. */
    fun pearson(pairs: List<Pair<Double, Double>>): OuraCorrelation? {
        val n = pairs.size
        if (n < 3) return null
        val mx = pairs.sumOf { it.first } / n
        val my = pairs.sumOf { it.second } / n
        var sxy = 0.0
        var sxx = 0.0
        var syy = 0.0
        for ((x, y) in pairs) {
            val dx = x - mx
            val dy = y - my
            sxy += dx * dy
            sxx += dx * dx
            syy += dy * dy
        }
        val denom = sqrt(sxx * syy)
        if (denom <= 0.0 || !denom.isFinite()) return null
        return OuraCorrelation((sxy / denom).coerceIn(-1.0, 1.0), n)
    }

    /** Rough |r| level that n pairs reach by chance about one time in twenty: 2 / sqrt(n). Honest, not exact. */
    fun significanceThreshold(n: Int): Double =
        if (n < 4) 1.1 else (2.0 / sqrt(n.toDouble())).coerceAtMost(1.0)

    fun strength(r: Double): CorrelationStrength {
        val m = abs(r)
        return when {
            m < 0.1 -> CorrelationStrength.NONE
            m < 0.3 -> CorrelationStrength.WEAK
            m < 0.5 -> CorrelationStrength.MODERATE
            m < 0.7 -> CorrelationStrength.STRONG
            else -> CorrelationStrength.VERY_STRONG
        }
    }

    /**
     * Pairs `x(day i)` with `y(day i + lagDays)` over consecutive local days, keeping only pairs where both
     * values exist. [days] must be consecutive days, oldest first.
     */
    fun pairs(
        days: List<TrendDay>,
        lagDays: Int,
        x: (TrendDay) -> Double?,
        y: (TrendDay) -> Double?,
    ): List<Pair<Double, Double>> {
        if (lagDays < 0 || days.size <= lagDays) return emptyList()
        return (0 until days.size - lagDays).mapNotNull { i ->
            val a = x(days[i])
            val b = y(days[i + lagDays])
            if (a != null && b != null) a to b else null
        }
    }
}
