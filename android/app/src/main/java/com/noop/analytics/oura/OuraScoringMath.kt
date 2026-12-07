package com.noop.analytics.oura

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/*
 * OuraScoringMath.kt — small pure helpers shared by the Oura scorers (median, circular time-of-day
 * statistics, weighted combination, contributor builders). Internal: the public surface is the
 * scorer objects and OuraScoringModels.kt.
 */
internal object OuraScoringMath {

    /** Median of [values] (mean of the two middle values when even); null when empty. */
    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    const val MINUTES_PER_DAY: Double = 1440.0

    /** Local minute-of-day (0 until 1440) of the midpoint of [night]. */
    fun midpointMinuteOfDay(night: NightTiming): Double {
        val midLocalSec = (night.startTs + night.endTs) / 2.0 + night.utcOffsetSec
        val minutes = midLocalSec / 60.0
        val m = minutes - MINUTES_PER_DAY * floor(minutes / MINUTES_PER_DAY)
        return m
    }

    /** Signed shortest distance from [b] to [a] on the 24-hour circle, in minutes (-720 until 720]. */
    fun circularDiffMin(a: Double, b: Double): Double {
        var d = (a - b) % MINUTES_PER_DAY
        if (d > MINUTES_PER_DAY / 2) d -= MINUTES_PER_DAY
        if (d <= -MINUTES_PER_DAY / 2) d += MINUTES_PER_DAY
        return d
    }

    /** Circular mean of minute-of-day values; null when empty. */
    fun circularMeanMin(minutes: List<Double>): Double? {
        if (minutes.isEmpty()) return null
        var sx = 0.0
        var sy = 0.0
        for (m in minutes) {
            val ang = m / MINUTES_PER_DAY * 2.0 * PI
            sx += cos(ang)
            sy += sin(ang)
        }
        var mean = atan2(sy, sx) / (2.0 * PI) * MINUTES_PER_DAY
        if (mean < 0) mean += MINUTES_PER_DAY
        return mean
    }

    /** Mean absolute circular deviation of [minutes] from their own circular mean; null when empty. */
    fun meanAbsCircularDeviationMin(minutes: List<Double>): Double? {
        val mean = circularMeanMin(minutes) ?: return null
        return minutes.sumOf { abs(circularDiffMin(it, mean)) } / minutes.size
    }

    /** Clamp to the 0-100 score range. */
    fun clamp100(x: Double): Double = x.coerceIn(0.0, 100.0)

    /** Format minutes as "7h 12m" (or "45m"). */
    fun fmtMin(minutes: Double): String {
        val total = Math.round(minutes).toInt().coerceAtLeast(0)
        val h = total / 60
        val m = total % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    /** A scored contributor: [score] is clamped, labelled and marked [OuraScoreState.ESTIMATE]. */
    fun scored(key: String, score: Double, weight: Double, code: String, reason: String): Contributor {
        val s = clamp100(score)
        return Contributor(key, s, ScoreLabel.forScore(s), OuraScoreState.ESTIMATE, code, reason, weight)
    }

    /** A contributor that could not be scored, with its [state] and why. */
    fun unscored(key: String, state: OuraScoreState, weight: Double, code: String, reason: String): Contributor =
        Contributor(key, null, null, state, code, reason, weight)

    /**
     * Weighted mean over the contributors that have a score, renormalising so missing contributors drop
     * out. Returns (score or null, number of scored contributors).
     */
    fun combine(contributors: List<Contributor>): Pair<Double?, Int> {
        var num = 0.0
        var den = 0.0
        var n = 0
        for (c in contributors) {
            val s = c.score ?: continue
            num += c.weight * s
            den += c.weight
            n++
        }
        return if (den > 0.0) Pair(clamp100(num / den), n) else Pair(null, 0)
    }
}
