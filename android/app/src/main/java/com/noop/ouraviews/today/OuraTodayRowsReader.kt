package com.noop.ouraviews.today

import com.noop.ouraviews.sleep.readSleepAcm
import com.noop.analytics.oura.AcmWindow
import com.noop.analytics.AnalyticsEngine
import com.noop.analytics.oura.DailyLoad
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionDedup
import com.noop.analytics.oura.MotionRow
import com.noop.analytics.oura.MetMinute
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.TsRange
import com.noop.ouraviews.common.metMinute
import com.noop.data.BatterySample
import com.noop.data.OuraStreamMapping
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import com.noop.ouraviews.sleep.OuraSleepMapper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

/*
 * OuraTodayRowsReader.kt — the database reads behind the Oura Today state, shared by the Today screen and the
 * AI Coach. Android-only (no Swift twin), like the rest of ouraviews.
 *
 * It was the private `load` of [OuraTodayViewModel], moved here unchanged so the Coach is handed the numbers
 * Today shows from ONE read path instead of a second copy that could drift. Existing queries only: no new
 * table, no migration, no BLE command, no network.
 */

/** Everything read from the database for one render, before the live ring signals are laid over it. */
internal class OuraTodayRows(
    val nights: List<SleepSession>,
    val latestNightHr: List<HrPoint>,
    val latestNightMotion: List<MotionWindow>?,
    val priorResting: List<Double?>,
    val skinTempByDay: Map<String, Double>,
    val dailyLoad: List<DailyLoad>,
    val activityToday: com.noop.analytics.oura.ActivityEstimateResult?,
    val strainToday: Double?,
    val utcOffsetSec: Int,
    val nowSec: Long,
    val dateLabel: String,
    val lastDataTs: Long?,
    val bankedBattery: BatterySample?,
    val latestNightAcm: List<AcmWindow>?,
    val estimatedSleepMin: Map<Long, Double>,
)

/** Stored daily values the Oura screens read from the ring's own id and its computed sibling. */
internal class OuraTodayDayMetrics(val skinTempByDay: Map<String, Double>, val strainByDay: Map<String, Double>)

