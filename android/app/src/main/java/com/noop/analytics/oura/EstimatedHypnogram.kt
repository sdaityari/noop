package com.noop.analytics.oura

/**
 * EXPERIMENTAL, default-off, NOT validated. An on-phone estimate of a hypnogram for a night where the ring
 * sent a sleep window but no stage records (the Ring 5 behaviour seen so far). Every threshold below is a
 * generic physiology heuristic chosen by the author by looking at ONE real night; none is fitted to or
 * checked against ground truth (no polysomnography, no ring staging to compare with). It is shown only
 * behind a Diagnostics switch and labelled "estimated"; an estimated sleep score is never fed to Readiness.
 *
 * Inputs: the heart-rate samples and 0x47 motion windows NOOP already stores for the ring, inside the
 * ring's own sleep window. 5-minute epochs. Android-only; no Swift twin by design (AGENTS.md: a derived
 * signal stays instrumentation until validated).
 *
 * Method (v2; v1 called almost every epoch REM because heart rate inside a 5-minute epoch is noisy):
 *  1. Per epoch: median heart rate (gaps carry the previous value) and seconds of motion. HR is smoothed with
 *     a 15-minute rolling median, motion with a 1-2-1 kernel over neighbouring epochs.
 *  2. WAKE: smoothed motion high, or heart rate far above the night's median with some motion. A bout needs
 *     two consecutive epochs (10 min) or one burst of [STRONG_MOTION_SEC]; in the MIDDLE of the night it also
 *     needs heart rate at or above its local 2-hour trend (a position change with a calm heart is not an
 *     awakening). A bout touching either end of the window needs motion alone.
 *  3. Non-wake epochs are judged against a 2-hour rolling median of smoothed HR, and only while still:
 *     DEEP = at least [STAGE_DEV_BPM] below it; REM = at least that far above it and at least
 *     [REM_AFTER_ONSET_MIN] minutes after sleep onset; otherwise LIGHT.
 *  4. DEEP/REM runs shorter than [MIN_STAGE_EPOCHS] become LIGHT; the epoch right after a wake bout is never REM.
 */
object EstimatedHypnogram {
    const val EPOCH_SEC: Long = 300L
    const val MIN_EPOCHS: Int = 6
    const val MIN_HR_COVERAGE: Double = 0.5

    const val WAKE_MOTION_SEC: Double = 14.0
    const val WAKE_HR_MARGIN_BPM: Double = 12.0
    const val WAKE_HR_MOTION_SEC: Double = 6.0
    const val STRONG_MOTION_SEC: Int = 30
    const val MIN_WAKE_EPOCHS: Int = 2
    const val STILL_MOTION_SEC: Double = 5.0
    const val STAGE_DEV_BPM: Double = 1.0
    const val REM_AFTER_ONSET_MIN: Int = 60
    const val MIN_STAGE_EPOCHS: Int = 2
    private const val TREND_HALF_WIDTH: Int = 12      // +-12 epochs = a 2-hour window

    data class Result(val segments: List<SleepSegment>, val hrCoverage: Double)

    private const val W = 0
    private const val L = 1
    private const val D = 2
    private const val R = 3

