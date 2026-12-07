package com.noop.analytics.oura

import kotlin.math.ceil

/*
 * RestingHr.kt — lowest and lowest-SUSTAINED overnight heart rate from a sleep window.
 *
 * Android-only (no Swift twin) — see ScoringConfig.kt. Pure, deterministic, DB-free.
 */

/** Overnight resting / lowest HR scorer. */
object RestingHr {

    /**
     * Method. Inside [RestingHrInput.windowStartTs, windowEndTs) the HR samples (implausible bpm
     * dropped) are grouped into [ScoringConfig.RestingHr.bucketSec] buckets and each bucket reduced to its
     * MEDIAN, so a single noisy sample cannot be the minimum.
     *
     *  - lowestHr = the smallest bucket median (with its bucket start time).
     *  - restingHr = the smallest median of the present bucket medians over any run of
     *    [ScoringConfig.RestingHr.sustainedBuckets] consecutive buckets (30 min by default) holding at
     *    least [ScoringConfig.RestingHr.minBucketsInSustainedWindow] buckets with data. This is the
     *    "lowest sustained" value; it is never below lowestHr. [RestingHrResult.restingHrStartTs] is the
     *    start of that 30-minute window (the earliest one on a tie); because it is a median, up to two of
     *    the window's six buckets may sit above the reported value.
     *
     * Gating: if fewer than [ScoringConfig.RestingHr.minCoverage] of the window's buckets hold data,
     * neither value is reported ([OuraScoreState.NO_DATA_YET]) and [RestingHrResult.note] says so.
     * Gaps are data and are never interpolated; if coverage passes but no 30-minute run has enough
     * buckets, only lowestHr is reported.
     *
     * Limits: Oura overnight HR is reconstructed from banked inter-beat intervals, not a continuous HR
     * stream, so coverage can be uneven. This is an estimate and is not claimed to match any other
     * device's resting HR.
     */
    fun compute(input: RestingHrInput): RestingHrResult {
        val cfg = ScoringConfig.RestingHr
        val spanSec = input.windowEndTs - input.windowStartTs
        if (spanSec <= 0L) return empty(0, "No sleep window.")
        val totalBuckets = ceil(spanSec.toDouble() / cfg.bucketSec).toInt()

        val byBucket = HashMap<Int, MutableList<Double>>()
        for (p in input.hr) {
            if (p.ts < input.windowStartTs || p.ts >= input.windowEndTs) continue
            if (p.bpm < ScoringConfig.Hr.plausibleMinBpm || p.bpm > ScoringConfig.Hr.plausibleMaxBpm) continue
            val idx = ((p.ts - input.windowStartTs) / cfg.bucketSec).toInt()
            byBucket.getOrPut(idx) { mutableListOf() }.add(p.bpm.toDouble())
        }
        val medians = HashMap<Int, Double>()
        for ((idx, v) in byBucket) OuraScoringMath.median(v)?.let { medians[idx] = it }

        val have = medians.size
        val coverage = have.toDouble() / totalBuckets
        if (have == 0) return empty(totalBuckets, "No heart-rate samples in the sleep window.")
        if (coverage < cfg.minCoverage) {
            return RestingHrResult(
                state = OuraScoreState.NO_DATA_YET, restingHr = null, restingHrStartTs = null,
                lowestHr = null, lowestHrTs = null, coverage = coverage,
                bucketsWithData = have, totalBuckets = totalBuckets,
                note = "Heart-rate coverage ${Math.round(coverage * 100)}% is below the " +
                    "${Math.round(cfg.minCoverage * 100)}% needed.",
                configVersion = ScoringConfig.VERSION,
            )
        }

        // Earliest bucket wins a tie, so the result is deterministic.
        val lowestIdx = medians.entries.minWith(compareBy({ it.value }, { it.key })).key
        val lowest = medians.getValue(lowestIdx)

        var bestVal: Double? = null
        var bestStart = -1
        for (i in 0..(totalBuckets - cfg.sustainedBuckets)) {
            val present = (i until i + cfg.sustainedBuckets).mapNotNull { medians[it] }
            if (present.size < cfg.minBucketsInSustainedWindow) continue
            val v = OuraScoringMath.median(present)!!
            if (bestVal == null || v < bestVal) {
                bestVal = v
                bestStart = i
            }
        }
        val note = if (bestVal == null) {
            "No ${cfg.sustainedBuckets * cfg.bucketSec / 60}-minute stretch has enough data; lowest HR only."
        } else {
            ""
        }
        return RestingHrResult(
            state = OuraScoreState.ESTIMATE,
            restingHr = bestVal,
            restingHrStartTs = if (bestVal != null) input.windowStartTs + bestStart * cfg.bucketSec else null,
            lowestHr = lowest,
            lowestHrTs = input.windowStartTs + lowestIdx * cfg.bucketSec,
            coverage = coverage, bucketsWithData = have, totalBuckets = totalBuckets,
            note = note, configVersion = ScoringConfig.VERSION,
        )
    }

    private fun empty(totalBuckets: Int, note: String) = RestingHrResult(
        state = OuraScoreState.NO_DATA_YET, restingHr = null, restingHrStartTs = null,
        lowestHr = null, lowestHrTs = null, coverage = 0.0,
        bucketsWithData = 0, totalBuckets = totalBuckets, note = note,
        configVersion = ScoringConfig.VERSION,
    )
}
