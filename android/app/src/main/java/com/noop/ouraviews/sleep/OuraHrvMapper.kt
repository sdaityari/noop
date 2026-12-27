package com.noop.ouraviews.sleep

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/*
 * OuraHrvMapper.kt — turns the ring's own 0x5D HRV buckets (stored as `OURA_HRV` events by
 * OuraStreamMapping) into one summary per night for the Sleep screen. Pure: no repository, no clock.
 *
 * The value is the ring's average RMSSD per 5-minute bucket while it believes you are asleep. It is NOT an
 * Oura score, is NOT derived from NOOP's own R-R handling (Oura R-R stays withheld from scoring), and is
 * NOT an input to Readiness (est.). The UI labels it as ring-reported.
 */

/** One stored 5-minute bucket. [ts] is the bucket START (unix seconds). */
@Immutable
data class HrvBucket(val ts: Long, val rmssdMs: Int, val hrBpm: Int)

/** One night's ring-reported HRV. [dayKey] is the wake day. */
@Immutable
data class OuraHrvNight(
    val dayKey: String,
    val startTs: Long,
    val endTs: Long,
    val avgRmssdMs: Int,
    val minRmssdMs: Int,
    val maxRmssdMs: Int,
    val avgHrBpm: Int,
    val buckets: List<HrvBucket>,
    /** True when computed on the phone from beat intervals ([OuraRrHrv]) rather than sent by the ring. */
    val computed: Boolean = false,
) {
    val count: Int get() = buckets.size
}

object OuraHrvMapper {
    /** Width of one ring HRV bucket. */
    const val BUCKET_SEC = 300L

    /** A gap longer than this between buckets starts a new sleep run (a nap, or a stray daytime bucket). */
    const val MAX_GAP_SEC = 3_600L

    /** Fewer buckets than this (15 minutes) is not a night, so no average is shown. */
    const val MIN_BUCKETS = 3

    /** Timestamps are shifted by this much before taking the day, so an evening bucket belongs to the next wake day. */
    private const val WAKE_DAY_SHIFT_SEC = 6 * 3_600L

    /** Parse one `OURA_HRV` event payload. Null when a field is missing or implausible (never guessed). */
    fun parse(ts: Long, payloadJson: String): HrvBucket? {
        val o = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        val rmssd = o.optInt("rmssd_ms", -1)
        val hr = o.optInt("hr_bpm", -1)
        if (rmssd <= 0 || hr <= 0) return null
        return HrvBucket(ts, rmssd, hr)
    }

    /** One summary per wake day, newest first. Nights with fewer than [MIN_BUCKETS] in their main run are dropped. */
    fun nights(buckets: List<HrvBucket>, dayKeyOf: (Long) -> String): List<OuraHrvNight> =
        buckets.distinctBy { it.ts }
            .groupBy { dayKeyOf(it.ts + WAKE_DAY_SHIFT_SEC) }
            .mapNotNull { (day, rows) -> summarise(day, mainRun(rows.sortedBy { it.ts })) }
            .sortedByDescending { it.dayKey }

    /** The night for [dayKey], or null. */
    fun forDay(nights: List<OuraHrvNight>, dayKey: String): OuraHrvNight? = nights.firstOrNull { it.dayKey == dayKey }

    /**
     * [night] cut down to the buckets that overlap [startTs, endTs), so HRV never runs past the sleep shown
     * beside it. Average and range are recomputed; null when too few buckets remain.
     */
    fun clip(night: OuraHrvNight, startTs: Long, endTs: Long): OuraHrvNight? =
        summarise(night.dayKey, night.buckets.filter { it.ts + BUCKET_SEC > startTs && it.ts < endTs })
            ?.copy(computed = night.computed)

    /** The longest run of buckets with no gap above [MAX_GAP_SEC]; the later run wins a tie. [sorted] ascending. */
    internal fun mainRun(sorted: List<HrvBucket>): List<HrvBucket> {
        if (sorted.isEmpty()) return sorted
        val runs = ArrayList<MutableList<HrvBucket>>()
        var cur = mutableListOf(sorted.first())
        for (i in 1 until sorted.size) {
            val gap = sorted[i].ts - (sorted[i - 1].ts + BUCKET_SEC)
            if (gap > MAX_GAP_SEC) { runs.add(cur); cur = mutableListOf() }
            cur.add(sorted[i])
        }
        runs.add(cur)
        return runs.maxWithOrNull(compareBy<List<HrvBucket>> { it.size }.thenBy { it.first().ts }) ?: sorted
    }

    private fun summarise(day: String, run: List<HrvBucket>): OuraHrvNight? {
        if (run.size < MIN_BUCKETS) return null
        return OuraHrvNight(
            dayKey = day,
            startTs = run.first().ts,
            endTs = run.last().ts + BUCKET_SEC,
            avgRmssdMs = Math.round(run.map { it.rmssdMs }.average()).toInt(),
            minRmssdMs = run.minOf { it.rmssdMs },
            maxRmssdMs = run.maxOf { it.rmssdMs },
            avgHrBpm = Math.round(run.map { it.hrBpm }.average()).toInt(),
            buckets = run,
        )
    }
}
