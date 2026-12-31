package com.noop.ouraviews.common

import com.noop.analytics.oura.AcmWindow
import com.noop.analytics.oura.DailyLoad
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MetMinute
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.TsRange
import com.noop.data.SleepSession
import com.noop.ouraviews.today.OuraTodayInputs
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.today.RingStatusUi

/*
 * OuraAsOf.kt — rebuilds the inputs Today would have read "as of" a given day, so Readiness and Activity
 * score a day the way Today does. This mirrors OuraTodayViewModel.load (lookback, night count, resting-HR
 * fallback, load days); a change there has to be repeated here.
 */

/** Raw ring rows by time range. The app implements it over the repository; tests use lists. */
interface OuraSampleSource {
    /** 0x72 periods inside one night, for the stage estimate. */
    suspend fun acm(night: SleepSession): List<AcmWindow>? = null

    suspend fun hr(from: Long, to: Long): List<HrPoint>
    suspend fun motion(from: Long, to: Long): List<MotionWindow>
    suspend fun met(from: Long, to: Long): List<MetMinute>
}

/** Memoises resting HR per night and the activity inputs behind each day's load, for one screen load. */
class OuraAsOf(
    private val source: OuraSampleSource,
    private val days: OuraDays,
    private val allNights: List<SleepSession>,
    private val skinTempByDay: Map<String, Double>,
    private val maxHrBpm: Double,
    private val estimateStages: Boolean = false,
) {
    private val resting = HashMap<Long, Double?>()
    private val loads = HashMap<Pair<Long, Double?>, Double?>()
    private val estimated = HashMap<Long, Double?>()

    private suspend fun estimatedMinFor(night: SleepSession): Double? {
        if (!estimated.containsKey(night.effectiveStartTs)) {
            val from = night.effectiveStartTs
            estimated[from] = OuraTodayMapper.estimatedTotalSleepMin(
                night, source.hr(from, night.endTs), source.motion(from, night.endTs).ifEmpty { null }, source.acm(night),
            )
        }
        return estimated[night.effectiveStartTs]
    }

    suspend fun restingFor(night: SleepSession): Double? {
        if (!resting.containsKey(night.effectiveStartTs)) {
            resting[night.effectiveStartTs] =
                OuraTodayMapper.restingFor(night, source.hr(night.effectiveStartTs, night.endTs))
        }
        return resting[night.effectiveStartTs]
    }

    /** The newest [NIGHTS] nights that had started by [asOfTs], within Today's lookback. Newest first. */
    fun nightsAsOf(asOfTs: Long): List<SleepSession> {
        val from = asOfTs - LOOKBACK_DAYS * OuraDays.SEC_PER_DAY
        return allNights.filter { it.effectiveStartTs in from..asOfTs && it.endTs <= asOfTs }.take(NIGHTS)
    }

    /** Resting HR per wake day and the fallback used for a day without one, exactly as Today derives them. */
    suspend fun restingContext(nights: List<SleepSession>): Pair<Map<String, Double>, Double?> {
        val byDay = HashMap<String, Double>()
        var lastPrior: Double? = null
        for (n in nights.drop(1).reversed()) {
            val r = restingFor(n) ?: continue
            byDay[days.key(n.endTs)] = r
            lastPrior = r
        }
        val latest = nights.firstOrNull()
        val latestResting = latest?.let { restingFor(it) }
        if (latest != null && latestResting != null) byDay[days.key(latest.endTs)] = latestResting
        return byDay to (latestResting ?: lastPrior)
    }

    suspend fun inputs(day: OuraDay): OuraTodayInputs {
        val nights = nightsAsOf(day.asOfTs)
        val latest = nights.firstOrNull()
        val (restingByDay, fallback) = restingContext(nights)
        val sleepRanges = nights.map { TsRange(it.effectiveStartTs, it.endTs) }

        val dailyLoad = (LOAD_DAYS downTo 1).map { back ->
            val start = OuraTodayMapper.addDays(day.startTs, -back, days.zone)
            val end = OuraTodayMapper.addDays(start, 1, days.zone)
            val key = days.key(start)
            val rest = restingByDay[key] ?: fallback
            val cacheKey = start to rest
            if (!loads.containsKey(cacheKey)) {
                loads[cacheKey] = OuraTodayMapper.activityFor(
                    dayStartTs = start,
                    dayEndTs = end,
                    sleepRanges = sleepRanges.filter { it.startTs < end && it.endTs > start },
                    motion = source.motion(start, end),
                    hr = source.hr(start, end),
                    restingHrBpm = rest,
                    maxHrBpm = maxHrBpm,
                    met = source.met(start, end),
                ).hrLoad
            }
            DailyLoad(key, loads[cacheKey])
        }

        val estimatedSleepMin = HashMap<Long, Double>()
        if (estimateStages) {
            for (n in nights.drop(1)) {
                if (OuraTodayMapper.totalSleepMin(n) != null) continue
                estimatedMinFor(n)?.let { estimatedSleepMin[n.effectiveStartTs] = it }
            }
        }

        return OuraTodayInputs(
            nights = nights,
            latestNightHr = latest?.let { source.hr(it.effectiveStartTs, it.endTs) }.orEmpty(),
            latestNightMotion = latest?.let { source.motion(it.effectiveStartTs, it.endTs).ifEmpty { null } },
            latestNightAcm = latest?.let { source.acm(it) },
            estimatedSleepMin = estimatedSleepMin,
            priorResting = nights.drop(1).reversed().map { restingFor(it) },
            skinTempByDay = skinTempByDay,
            dailyLoad = dailyLoad,
            activityToday = null,
            strainToday = null,
            utcOffsetSec = days.zone.getOffset(day.asOfTs * 1000L) / 1000,
            nowSec = day.asOfTs,
            dayKeyOf = days::key,
            dateLabel = "",
            needsPairing = false,
            ring = RingStatusUi(),
            estimateStages = estimateStages,
        )
    }

    companion object {
        const val LOOKBACK_DAYS = 45L
        /** Newest night plus the 14 prior nights the baselines can use. */
        const val NIGHTS = 15
        const val LOAD_DAYS = 14
    }
}
