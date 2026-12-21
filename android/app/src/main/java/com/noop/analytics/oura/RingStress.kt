package com.noop.analytics.oura

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * EXPERIMENTAL, NOT validated. A 0-100 "stress load" estimate for an Oura ring wearer, from the ring's
 * overnight HRV, calm daytime heart rate and last night's sleep. Higher means more physiological strain.
 * There is no ground truth for it (no Oura app to compare with), so every surface labels it an estimate, and
 * the constants below are documented heuristics, not fitted values. Android only; no Swift twin by design.
 *
 *  - HRV: last night's ring-reported RMSSD against the mean of the nights before it. Lower than usual is
 *    more stress; 2 standard deviations below usual is 100. Needs [MIN_HRV_BASELINE] earlier nights.
 *  - Heart rate: the median heart rate of calm waking 5-minute epochs (no 0x47 motion in the epoch or the
 *    one before it) against your recent overnight resting heart rate. [HR_RELAXED_EXCESS_BPM] above resting is
 *    typical for sitting still and scores 0; [HR_HIGH_EXCESS_BPM] above scores 100.
 *  - Sleep: shortfall from [SLEEP_NEED_MIN] minutes (60 %) and efficiency under [EFF_FULL_PCT] % (40 %).
 *
 * A missing component is left out and the rest re-weighted; fewer than [MIN_COMPONENTS] gives no score.
 */
object RingStress {
    const val MIN_HRV_BASELINE: Int = 4
    const val MIN_CALM_EPOCHS: Int = 6                 // 30 minutes of calm waking heart rate
    const val HR_RELAXED_EXCESS_BPM: Double = 8.0
    const val HR_HIGH_EXCESS_BPM: Double = 30.0
    const val SLEEP_NEED_MIN: Double = 480.0
    const val SLEEP_SHORT_FULL_MIN: Double = 180.0     // 3 h short of need scores 100
    const val EFF_FULL_PCT: Double = 90.0
    const val EFF_LOW_PCT: Double = 65.0
    const val HRV_SD_FLOOR_FRACTION: Double = 0.10
    const val HRV_STRESS_PER_SD: Double = 25.0
    const val W_HRV: Double = 0.40
    const val W_HR: Double = 0.35
    const val W_SLEEP: Double = 0.25
    const val MIN_COMPONENTS: Int = 2
    const val EPOCH_SEC: Long = 300L
    private const val MIN_HR_PER_EPOCH = 3

    enum class Key { HRV, HEART_RATE, SLEEP }
    enum class Level { RELAXED, STEADY, ELEVATED, HIGH }

    data class Inputs(
        val lastNightHrv: Double?,
        /** Ring-reported nightly RMSSD for the nights BEFORE [lastNightHrv], any order. */
        val priorHrv: List<Double>,
        val calmDaytimeHr: Double?,
        val calmEpochs: Int,
        val restingHr: Double?,
        val sleepMinutes: Double?,
        val sleepEfficiencyPct: Double?,
    )

    data class Component(val key: Key, val stress: Int, val weight: Double, val detail: String)

    data class Result(val score: Int, val level: Level, val components: List<Component>)

    fun level(score: Int): Level = when {
        score < 25 -> Level.RELAXED
        score < 50 -> Level.STEADY
        score < 75 -> Level.ELEVATED
        else -> Level.HIGH
    }

    fun score(i: Inputs): Result? {
        val parts = ArrayList<Component>()
        hrv(i)?.let(parts::add)
        heartRate(i)?.let(parts::add)
        sleep(i)?.let(parts::add)
        if (parts.size < MIN_COMPONENTS) return null
        val w = parts.sumOf { it.weight }
        val s = Math.round(parts.sumOf { it.stress * it.weight } / w).toInt().coerceIn(0, 100)
        return Result(s, level(s), parts)
    }

