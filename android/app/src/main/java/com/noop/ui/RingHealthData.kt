package com.noop.ui

import android.util.Log
import com.noop.analytics.AnalyticsEngine
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.RingStress
import com.noop.data.DailyMetric
import com.noop.data.SleepSession
import com.noop.data.OuraStreamMapping
import com.noop.data.WhoopRepository
import com.noop.ouraviews.sleep.OuraHrvMapper
import com.noop.ouraviews.sleep.OuraHrvNight
import com.noop.ouraviews.sleep.OuraSleepInputs
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ouraviews.sleep.OuraSleepStatus
import com.noop.ouraviews.sleep.OuraRrHrv
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.today.OuraTodayRowsReader
import java.util.concurrent.ConcurrentHashMap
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
    private const val SETTLED_SEC = 2 * DAY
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

    /** A moment to score. A [strict] (past) day only counts that day's own night; today takes a fresh newest one. */
    data class StressAsOf(val sec: Long, val dayKey: String, val strict: Boolean)

    /** Figures of one night that are costly to derive and no longer change once it is [SETTLED_SEC] old. */
    private class NightFigure(val value: Double?)
    private val hrvCache = ConcurrentHashMap<String, NightFigure>()
    private val restingCache = ConcurrentHashMap<String, NightFigure>()

    private suspend fun settled(
        cache: ConcurrentHashMap<String, NightFigure>,
        deviceId: String,
        night: SleepSession,
        read: suspend () -> Double?,
    ): Double? {
        val key = "$deviceId|${night.effectiveStartTs}|${night.endTs}"
        cache[key]?.let { return it.value }
        val value = read()
        if (System.currentTimeMillis() / 1000L - night.endTs > SETTLED_SEC) cache[key] = NightFigure(value)
        return value
    }

    /**
     * The stress estimate for right now, or null when fewer than two of HRV / heart rate / sleep are available.
     * The Health tab, home card, details screen and widget all resolve it through [stressFor], so they cannot differ.
     */
    suspend fun stressNow(repo: WhoopRepository, deviceId: String, nowSec: Long, estimateStages: Boolean): RingStress.Result? =
        stressFor(repo, deviceId, listOf(StressAsOf(nowSec, dayKeyOf()(nowSec), strict = false)), estimateStages).single()

    /**
     * One result per entry of [asOfs], in order. A night is the one the Sleep ring picks
     * ([OuraSleepMapper.selectNights]), so time asleep here is the figure shown under Sleep.
     */
    suspend fun stressFor(
        repo: WhoopRepository,
        deviceId: String,
        asOfs: List<StressAsOf>,
        estimateStages: Boolean,
    ): List<RingStress.Result?> {
        if (asOfs.isEmpty()) return emptyList()
        return try {
            val keyOf = dayKeyOf()
            val from = asOfs.minOf { it.sec } - HRV_LOOKBACK_DAYS * DAY
            val to = asOfs.maxOf { it.sec }
            val ringNights = OuraHrvMapper.nights(
                repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_HRV, from, to, limit = HRV_LIMIT)
                    .mapNotNull { OuraHrvMapper.parse(it.ts, it.payloadJSON) },
                keyOf,
            )
            val nights = OuraSleepMapper.selectNights(repo.sleepSessionsForDevice(deviceId, from, to), keyOf)
            asOfs.map { asOf -> scoreAsOf(repo, deviceId, asOf, nights, ringNights, estimateStages) }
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
        allNights: List<SleepSession>,
        ringNights: List<OuraHrvNight>,
        estimateStages: Boolean,
    ): RingStress.Result? {
        val keyOf = dayKeyOf()
        val zone = java.util.TimeZone.getDefault()
        // Newest first, as selectNights returns them.
        val upTo = allNights.filter { it.endTs <= asOf.sec && it.endTs >= asOf.sec - HRV_LOOKBACK_DAYS * DAY }
        val night = if (asOf.strict) {
            upTo.firstOrNull { keyOf(it.endTs) == asOf.dayKey }
        } else {
            upTo.firstOrNull()?.takeIf { asOf.sec - it.endTs <= OuraTodayMapper.STALE_NIGHT_SEC }
        }
        val nightKey = night?.let { keyOf(it.endTs) } ?: asOf.dayKey
        val prior = upTo.filter { keyOf(it.endTs) < nightKey }.take(PRIOR_NIGHTS)

        suspend fun hrv(n: SleepSession): Double? = settled(hrvCache, deviceId, n) {
            OuraRrHrv.nightFor(repo, deviceId, n, ringNights, keyOf)?.avgRmssdMs?.toDouble()
        }
        suspend fun nightHr(n: SleepSession) =
            repo.hrSamplesForDevice(deviceId, n.effectiveStartTs, n.endTs).map { HrPoint(it.ts, it.bpm) }
        suspend fun resting(n: SleepSession): Double? =
            settled(restingCache, deviceId, n) { OuraTodayMapper.restingFor(n, nightHr(n)) }

        val lastHrv = night?.let { hrv(it) }
        val priorHrv = prior.mapNotNull { hrv(it) }
        val restingHr = (listOfNotNull(night) + prior).take(PRIOR_NIGHTS)
            .mapNotNull { resting(it) }.takeIf { it.isNotEmpty() }?.average()

        val sleep = night?.let { n ->
            val rows = OuraTodayRowsReader(repo, zone, { 0 }, { asOf.sec })
            OuraSleepMapper.build(
                OuraSleepInputs(
                    nights = upTo.dropWhile { it.startTs != n.startTs },
                    selectedOffset = 0,
                    hr = nightHr(n),
                    motion = rows.readMotionNight(deviceId, n),
                    skinTempByDay = emptyMap(),
                    utcOffsetSec = zone.getOffset(n.endTs * 1000L) / 1000,
                    dayKeyOf = keyOf,
                    dateLabelOf = { "" },
                    estimateStages = estimateStages,
                ),
            ).takeIf { it.status == OuraSleepStatus.READY }?.summary
        }

        val from = asOf.sec - DAY
        val hr = repo.hrSamplesForDevice(deviceId, from, asOf.sec).map { HrPoint(it.ts, it.bpm) }
        val motion = repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_MOTION, from, asOf.sec, limit = MOTION_LIMIT)
            .mapNotNull { row ->
                val s = runCatching { JSONObject(row.payloadJSON).optInt("motion_seconds", -1) }.getOrDefault(-1)
                if (s < 0) null else MotionWindow(row.ts, s)
            }
        val sleepWindows = repo.sleepSessionsForDevice(deviceId, from - DAY, asOf.sec)
            .map { (it.effectiveStartTs - SLEEP_BUFFER_SEC)..(it.endTs + SLEEP_BUFFER_SEC) }
        val calm = RingStress.calmDaytimeHr(hr, motion, sleepWindows, from, asOf.sec)

        return RingStress.score(
            RingStress.Inputs(
                lastNightHrv = lastHrv,
                priorHrv = priorHrv,
                calmDaytimeHr = calm.median,
                calmEpochs = calm.epochs,
                restingHr = restingHr,
                sleepMinutes = sleep?.totalSleepMin?.toDouble(),
                sleepEfficiencyPct = sleep?.efficiencyPercent?.toDouble(),
            ),
        )?.copy(calm = calm)
    }
}
