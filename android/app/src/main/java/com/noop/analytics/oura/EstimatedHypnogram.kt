package com.noop.analytics.oura

import kotlin.math.abs

/**
 * EXPERIMENTAL, default-off, NOT validated. An on-phone estimate of a hypnogram for a night where the ring
 * sent a sleep window but no stage records. The v3 thresholds were tuned against ONE night that also had a
 * wrist-worn Garmin's staging (itself an estimate, not polysomnography). Shown only behind a Diagnostics
 * switch and labelled "estimated".
 *
 * Inputs: stored heart-rate samples and 0x47 motion windows inside the ring's own sleep window, in
 * 5-minute epochs. Android-only; no Swift twin by design.
 *
 *  1. Per epoch: median heart rate (gaps carry the previous value) and seconds of motion.
 *  2. WAKE: a lot of motion ([STRONG_MOTION_SEC]), or some motion WITH a heart rate well above the night's
 *     median. Movement with a calm heart is restlessness, not waking. At either end of the window, two
 *     epochs of motion alone are enough.
 *  3. FINAL WAKE: a long wake late in the night with little window left afterwards ends the night
 *     ([Result.wakeTs]); the ring's window can run on through getting up and lying back down.
 *  4. REM: fairly still, heart rate above its 2-hour trend, at least an hour after onset.
 *     DEEP: still, and either early in the night with an unusually steady heart rate, or well below trend.
 *  5. DEEP/REM runs shorter than [MIN_STAGE_EPOCHS] become LIGHT; the epoch after a wake is never REM.
 */
object EstimatedHypnogram {
    const val EPOCH_SEC: Long = 300L
    const val MIN_EPOCHS: Int = 6
    const val MIN_HR_COVERAGE: Double = 0.5

    const val WAKE_MOTION_SEC: Double = 14.0
    const val WAKE_HR_MARGIN_BPM: Double = 10.0
    const val STRONG_MOTION_SEC: Int = 60
    const val MIN_EDGE_WAKE_EPOCHS: Int = 2
    const val FINAL_WAKE_MIN_EPOCHS: Int = 6           // 30 min
    const val FINAL_WAKE_AFTER_ONSET_EPOCHS: Int = 36  // 3 h
    const val FINAL_WAKE_MAX_REMAINDER_EPOCHS: Int = 24 // 2 h
    const val REM_MOTION_SEC: Double = 10.0
    const val REM_DEV_BPM: Double = 1.0
    const val REM_AFTER_ONSET_MIN: Int = 60
    const val STILL_MOTION_SEC: Double = 8.0
    const val DEEP_AFTER_ONSET_MIN: Int = 10
    const val DEEP_EARLY_MIN: Int = 150
    const val DEEP_STEADY_BPM: Double = 1.5
    const val DEEP_EARLY_MAX_DEV_BPM: Double = 3.0
    const val DEEP_DROP_BPM: Double = 3.0
    const val MIN_STAGE_EPOCHS: Int = 2
    private const val TREND_HALF_WIDTH: Int = 12      // +-12 epochs = a 2-hour window

    /** [wakeTs] is where the estimated night ends; earlier than the window end after a final wake. */
    data class Result(val segments: List<SleepSegment>, val hrCoverage: Double, val wakeTs: Long)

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

        val wake = BooleanArray(n) { i ->
            motionSec[i] >= STRONG_MOTION_SEC ||
                (ms[i] >= WAKE_MOTION_SEC && hrS[i] >= night + WAKE_HR_MARGIN_BPM)
        }
        var i = 0
        while (i < n) {
            if (ms[i] < WAKE_MOTION_SEC) { i++; continue }
            var j = i
            while (j < n && ms[j] >= WAKE_MOTION_SEC) j++
            if (j - i >= MIN_EDGE_WAKE_EPOCHS && (i <= 1 || j >= n - 2)) for (k in i until j) wake[k] = true
            i = j
        }
        val onset = (0 until n).firstOrNull { !wake[it] } ?: 0

        var last = n
        i = 0
        while (i < n) {
            if (!wake[i]) { i++; continue }
            var j = i
            while (j < n && wake[j]) j++
            if (j - i >= FINAL_WAKE_MIN_EPOCHS && i - onset >= FINAL_WAKE_AFTER_ONSET_EPOCHS &&
                n - j <= FINAL_WAKE_MAX_REMAINDER_EPOCHS
            ) {
                last = i
                break
            }
            i = j
        }

        // How much the epoch medians jump around their neighbours: low means a steady heart.
        val rough = DoubleArray(n) { k ->
            window(med, k, 2).zipWithNext { x, y -> abs(x - y) }.average()
        }
        val typicalRough = median(rough.toList())

        val epochMin = (EPOCH_SEC / 60).toInt()
        val stage = IntArray(last) { L }
        for (k in 0 until last) {
            if (wake[k]) { stage[k] = W; continue }
            val near = (maxOf(0, k - TREND_HALF_WIDTH)..minOf(last - 1, k + TREND_HALF_WIDTH))
                .filter { !wake[it] }.map { hrS[it] }
            val dev = hrS[k] - if (near.isEmpty()) night else median(near)
            val since = (k - onset) * epochMin
            val steadyEarly = since < DEEP_EARLY_MIN && rough[k] <= DEEP_STEADY_BPM &&
                rough[k] < typicalRough && dev <= DEEP_EARLY_MAX_DEV_BPM
            stage[k] = when {
                since >= REM_AFTER_ONSET_MIN && ms[k] <= REM_MOTION_SEC && dev >= REM_DEV_BPM -> R
                ms[k] <= STILL_MOTION_SEC && since >= DEEP_AFTER_ONSET_MIN &&
                    (steadyEarly || dev <= -DEEP_DROP_BPM) -> D
                else -> L
            }
        }
        var a = 0
        while (a < last) {
            var b = a
            while (b < last && stage[b] == stage[a]) b++
            if ((stage[a] == D || stage[a] == R) && b - a < MIN_STAGE_EPOCHS) for (k in a until b) stage[k] = L
            a = b
        }
        for (k in 1 until last) if (stage[k] == R && stage[k - 1] == W) stage[k] = L

        val wakeTs = if (last == n) endTs else startTs + last * EPOCH_SEC
        val segs = ArrayList<SleepSegment>()
        var runStart = 0
        for (k in 1..last) {
            if (k == last || stage[k] != stage[runStart]) {
                val s = startTs + runStart * EPOCH_SEC
                val e = if (k == last) wakeTs else startTs + k * EPOCH_SEC
                segs.add(SleepSegment(s, e, toStage(stage[runStart])))
                runStart = k
            }
        }
        return Result(segs, coverage, wakeTs)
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
