package com.noop.ouraviews.sleep

import com.noop.data.RrInterval
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * OuraRrHrv.kt - an estimate of nightly HRV from the ring's banked inter-beat intervals, for rings that
 * send no 0x5D HRV record. Android-only (no Swift twin). Display-only: it is not an input to Readiness
 * (est.), and NOOP's own nightly scoring still withholds Oura R-R (IntelligenceEngine.readRrWindow).
 *
 * RMSSD per 5-minute bucket, inside sleep sessions only. A bucket is dropped rather than guessed when it
 * holds too few beat pairs, or more beat time than the bucket is long (a duplicated record).
 */
object OuraRrHrv {
    private const val MIN_PAIRS = 30
    private const val MAX_BEAT_GAP_SEC = 15L
    private const val MAX_RELATIVE_CHANGE = 0.2
    private const val MAX_COVERAGE = 1.15
    private const val RR_LIMIT = 100_000
    private val PLAUSIBLE_MS = 300..2000

    /** [beats] in emission order (the repository's R-R read order). Buckets are aligned to [startTs]. */
    fun buckets(beats: List<RrInterval>, startTs: Long): List<HrvBucket> {
        val width = OuraHrvMapper.BUCKET_SEC
        return beats.filter { it.ts >= startTs }
            .groupBy { (it.ts - startTs) / width }
            .entries.sortedBy { it.key }
            .mapNotNull { (index, rows) -> bucket(startTs + index * width, rows) }
    }

    private fun bucket(ts: Long, rows: List<RrInterval>): HrvBucket? {
        if (rows.sumOf { it.rrMs.toLong() } / 1000.0 > OuraHrvMapper.BUCKET_SEC * MAX_COVERAGE) return null
        var sum = 0.0
        var pairs = 0
        for (i in 1 until rows.size) {
            val a = rows[i - 1]
            val b = rows[i]
            if (a.rrMs !in PLAUSIBLE_MS || b.rrMs !in PLAUSIBLE_MS) continue
            if (b.ts - a.ts > MAX_BEAT_GAP_SEC) continue
            val d = (b.rrMs - a.rrMs).toDouble()
            if (abs(d) > MAX_RELATIVE_CHANGE * a.rrMs) continue
            sum += d * d
            pairs++
        }
        if (pairs < MIN_PAIRS) return null
        val rmssd = sqrt(sum / pairs).roundToInt()
        val median = rows.map { it.rrMs }.filter { it in PLAUSIBLE_MS }.sorted().let { it[it.size / 2] }
        return if (rmssd > 0) HrvBucket(ts, rmssd, (60_000.0 / median).roundToInt()) else null
    }

    /**
     * One night's HRV: the ring's own from [ringNights] when it sent any, else the estimate from that night's
     * beats. The Sleep screen and the home card both resolve it here, so they cannot differ.
     */
    suspend fun nightFor(
        repo: WhoopRepository,
        deviceId: String,
        night: SleepSession,
        ringNights: List<OuraHrvNight>,
        dayKeyOf: (Long) -> String,
        shownEndTs: Long = night.endTs,
    ): OuraHrvNight? {
        val day = dayKeyOf(night.endTs)
        val hrv = OuraHrvMapper.forDay(ringNights, day)
            ?: OuraHrvMapper.forDay(OuraHrvMapper.nights(read(repo, deviceId, listOf(night)), dayKeyOf), day)
                ?.copy(computed = true)
        return hrv?.let { OuraHrvMapper.clip(it, night.effectiveStartTs, shownEndTs) }
    }

    /** Buckets for each of [sessions]. Reads one night of beats at a time. */
    suspend fun read(repo: WhoopRepository, deviceId: String, sessions: List<SleepSession>): List<HrvBucket> =
        sessions.flatMap { s ->
            val beats = repo.rrIntervalsForDevice(deviceId, s.effectiveStartTs, s.endTs, limit = RR_LIMIT)
            buckets(beats, s.effectiveStartTs)
        }
}