internal class OuraTodayRowsReader(
    private val repo: WhoopRepository,
    private val zone: TimeZone,
    private val maxHrBpm: () -> Int,
    private val nowSec: () -> Long,
) {

    val dayKeyOf: (Long) -> String =
        { ts -> AnalyticsEngine.dayString(ts, zone.getOffset(ts * 1000L) / 1000L) }

    /** Throws on a failed read; the caller decides whether that keeps the previous render or skips a block. */
    suspend fun load(deviceId: String): OuraTodayRows {
        val now = nowSec()
        val todayStart = OuraTodayMapper.localDayStart(now, zone)
        val from = now - LOOKBACK_DAYS * SEC_PER_DAY

        val sessions = repo.sleepSessionsForDevice(deviceId, from, now, limit = SESSION_LIMIT)
        val nights = OuraSleepMapper.selectNights(sessions, dayKeyOf).take(NIGHTS_NEEDED)
        val latest = nights.firstOrNull()

        val latestHr = latest?.let { readHr(deviceId, it.effectiveStartTs, it.endTs) }.orEmpty()
        val latestMotion = latest?.let { readMotionNight(deviceId, it) }
        val latestAcm = latest?.let { readSleepAcm(repo, deviceId, it) }

        // Resting HR per night, one night at a time so no more than one night of raw HR is ever held.
        val restingByDay = HashMap<String, Double>()
        val estimatedSleepMin = HashMap<Long, Double>()
        val priorResting = nights.drop(1).take(PRIOR_NIGHTS).reversed().map { n ->
            val hr = readHr(deviceId, n.effectiveStartTs, n.endTs)
            if (OuraTodayMapper.totalSleepMin(n) == null) {
                OuraTodayMapper.estimatedTotalSleepMin(n, hr, readMotionNight(deviceId, n), readSleepAcm(repo, deviceId, n))
                    ?.let { estimatedSleepMin[n.effectiveStartTs] = it }
            }
            val rest = OuraTodayMapper.restingFor(n, hr)
            if (rest != null) restingByDay[dayKeyOf(n.endTs)] = rest
            rest
        }
        val latestResting = latest?.let { OuraTodayMapper.restingFor(it, latestHr) }
        if (latest != null && latestResting != null) restingByDay[dayKeyOf(latest.endTs)] = latestResting
        val fallbackResting = latestResting ?: priorResting.lastOrNull { it != null }

        val metrics = readDailyMetrics(deviceId, from, now)
        val maxHr = maxHrBpm().toDouble()
        val sleepRanges = nights.map { TsRange(it.effectiveStartTs, it.endTs) }

        val dailyLoad = (LOAD_DAYS downTo 1).map { back ->
            val start = OuraTodayMapper.addDays(todayStart, -back, zone)
            val end = OuraTodayMapper.addDays(start, 1, zone)
            val day = dayKeyOf(start)
            val est = OuraTodayMapper.activityFor(
                dayStartTs = start,
                dayEndTs = end,
                sleepRanges = overlapping(sleepRanges, start, end),
                motion = readMotionWindows(deviceId, start, end),
                hr = readHr(deviceId, start, end),
                restingHrBpm = restingByDay[day] ?: fallbackResting,
                maxHrBpm = maxHr,
                met = readMetMinutes(deviceId, start, end),
            )
            DailyLoad(day, est.hrLoad)
        }

        val todayHr = readHr(deviceId, todayStart, now)
        val activityToday = OuraTodayMapper.activityFor(
            dayStartTs = todayStart,
            dayEndTs = now,
            sleepRanges = overlapping(sleepRanges, todayStart, now),
            motion = readMotionWindows(deviceId, todayStart, now),
            hr = todayHr,
            restingHrBpm = fallbackResting,
            maxHrBpm = maxHr,
            met = readMetMinutes(deviceId, todayStart, now),
        )

        return OuraTodayRows(
            nights = nights,
            latestNightHr = latestHr,
            latestNightMotion = latestMotion,
            latestNightAcm = latestAcm,
            estimatedSleepMin = estimatedSleepMin,
            priorResting = priorResting,
            skinTempByDay = metrics.skinTempByDay,
            dailyLoad = dailyLoad,
            activityToday = activityToday,
            strainToday = metrics.strainByDay[dayKeyOf(now)]
                ?: OuraTodayMapper.effortFrom(todayHr, maxHr, fallbackResting),
            utcOffsetSec = zone.getOffset(now * 1000L) / 1000,
            nowSec = now,
            dateLabel = SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).apply { timeZone = zone }
                .format(Date(now * 1000L)),
            lastDataTs = repo.latestHrSampleTs(deviceId),
            bankedBattery = repo.latestBattery(deviceId),
        )
    }

    private fun overlapping(ranges: List<TsRange>, start: Long, end: Long): List<TsRange> =
        ranges.filter { it.startTs < end && it.endTs > start }

    suspend fun readHr(deviceId: String, from: Long, to: Long): List<HrPoint> =
        repo.hrSamplesForDevice(deviceId, from, to, limit = HR_LIMIT).map { HrPoint(it.ts, it.bpm) }

    suspend fun readMotionWindows(deviceId: String, from: Long, to: Long): List<MotionWindow> =
        repo.events(deviceId, from, to)
            .asSequence()
            .filter { it.kind == OuraStreamMapping.EVENT_MOTION }
            .mapNotNull { row ->
                val seconds = runCatching { JSONObject(row.payloadJSON).optInt("motion_seconds", -1) }.getOrDefault(-1)
                if (seconds < 0) null else MotionRow(row.ts, seconds, row.payloadJSON)
            }
            .toList()
            .let { MotionDedup.toWindows(MotionDedup.collapse(it)) }

    suspend fun readMetMinutes(deviceId: String, from: Long, to: Long): List<MetMinute> =
        repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_MET, from, to)
            .mapNotNull { metMinute(it.ts, it.payloadJSON) }

    /** Null (unavailable) when no window exists, so an empty read is not scored as a perfectly still night. */
    suspend fun readMotionNight(deviceId: String, night: SleepSession): List<MotionWindow>? =
        readMotionWindows(deviceId, night.effectiveStartTs, night.endTs).ifEmpty { null }

    /** Daily metrics for the ring's own id and its computed sibling; the sibling wins where both have a value. */
    suspend fun readDailyMetrics(deviceId: String, from: Long, to: Long): OuraTodayDayMetrics {
        val fromDay = dayKeyOf(from)
        val toDay = dayKeyOf(to)
        val skin = HashMap<String, Double>()
        val strain = HashMap<String, Double>()
        // Includes my-whoop-noop, where the engine banks scores if the ring was not active at launch.
        for (id in listOf(deviceId) + repo.computedSourceIds(deviceId).asReversed()) {
            for (m in repo.dailyMetrics(id, fromDay, toDay)) {
                m.skinTempC?.let { skin[m.day] = it }
                m.strain?.let { strain[m.day] = it }
            }
        }
        return OuraTodayDayMetrics(skin, strain)
    }

    private companion object {
        const val SEC_PER_DAY = 86_400L
        const val LOOKBACK_DAYS = 45L
        const val SESSION_LIMIT = 200
        const val HR_LIMIT = 250_000
        /** Newest night plus the 14 prior nights the baselines can use. */
        const val PRIOR_NIGHTS = 14
        const val NIGHTS_NEEDED = PRIOR_NIGHTS + 1
        /** Completed days of HR-based load behind the activity-balance contributor. */
        const val LOAD_DAYS = 14
    }
}
