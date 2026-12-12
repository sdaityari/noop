package com.noop.analytics.oura

/**
 * EXPERIMENTAL, default-off, NOT validated. An on-phone estimate of a hypnogram for a night where the ring
 * sent a sleep window but no stage records (the Ring 5 behaviour seen so far). The thresholds below are
 * generic physiology heuristics chosen by the author, not fitted to or checked against any ground truth
 * (no polysomnography, no ring staging to compare with). It is shown only behind a Diagnostics switch,
 * labelled "estimated", and nothing downstream (score, contributors, baselines) reads it.
 *
 * Inputs are only what NOOP already stores for the ring: heart-rate samples and motion windows inside the
 * ring's own sleep window. Epochs are 5 minutes. Android-only; there is no Swift twin by design (AGENTS.md:
 * a derived signal stays instrumentation until validated).
 */
object EstimatedHypnogram {
    const val EPOCH_SEC: Long = 300L
    const val MIN_EPOCHS: Int = 6
    const val MIN_HR_COVERAGE: Double = 0.5

    /** Motion seconds inside one epoch at or above which the epoch reads as awake. */
    const val WAKE_MOTION_SEC: Int = 20

    /** Epoch median HR this many bpm above the night's median reads as awake. */
    const val WAKE_HR_MARGIN: Double = 10.0

    /** Deep: epoch HR in the lowest quarter of the night's [p10, p50] band, still, and a steady rate. */
    const val DEEP_BAND: Double = 0.25
    const val DEEP_MAX_RANGE: Int = 6

    /** REM: still, but the heart rate swings inside the epoch. */
    const val REM_MIN_RANGE: Int = 8

    data class Result(val segments: List<SleepSegment>, val hrCoverage: Double)

    fun estimate(startTs: Long, endTs: Long, hr: List<HrPoint>, motion: List<MotionWindow>?): Result? {
        val n = ((endTs - startTs) / EPOCH_SEC).toInt()
        if (n < MIN_EPOCHS) return null
        val hrBy = Array(n) { ArrayList<Int>() }
        for (p in hr) {
            if (p.ts < startTs || p.bpm < ScoringConfig.Hr.plausibleMinBpm || p.bpm > ScoringConfig.Hr.plausibleMaxBpm) continue
            val i = ((p.ts - startTs) / EPOCH_SEC).toInt()
            if (i in 0 until n) hrBy[i].add(p.bpm)
        }
        val motionSec = IntArray(n)
        motion?.forEach { w ->
            if (w.ts < startTs) return@forEach
            val i = ((w.ts - startTs) / EPOCH_SEC).toInt()
            if (i in 0 until n) motionSec[i] += w.motionSeconds
        }
        val med = DoubleArray(n) { Double.NaN }
        val range = IntArray(n)
        var covered = 0
        for (i in 0 until n) {
            val v = hrBy[i]
            if (v.isEmpty()) continue
            covered++
            med[i] = OuraScoringMath.median(v.map { it.toDouble() })!!
            range[i] = v.max() - v.min()
        }
        val coverage = covered.toDouble() / n
        if (coverage < MIN_HR_COVERAGE) return null

        val sorted = med.filter { !it.isNaN() }.sorted()
        val p10 = quantile(sorted, 0.10)
        val p50 = quantile(sorted, 0.50)
        val deepCut = p10 + DEEP_BAND * (p50 - p10)

        val stage = arrayOfNulls<SleepStage>(n)
        for (i in 0 until n) {
            val moving = motionSec[i] >= WAKE_MOTION_SEC
            stage[i] = when {
                med[i].isNaN() -> if (moving) SleepStage.WAKE else null
                moving || med[i] >= p50 + WAKE_HR_MARGIN -> SleepStage.WAKE
                med[i] <= deepCut && range[i] <= DEEP_MAX_RANGE -> SleepStage.DEEP
                range[i] >= REM_MIN_RANGE -> SleepStage.REM
                else -> SleepStage.LIGHT
            }
        }
        // Epochs with neither HR nor motion carry the previous stage (LIGHT at the start).
        var prev = SleepStage.LIGHT
        val filled = Array(n) { i -> (stage[i] ?: prev).also { prev = it } }
        // One lone epoch between two equal neighbours takes the neighbours' stage (awake is kept).
        val smooth = filled.copyOf()
        for (i in 1 until n - 1) {
            if (filled[i] != SleepStage.WAKE && filled[i - 1] == filled[i + 1] && filled[i] != filled[i - 1]) {
                smooth[i] = filled[i - 1]
            }
        }
        val segs = ArrayList<SleepSegment>()
        var runStart = 0
        for (i in 1..n) {
            if (i == n || smooth[i] != smooth[runStart]) {
                val s = startTs + runStart * EPOCH_SEC
                val e = if (i == n) endTs else startTs + i * EPOCH_SEC
                segs.add(SleepSegment(s, e, smooth[runStart]))
                runStart = i
            }
        }
        return Result(segs, coverage)
    }

    private fun quantile(sorted: List<Double>, q: Double): Double {
        val pos = q * (sorted.size - 1)
        val lo = pos.toInt()
        val hi = minOf(lo + 1, sorted.size - 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo)
    }
}