    private fun hrv(i: Inputs): Component? {
        val last = i.lastNightHrv ?: return null
        if (i.priorHrv.size < MIN_HRV_BASELINE) return null
        val mean = i.priorHrv.average()
        val sd = max(sqrt(i.priorHrv.sumOf { (it - mean) * (it - mean) } / i.priorHrv.size), mean * HRV_SD_FLOOR_FRACTION)
        val z = (last - mean) / sd
        val stress = clamp100(50.0 - HRV_STRESS_PER_SD * z)
        return Component(Key.HRV, stress, W_HRV, "${Math.round(last)} ms vs ${Math.round(mean)} ms usual")
    }

    private fun heartRate(i: Inputs): Component? {
        val calm = i.calmDaytimeHr ?: return null
        val rest = i.restingHr ?: return null
        if (i.calmEpochs < MIN_CALM_EPOCHS) return null
        val excess = calm - rest
        val stress = clamp100((excess - HR_RELAXED_EXCESS_BPM) / (HR_HIGH_EXCESS_BPM - HR_RELAXED_EXCESS_BPM) * 100.0)
        return Component(Key.HEART_RATE, stress, W_HR, "${Math.round(calm)} bpm calm vs ${Math.round(rest)} bpm resting")
    }

    private fun sleep(i: Inputs): Component? {
        val dur = i.sleepMinutes?.let { clamp100((SLEEP_NEED_MIN - it) / SLEEP_SHORT_FULL_MIN * 100.0) }
        val eff = i.sleepEfficiencyPct?.let { clamp100((EFF_FULL_PCT - it) / (EFF_FULL_PCT - EFF_LOW_PCT) * 100.0) }
        val stress = when {
            dur != null && eff != null -> Math.round(0.6 * dur + 0.4 * eff).toInt()
            dur != null -> dur
            eff != null -> eff
            else -> return null
        }
        val hours = i.sleepMinutes?.let { String.format(java.util.Locale.US, "%.1f h", it / 60.0) } ?: "n/a"
        return Component(Key.SLEEP, stress, W_SLEEP, hours)
    }

    private fun clamp100(v: Double): Int = Math.round(min(100.0, max(0.0, v))).toInt()

    /**
     * Median heart rate of calm waking epochs in [fromTs, toTs): epochs with at least [MIN_HR_PER_EPOCH] samples, not
     * inside a sleep window, and with no 0x47 motion in the epoch or the one before it (heart rate lags movement).
     * Returns (median, epochCount); median is null when there are none.
     */
    fun calmDaytimeHr(
        hr: List<HrPoint>,
        motion: List<MotionWindow>,
        sleepWindows: List<LongRange>,
        fromTs: Long,
        toTs: Long,
    ): Pair<Double?, Int> {
        val n = ((toTs - fromTs) / EPOCH_SEC).toInt()
        if (n <= 0) return null to 0
        val by = Array(n) { ArrayList<Int>() }
        for (p in hr) {
            if (p.ts < fromTs || p.ts >= toTs) continue
            if (p.bpm < ScoringConfig.Hr.plausibleMinBpm || p.bpm > ScoringConfig.Hr.plausibleMaxBpm) continue
            by[((p.ts - fromTs) / EPOCH_SEC).toInt()].add(p.bpm)
        }
        val moving = BooleanArray(n)
        for (m in motion) {
            if (m.ts < fromTs || m.ts >= toTs || m.motionSeconds <= 0) continue
            moving[((m.ts - fromTs) / EPOCH_SEC).toInt()] = true
        }
        val meds = ArrayList<Double>()
        for (k in 0 until n) {
            if (by[k].size < MIN_HR_PER_EPOCH || moving[k] || (k > 0 && moving[k - 1])) continue
            val mid = fromTs + k * EPOCH_SEC + EPOCH_SEC / 2
            if (sleepWindows.any { mid in it }) continue
            val s = by[k].sorted()
            meds.add(if (s.size % 2 == 1) s[s.size / 2].toDouble() else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0)
        }
        if (meds.isEmpty()) return null to 0
        meds.sort()
        val med = if (meds.size % 2 == 1) meds[meds.size / 2] else (meds[meds.size / 2 - 1] + meds[meds.size / 2]) / 2.0
        return med to meds.size
    }
}
