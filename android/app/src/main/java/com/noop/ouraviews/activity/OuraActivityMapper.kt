package com.noop.ouraviews.activity

import com.noop.analytics.oura.ActivityEstimateResult
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.TsRange
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle
import kotlin.math.roundToInt

/*
 * OuraActivityMapper.kt — shapes ActivityEstimate results. It computes no activity figure of its own
 * except the hour-by-hour view of the same motion and HR rows.
 */

/** One day of the seven-day trend. */
data class ActivityTrendDay(val label: String, val estimate: ActivityEstimateResult)

data class OuraActivityInputs(
    val day: OuraDay,
    val nav: DayNavUi,
    val estimate: ActivityEstimateResult,
    val motion: List<MotionWindow>,
    val hr: List<HrPoint>,
    val sleepRanges: List<TsRange>,
    val effort: Double?,
    val activeKcal: Double?,
    /** Oldest first, ending on the selected day. */
    val trend: List<ActivityTrendDay>,
)

object OuraActivityMapper {

    private const val HOUR_SEC = 3_600L
    private const val STEP_BUCKET_SEC = 900L
    private const val COVERAGE_BUCKET_SEC = 300L

    fun build(i: OuraActivityInputs): OuraActivityUiState {
        val e = i.estimate
        val hasSignals = e.state == OuraScoreState.ESTIMATE
        val trend = trend(i.trend)
        if (!hasSignals && i.effort == null) {
            return OuraActivityUiState(
                status = OuraScreenStatus.NO_DATA, nav = i.nav,
                trend = trend.takeIf { it.activeMinutes.hasValues },
            )
        }
        return OuraActivityUiState(
            status = OuraScreenStatus.READY,
            nav = i.nav,
            day = ActivityDayUi(
                effort = i.effort?.coerceIn(0.0, 100.0)?.roundToInt(),
                hasSignals = hasSignals,
                activeMinutes = e.activeMinutes,
                motionMinutes = e.motionMinutes.roundToInt(),
                longestStillMin = e.longestStillMin?.roundToInt(),
                hrLoad = e.hrLoad?.takeIf { hasSignals && e.hrCoveredMin > 0.0 }?.roundToInt(),
                loadNote = e.loadNote,
                zoneMinutes = e.zoneMinutes.map { it.roundToInt() },
                coveragePercent = (e.hrCoverage * 100.0).roundToInt(),
                activeKcal = i.activeKcal?.roundToInt(),
                steps = e.steps,
                stepsChart = e.steps?.let { cumulativeSteps(i.day, e.stepMinutes) },
            ),
            inactivity = if (hasSignals) {
                InactivityUi(
                    startTs = i.day.startTs,
                    endTs = i.day.endTs,
                    blocks = e.inactivityBlocks,
                    sleep = i.sleepRanges
                        .filter { it.startTs < i.day.endTs && it.endTs > i.day.startTs }
                        .map { TsRange(maxOf(it.startTs, i.day.startTs), minOf(it.endTs, i.day.endTs)) },
                )
            } else {
                null
            },
            hourly = if (hasSignals) hourly(i) else null,
            trend = trend,
        )
    }

    /** Running step total at the end of each quarter hour that has data, starting from 0 at midnight. */
    private fun cumulativeSteps(day: OuraDay, minutes: List<Pair<Long, Double>>): SeriesChartModel {
        var total = 0.0
        val points = ArrayList<SeriesPoint>()
        points.add(SeriesPoint(day.startTs, 0.0))
        minutes.groupBy { (it.first - day.startTs) / STEP_BUCKET_SEC }.toSortedMap().forEach { (bucket, rows) ->
            total += rows.sumOf { it.second }
            val end = minOf(day.startTs + (bucket + 1) * STEP_BUCKET_SEC, rows.last().first + 60)
            points.add(SeriesPoint(end, total.roundToInt().toDouble()))
        }
        return SeriesChartModel(
            points = points,
            xStart = day.startTs,
            xEnd = day.endTs,
            // A cumulative total does not break where the ring was silent: join every point.
            maxStep = day.endTs - day.startTs,
            includeZero = true,
        )
    }

    private fun hourly(i: OuraActivityInputs): HourlyUi {
        val hours = ((i.day.endTs - i.day.startTs) / HOUR_SEC).toInt().coerceAtLeast(1)
        fun asleep(ts: Long) = i.sleepRanges.any { ts >= it.startTs && ts < it.endTs }
        fun hourOf(ts: Long) = ((ts - i.day.startTs) / HOUR_SEC).toInt()
        fun inDay(ts: Long) = ts >= i.day.startTs && ts < i.day.endTs && !asleep(ts)

        val motion = i.motion.filter { inDay(it.ts) }.groupBy { hourOf(it.ts) }
        val covered = i.hr.filter { inDay(it.ts) }
            .groupBy { hourOf(it.ts) }
            .mapValues { (_, rows) -> rows.map { (it.ts - i.day.startTs) / COVERAGE_BUCKET_SEC }.toSet().size }

        fun model(values: List<Double?>) = SeriesChartModel(
            points = values.mapIndexed { h, v -> SeriesPoint(h.toLong(), v) },
            xStart = 0L,
            xEnd = values.size.toLong(),
            style = SeriesStyle.BARS,
        )
        return HourlyUi(
            motion = model((0 until hours).map { h -> motion[h]?.let { w -> w.sumOf { it.motionSeconds } / 60.0 } }),
            coverage = model(
                (0 until hours).map { h -> covered[h]?.let { it * 100.0 * COVERAGE_BUCKET_SEC / HOUR_SEC } },
            ),
        )
    }

    private fun trend(days: List<ActivityTrendDay>): ActivityTrendUi {
        fun model(value: (ActivityEstimateResult) -> Double?) = SeriesChartModel(
            points = days.mapIndexed { index, d ->
                val v = if (d.estimate.state == OuraScoreState.ESTIMATE) value(d.estimate) else null
                SeriesPoint(index.toLong(), v)
            },
            xStart = 0L,
            xEnd = days.size.coerceAtLeast(1).toLong(),
            style = SeriesStyle.BARS,
        )
        return ActivityTrendUi(
            activeMinutes = model { it.activeMinutes.toDouble() },
            // A day with motion but no HR has an unknown load, not a load of zero.
            hrLoad = model { e -> e.hrLoad?.takeIf { e.hrCoveredMin > 0.0 } },
            dayLabels = days.map { it.label },
        )
    }
}