    fun estimate(startTs: Long, endTs: Long, hr: List<HrPoint>, motion: List<MotionWindow>?): Result? {
        val n = ((endTs - startTs) / EPOCH_SEC).toInt()
        if (n < MIN_EPOCHS) return null
        val hrBy = Array(n) { ArrayList<Double>() }
        for (p in hr) {
            if (p.ts < startTs || p.bpm < ScoringConfig.Hr.plausibleMinBpm || p.bpm > ScoringConfig.Hr.plausibleMaxBpm) continue
            val i = ((p.ts - startTs) / EPOCH_SEC).toInt()
            if (i in 0 until n) hrBy[i].add(p.bpm.toDouble())
        }
        val motionSec = IntArray(n)
        motion?.forEach { w ->
            if (w.ts < startTs) return@forEach
            val i = ((w.ts - startTs) / EPOCH_SEC).toInt()
            if (i in 0 until n) motionSec[i] += w.motionSeconds
        }
        var covered = 0
        val med = DoubleArray(n)
        var carry = Double.NaN
        for (i in 0 until n) {
            if (hrBy[i].isNotEmpty()) {
                covered++
                carry = median(hrBy[i])
            }
            med[i] = carry
        }
        val coverage = covered.toDouble() / n
        if (coverage < MIN_HR_COVERAGE) return null
        val firstValue = med.first { !it.isNaN() }
        for (i in 0 until n) if (med[i].isNaN()) med[i] = firstValue else break

        val hrS = DoubleArray(n) { i -> median(window(med, i, 1)) }
        val ms = DoubleArray(n) { i ->
            val prev = if (i > 0) motionSec[i - 1] else motionSec[i]
            val next = if (i < n - 1) motionSec[i + 1] else motionSec[i]
            0.25 * prev + 0.5 * motionSec[i] + 0.25 * next
        }
        val night = median(hrS.toList())
        val trendAll = DoubleArray(n) { i -> median(window(hrS, i, TREND_HALF_WIDTH)) }

        val wakeCand = BooleanArray(n) { i ->
            ms[i] >= WAKE_MOTION_SEC || (hrS[i] >= night + WAKE_HR_MARGIN_BPM && ms[i] >= WAKE_HR_MOTION_SEC)
        }
        val stage = IntArray(n) { L }
        var i = 0
        while (i < n) {
            if (!wakeCand[i]) { i++; continue }
            var j = i
            while (j < n && wakeCand[j]) j++
            var strong = false
            var hrOk = false
            for (k in i until j) {
                if (motionSec[k] >= STRONG_MOTION_SEC) strong = true
                if (hrS[k] - trendAll[k] >= 0.0) hrOk = true
            }
            val edge = i <= 1 || j >= n - 2
            if ((j - i >= MIN_WAKE_EPOCHS || strong) && (edge || hrOk)) for (k in i until j) stage[k] = W
            i = j
        }
        val onset = (0 until n).firstOrNull { stage[it] != W } ?: 0

        val trend = DoubleArray(n) { k ->
            val a = ArrayList<Double>()
            for (x in maxOf(0, k - TREND_HALF_WIDTH)..minOf(n - 1, k + TREND_HALF_WIDTH)) if (stage[x] != W) a.add(hrS[x])
            if (a.isEmpty()) night else median(a)
        }
        for (k in 0 until n) {
            if (stage[k] == W) continue
            val dev = hrS[k] - trend[k]
            val still = ms[k] <= STILL_MOTION_SEC
            stage[k] = when {
                still && dev <= -STAGE_DEV_BPM -> D
                still && dev >= STAGE_DEV_BPM && (k - onset) * (EPOCH_SEC / 60).toInt() >= REM_AFTER_ONSET_MIN -> R
                else -> L
            }
        }
        var a = 0
        while (a < n) {
            var b = a
            while (b < n && stage[b] == stage[a]) b++
            if ((stage[a] == D || stage[a] == R) && b - a < MIN_STAGE_EPOCHS) for (k in a until b) stage[k] = L
            a = b
        }
        for (k in 1 until n) if (stage[k] == R && stage[k - 1] == W) stage[k] = L

        val segs = ArrayList<SleepSegment>()
        var runStart = 0
        for (k in 1..n) {
            if (k == n || stage[k] != stage[runStart]) {
                val s = startTs + runStart * EPOCH_SEC
                val e = if (k == n) endTs else startTs + k * EPOCH_SEC
                segs.add(SleepSegment(s, e, toStage(stage[runStart])))
                runStart = k
            }
        }
        return Result(segs, coverage)
    }

    private fun toStage(c: Int): SleepStage = when (c) {
        W -> SleepStage.WAKE
        D -> SleepStage.DEEP
        R -> SleepStage.REM
        else -> SleepStage.LIGHT
    }

    private fun window(v: DoubleArray, i: Int, half: Int): List<Double> =
        (maxOf(0, i - half)..minOf(v.size - 1, i + half)).map { v[it] }

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }
}
