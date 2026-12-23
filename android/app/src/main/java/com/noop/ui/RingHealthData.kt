package com.noop.ui

import android.util.Log
import com.noop.analytics.AnalyticsEngine
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.RingStress
import com.noop.data.DailyMetric
import com.noop.data.OuraStreamMapping
import com.noop.data.WhoopRepository
import com.noop.ouraviews.sleep.HrvBucket
import com.noop.ouraviews.sleep.OuraHrvMapper
import com.noop.ouraviews.sleep.OuraRrHrv
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONObject

/**
 * Reads for the ring's Health tab: ring-reported nightly HRV (display only) and the experimental stress
 * estimate. Thin on purpose: all arithmetic lives in [OuraHrvMapper] and [RingStress], which are unit tested.
 * Android only. Never throws; an empty or unreadable store yields an empty map / null.
 */
internal object RingHealthData {
    private const val DAY = 86_400L
    private const val HRV_LOOKBACK_DAYS = 60L
    private const val HRV_LIMIT = 60_000
    private const val MOTION_LIMIT = 20_000
    private const val PRIOR_NIGHTS = 14
    private const val SLEEP_BUFFER_SEC = 1_800L
    private const val COMPUTED_SESSIONS = PRIOR_NIGHTS + 1

    private fun dayKeyOf(): (Long) -> String {
        val tz = java.util.TimeZone.getDefault()
        return { ts -> AnalyticsEngine.dayString(ts, tz.getOffset(ts * 1000L) / 1000L) }
    }

    /** Average RMSSD (ms) of each night, keyed by wake day. The ring's own value wins over the beat-interval estimate. */
    suspend fun hrvByDay(repo: WhoopRepository, deviceId: String, nowSec: Long): Map<String, Double> = runCatching {
        val buckets = repo.eventsByKind(
            deviceId, OuraStreamMapping.EVENT_HRV, nowSec - HRV_LOOKBACK_DAYS * DAY, nowSec, limit = HRV_LIMIT,
        ).mapNotNull { OuraHrvMapper.parse(it.ts, it.payloadJSON) }
        val ring = OuraHrvMapper.nights(buckets, dayKeyOf()).associate { it.dayKey to it.avgRmssdMs.toDouble() }
        val sessions = repo.sleepSessionsForDevice(deviceId, nowSec - HRV_LOOKBACK_DAYS * DAY, nowSec)
            .sortedByDescending { it.endTs }
            .take(COMPUTED_SESSIONS)
        val computed = OuraHrvMapper.nights(OuraRrHrv.read(repo, deviceId, sessions), dayKeyOf())
            .associate { it.dayKey to it.avgRmssdMs.toDouble() }
        computed + ring
    }.getOrDefault(emptyMap())

    /** A moment to score. A [strict] (past) day only counts that day's own night; today takes the newest. */
    data class StressAsOf(val sec: Long, val dayKey: String, val strict: Boolean)

    /**
     * The stress estimate for right now, or null when fewer than two of HRV / heart rate / sleep are available.
     * The Health tab, home card, details screen and widget all resolve it through [stressFor], so they cannot differ.
     */
    suspend fun stressNow(repo: WhoopRepository, deviceId: String, nowSec: Long): RingStress.Result? =
        stressFor(repo, deviceId, listOf(StressAsOf(nowSec, dayKeyOf()(nowSec), strict = false))).single()

    /** One result per entry of [asOfs], in order. Rows shared between days are read once. */
    suspend fun stressFor(repo: WhoopRepository, deviceId: String, asOfs: List<StressAsOf>): List<RingStress.Result?> {
        if (asOfs.isEmpty()) return emptyList()
        return try {
            val keyOf = dayKeyOf()
            val from = asOfs.minOf { it.sec } - HRV_LOOKBACK_DAYS * DAY
            val to = asOfs.maxOf { it.sec }
            val ringNights = OuraHrvMapper.nights(
                repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_HRV, from, to, limit = HRV_LIMIT)
                    .mapNotNull { OuraHrvMapper.parse(it.ts, it.payloadJSON) },
                keyOf,
            ).associate { it.dayKey to it.avgRmssdMs.toDouble() }
            val sessions = repo.sleepSessionsForDevice(deviceId, from, to).sortedByDescending { it.endTs }
            val beats = HashMap<Long, List<HrvBucket>>()
            val days = repo.daysMerged(deviceId)
            asOfs.map { asOf ->
                val low = asOf.sec - HRV_LOOKBACK_DAYS * DAY
                val buckets = sessions.filter { it.endTs in low..asOf.sec }
                    .take(COMPUTED_SESSIONS)
                    .flatMap { s -> beats.getOrPut(s.startTs) { OuraRrHrv.read(repo, deviceId, listOf(s)) } }
                val computed = OuraHrvMapper.nights(buckets, keyOf).associate { it.dayKey to it.avgRmssdMs.toDouble() }
                val ring = ringNights.filterKeys { it >= keyOf(low) && it <= asOf.dayKey }
                scoreAsOf(repo, deviceId, asOf, days.filter { it.day <= asOf.dayKey }, computed + ring)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("RingStress", "stress read failed", e)
            asOfs.map { null }
        }
    }

    private suspend fun scoreAsOf(
        repo: WhoopRepository,
        deviceId: String,
        asOf: StressAsOf,
        days: List<DailyMetric>,
        hrvByDay: Map<String, Double>,
    ): RingStress.Result? {
        val from = asOf.sec - DAY
        val hr = repo.hrSamplesForDevice(deviceId, from, asOf.sec).map { HrPoint(it.ts, it.bpm) }
        val motion = repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_MOTION, from, asOf.sec, limit = MOTION_LIMIT)
            .mapNotNull { row ->
                val s = runCatching { JSONObject(row.payloadJSON).optInt("motion_seconds", -1) }.getOrDefault(-1)
                if (s < 0) null else MotionWindow(row.ts, s)
            }
        val sleepWindows = repo.sleepSessionsForDevice(deviceId, from - DAY, asOf.sec)
            .map { (it.effectiveStartTs - SLEEP_BUFFER_SEC)..(it.endTs + SLEEP_BUFFER_SEC) }
        val (calm, calmEpochs) = RingStress.calmDaytimeHr(hr, motion, sleepWindows, from, asOf.sec)

        val nights = hrvByDay.toSortedMap()
        val lastDay = if (asOf.strict) asOf.dayKey else nights.keys.lastOrNull()
        val prior = if (lastDay == null) emptyList() else nights.headMap(lastDay).values.toList().takeLast(PRIOR_NIGHTS)
        val recent = days.filter { it.restingHr != null }.takeLast(PRIOR_NIGHTS)
        val sleepDay = days.lastOrNull { it.totalSleepMin != null }?.takeIf { !asOf.strict || it.day == asOf.dayKey }
        return RingStress.score(
            RingStress.Inputs(
                lastNightHrv = lastDay?.let { nights[it] },
                priorHrv = prior,
                calmDaytimeHr = calm,
                calmEpochs = calmEpochs,
                restingHr = recent.takeIf { it.isNotEmpty() }?.map { it.restingHr!!.toDouble() }?.average(),
                sleepMinutes = sleepDay?.totalSleepMin,
                sleepEfficiencyPct = sleepDay?.efficiency?.let { if (it <= 1.0) it * 100.0 else it },
            ),
        )
    }
}
