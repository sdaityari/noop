package com.noop.ouraviews.heartrate

import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.RestingHr
import com.noop.analytics.oura.RestingHrInput
import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.TsRange
import com.noop.data.SleepSession
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.OuraSeries
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * OuraHeartRateMapper.kt — pure shaping of already-read HR rows. Nothing is smoothed or interpolated.
 */

/** Resting HR of one calendar day of the trend, from [com.noop.ouraviews.today.OuraTodayMapper.restingFor]. */
data class RestingDay(val label: String, val bpm: Double?)

data class OuraHeartRateInputs(
    val day: OuraDay,
    val nav: DayNavUi,
    val dayHr: List<HrPoint>,
    /** The ring's per-window motion for the day; empty when none was banked. */
    val motion: List<MotionWindow> = emptyList(),
    val sleepRanges: List<TsRange>,
    val night: SleepSession?,
    val nightHr: List<HrPoint>,
    val range: RestingRange,
    /** Oldest first, one entry per calendar day, ending on the selected day. */
    val restingDays: List<RestingDay>,
)

object OuraHeartRateMapper {

    const val BUCKET_SEC: Long = 300L

    fun build(i: OuraHeartRateInputs): OuraHeartRateUiState {
        val night = night(i)
        val day = dayCurve(i, night?.restingBpm)
        val resting = trend(i)
        val last = plausible(i.dayHr).maxByOrNull { it.ts }?.let {
            val age = if (i.day.isToday) ((i.day.nowSec - it.ts) / 60L).coerceAtLeast(0L).toInt() else null
            LastReadingUi(it.bpm, age, it.ts)
        }
        val hasAny = day != null || night != null || resting.nightsWithValue > 0
        return OuraHeartRateUiState(
            status = if (hasAny) OuraScreenStatus.READY else OuraScreenStatus.NO_DATA,
            nav = i.nav,
            last = last,
            day = day,
            night = night,
            resting = resting,
        )
    }

    /** A live beat is shown only for today, on a connected and worn ring, inside the plausible range. */
    fun liveBpm(isToday: Boolean, connected: Boolean, worn: Boolean, bpm: Int?): Int? =
        bpm?.takeIf { isToday && connected && worn && isPlausible(it) }

    private fun isPlausible(bpm: Int) =
        bpm in ScoringConfig.Hr.plausibleMinBpm..ScoringConfig.Hr.plausibleMaxBpm

    private fun plausible(hr: List<HrPoint>) = hr.filter { isPlausible(it.bpm) }

    private fun buckets(hr: List<HrPoint>, origin: Long): List<SeriesPoint> =
        OuraSeries.bucketMedians(plausible(hr).map { it.ts to it.bpm }, origin, BUCKET_SEC)

    private fun dayCurve(i: OuraHeartRateInputs, restingBpm: Int?): DayHrUi? {
        val inDay = i.dayHr.filter { it.ts >= i.day.startTs && it.ts < i.day.endTs }
        val points = buckets(inDay, i.day.startTs)
        if (points.isEmpty()) return null
        val values = points.mapNotNull { it.y }
        val elapsedEnd = minOf(i.day.endTs, maxOf(i.day.asOfTs, i.day.startTs + 1))
        val total = ceil((elapsedEnd - i.day.startTs).toDouble() / BUCKET_SEC).toInt().coerceAtLeast(1)
        val shaded = i.sleepRanges
            .filter { it.startTs < i.day.endTs && it.endTs > i.day.startTs }
            .map { maxOf(it.startTs, i.day.startTs)..minOf(it.endTs, i.day.endTs) }
        return DayHrUi(
            chart = SeriesChartModel(
                points = points,
                xStart = i.day.startTs,
                xEnd = i.day.endTs,
                maxStep = BUCKET_SEC,
                shaded = shaded,
                trendLines = OuraHeartRateTrendLines.forDay(
                    points = points,
                    bucketSec = BUCKET_SEC,
                    sleepRanges = shaded,
                    motion = i.motion,
                    restingBpm = restingBpm,
                    dayStart = i.day.startTs,
                    dayEnd = i.day.endTs,
                ),
            ),
            minBpm = values.min().roundToInt(),
            avgBpm = values.average().roundToInt(),
            maxBpm = values.max().roundToInt(),
            coveragePercent = (points.size * 100.0 / total).roundToInt().coerceIn(0, 100),
        )
    }

    private fun night(i: OuraHeartRateInputs): NightHrUi? {
        val n = i.night ?: return null
        val start = n.effectiveStartTs
        val points = buckets(i.nightHr.filter { it.ts >= start && it.ts < n.endTs }, start)
        if (points.isEmpty()) return null
        val r = RestingHr.compute(RestingHrInput(start, n.endTs, i.nightHr))
        return NightHrUi(
            chart = SeriesChartModel(
                points = points,
                xStart = start,
                xEnd = n.endTs,
                maxStep = BUCKET_SEC,
                markerX = r.lowestHrTs,
            ),
            startTs = start,
            endTs = n.endTs,
            lowestBpm = r.lowestHr?.roundToInt(),
            lowestTs = r.lowestHrTs,
            restingBpm = r.restingHr?.roundToInt(),
            coveragePercent = (r.coverage * 100.0).roundToInt(),
        )
    }

    private fun trend(i: OuraHeartRateInputs): RestingTrendUi {
        val values = i.restingDays.map { it.bpm }
        return RestingTrendUi(
            range = i.range,
            chart = SeriesChartModel(
                points = i.restingDays.mapIndexed { index, d -> SeriesPoint(index.toLong(), d.bpm) },
                xStart = 0L,
                xEnd = (i.restingDays.size - 1).coerceAtLeast(1).toLong(),
                trendLines = OuraHeartRateTrendLines.forTrend(values, i.range),
            ),
            dayLabels = i.restingDays.map { it.label },
            nightsWithValue = values.count { it != null },
            averageBpm = values.filterNotNull().takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
        )
    }
}
