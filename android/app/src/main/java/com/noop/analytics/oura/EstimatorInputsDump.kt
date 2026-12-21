package com.noop.analytics.oura

/**
 * A small, local, user-shared JSON snapshot of exactly what the estimated hypnogram saw for one night, so a
 * stage picture that disagrees with an offline reconstruction can be explained from numbers instead of guessed.
 * Aggregates and raw motion rows only: no device id, no serial, no location. Written to the app's private
 * diagnostics folder and only leaves the phone through the "Share raw capture" button. Pure.
 */
object EstimatorInputsDump {
    private const val MAX_MOTION_ROWS = 3000

    fun json(
        startTs: Long,
        endTs: Long,
        hr: List<HrPoint>,
        rawMotion: List<MotionRow>,
        collapsedMotion: List<MotionWindow>,
        stages: String?,
        acm: List<AcmWindow> = emptyList(),
    ): String {
        val n = ((endTs - startTs) / EstimatedHypnogram.EPOCH_SEC).toInt().coerceAtLeast(0)
        val counts = IntArray(n)
        val sums = Array(n) { ArrayList<Int>() }
        for (p in hr) {
            if (p.ts < startTs) continue
            val i = ((p.ts - startTs) / EstimatedHypnogram.EPOCH_SEC).toInt()
            if (i in 0 until n) { counts[i]++; sums[i].add(p.bpm) }
        }
        val med = IntArray(n) { i -> sums[i].sorted().let { if (it.isEmpty()) 0 else it[it.size / 2] } }
        val rawSec = IntArray(n)
        val colSec = IntArray(n)
        for (r in rawMotion) epoch(r.ts, startTs, n)?.let { rawSec[it] += r.seconds }
        for (w in collapsedMotion) epoch(w.ts, startTs, n)?.let { colSec[it] += w.motionSeconds }
        val sb = StringBuilder()
        sb.append("{\"schema\":1,\"startTs\":").append(startTs).append(",\"endTs\":").append(endTs)
        sb.append(",\"epochSec\":").append(EstimatedHypnogram.EPOCH_SEC)
        sb.append(",\"hrSamples\":").append(hr.size)
        sb.append(",\"motionRowsRaw\":").append(rawMotion.size)
        sb.append(",\"motionRowsAfterDedup\":").append(collapsedMotion.size)
        sb.append(",\"hrCountPerEpoch\":").append(counts.joinToString(prefix = "[", postfix = "]"))
        sb.append(",\"hrMedianPerEpoch\":").append(med.joinToString(prefix = "[", postfix = "]"))
        sb.append(",\"motionSecPerEpochRaw\":").append(rawSec.joinToString(prefix = "[", postfix = "]"))
        sb.append(",\"motionSecPerEpochDedup\":").append(colSec.joinToString(prefix = "[", postfix = "]"))
        sb.append(",\"motionRows\":[")
        rawMotion.sortedBy { it.ts }.take(MAX_MOTION_ROWS).forEachIndexed { k, r ->
            if (k > 0) sb.append(',')
            sb.append('[').append(r.ts).append(',').append(r.seconds).append(']')
        }
        sb.append("]")
        if (acm.isNotEmpty()) {
            val peak = IntArray(n)
            for (w in acm) epoch(w.ts, startTs, n)?.let { if (w.activity > peak[it]) peak[it] = w.activity }
            sb.append(",\"acmPeriods\":").append(acm.size)
            sb.append(",\"acmPeakPerEpoch\":").append(peak.joinToString(prefix = "[", postfix = "]"))
        }
        sb.append(",\"stages\":")
        if (stages == null) sb.append("null") else sb.append('"').append(stages).append('"')
        sb.append('}')
        return sb.toString()
    }

    private fun epoch(ts: Long, start: Long, n: Int): Int? {
        if (ts < start) return null
        val i = ((ts - start) / EstimatedHypnogram.EPOCH_SEC).toInt()
        return if (i in 0 until n) i else null
    }

    /** One letter per epoch (W/L/D/R) for [segments], for the dump. */
    fun stageLetters(segments: List<SleepSegment>): String {
        val sb = StringBuilder()
        for (s in segments) {
            val c = when (s.stage) {
                SleepStage.WAKE -> 'W'; SleepStage.LIGHT -> 'L'; SleepStage.DEEP -> 'D'; SleepStage.REM -> 'R'
            }
            repeat(((s.endTs - s.startTs) / EstimatedHypnogram.EPOCH_SEC).toInt().coerceAtLeast(1)) { sb.append(c) }
        }
        return sb.toString()
    }
}
