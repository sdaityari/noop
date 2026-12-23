package com.noop.ouraviews.home

import com.noop.ouraviews.trends.OuraTrendLoad
import com.noop.ouraviews.trends.TrendDay
import kotlin.math.roundToInt

/*
 * OuraHomeMapper.kt — shapes already-read rows into [OuraHomeUiState]. Pure: no clock, no repository, no
 * Android. The per-day series is the Trends screen's own (OuraTrendsLoader), so a point here and the same
 * point on Trends cannot disagree. A missing day or bucket stays a gap; nothing is interpolated.
 */

/** Everything the ViewModel reads beyond the shared per-day series, taken in one pass. */
class HomeExtras(
    val nowSec: Long,
    /** Local day key of "today", the same key the per-day series uses. */
    val todayKey: String,
    /** Heart rate of the last 24 hours as (unix second, bpm). */
    val hr24: List<Pair<Long, Int>>,
    /** Ring battery readings of the last 30 days as (unix second, percent). */
    val battery: List<Pair<Long, Int>>,
    /** NOOP's stored daily calorie estimate by local day key. */
    val kcalByDay: Map<String, Double>,
    /** Stored nightly mean skin temperature (degrees C) by local day key. */
    val skinTempByDay: Map<String, Double>,
    val lastHr: Pair<Long, Int>?,
    val hrv: HomeHrvUi? = null,
)

sealed interface HomeExtrasLoad {
    data object Loading : HomeExtrasLoad
    data object Failed : HomeExtrasLoad
    data class Ready(val extras: HomeExtras) : HomeExtrasLoad
}

class OuraHomeInputs(
    val range: HomeRange,
    /** The Settings toggle for the Blood Oxygen candidate. */
    val spo2On: Boolean,
    val liveBpm: Int?,
    val series: OuraTrendLoad,
    val extras: HomeExtrasLoad,
)

object OuraHomeMapper {

    fun build(i: OuraHomeInputs): OuraHomeUiState {
        val days = (i.series as? OuraTrendLoad.Ready)?.series?.days
        val extras = (i.extras as? HomeExtrasLoad.Ready)?.extras
        return OuraHomeUiState(
            range = i.range,
            liveBpm = i.liveBpm,
            lastBpm = extras?.lastHr?.second,
            lastBpmTs = extras?.lastHr?.first,
            spo2 = spo2Tile(i, days),
            kcalToday = extras?.kcalByDay?.get(extras.todayKey)?.roundToInt(),
            skinTempAbsC = extras?.skinTempByDay?.maxByOrNull { it.key }?.value,
            restingHr = days?.lastOrNull { it.restingHr != null }?.let {
                HomeRestingUi(it.restingHr!!.roundToInt(), it.startTs)
            },
            hrv = extras?.hrv,
            trends = HomeTrendMetric.entries.map { trend(it, i, days, extras) },
        )
    }

    private fun spo2Tile(i: OuraHomeInputs, days: List<TrendDay>?): HomeSpo2Ui {
        if (!i.spo2On) return HomeSpo2Ui(HomeSpo2Availability.OFF)
        if (days == null) {
            return if (i.series == OuraTrendLoad.Failed) HomeSpo2Ui(HomeSpo2Availability.NO_DATA) else HomeSpo2Ui()
        }
        val night = days.lastOrNull { it.spo2Pct != null }
            ?: return HomeSpo2Ui(HomeSpo2Availability.NO_DATA)
        return HomeSpo2Ui(HomeSpo2Availability.AVAILABLE, night.spo2Pct!!.roundToInt(), night.startTs)
    }

    // MARK: - Trends

    private fun trend(metric: HomeTrendMetric, i: OuraHomeInputs, days: List<TrendDay>?, extras: HomeExtras?): HomeTrendUi {
        if (metric == HomeTrendMetric.SPO2 && !i.spo2On) return HomeTrendUi(metric, HomeTrendStatus.OFF_IN_SETTINGS)
        return when {
            metric == HomeTrendMetric.BATTERY -> intraday(metric, i, extras, extras?.battery, i.range.bucketSec)
            metric == HomeTrendMetric.HEART_RATE && i.range == HomeRange.H24 ->
                intraday(metric, i, extras, extras?.hr24, HomeSeries.HR_BUCKET_SEC)
            else -> perDay(metric, i, days, extras)
        }
    }

    private fun waiting(metric: HomeTrendMetric, failed: Boolean) =
        HomeTrendUi(metric, if (failed) HomeTrendStatus.FAILED else HomeTrendStatus.LOADING)

    private fun intraday(
        metric: HomeTrendMetric,
        i: OuraHomeInputs,
        extras: HomeExtras?,
        samples: List<Pair<Long, Int>>?,
        bucketSec: Long,
    ): HomeTrendUi {
        if (extras == null || samples == null) return waiting(metric, i.extras == HomeExtrasLoad.Failed)
        val chart = HomeSeries.intraday(samples, extras.nowSec, i.range, bucketSec)
        val values = chart.points.mapNotNull { it.y }
        if (values.isEmpty()) return HomeTrendUi(metric, HomeTrendStatus.NO_DATA, chart)
        return HomeTrendUi(
            metric = metric,
            status = HomeTrendStatus.READY,
            chart = chart,
            latest = values.last(),
            average = values.average(),
        )
    }

    private fun perDay(metric: HomeTrendMetric, i: OuraHomeInputs, days: List<TrendDay>?, extras: HomeExtras?): HomeTrendUi {
        val needsExtras = metric == HomeTrendMetric.CALORIES
        if (days == null) return waiting(metric, i.series == OuraTrendLoad.Failed)
        if (needsExtras && extras == null) return waiting(metric, i.extras == HomeExtrasLoad.Failed)
        val resting = metric == HomeTrendMetric.HEART_RATE
        if (i.range.dailyDays <= 0) {
            val newest = values(metric, days, extras).lastOrNull { it != null }
            return HomeTrendUi(metric, HomeTrendStatus.NEEDS_LONGER_RANGE, showsResting = resting, latest = newest)
        }
        val window = HomeRangeFilter.dailyIn(days, i.range)
        val vals = values(metric, window, extras)
        val present = vals.filterNotNull()
        val bars = i.range == HomeRange.D7 || metric == HomeTrendMetric.CALORIES || metric == HomeTrendMetric.TEMP_DEVIATION
        val chart = HomeSeries.daily(vals, bars, includeZero = metric == HomeTrendMetric.TEMP_DEVIATION)
        return HomeTrendUi(
            metric = metric,
            status = if (present.isEmpty()) HomeTrendStatus.NO_DATA else HomeTrendStatus.READY,
            chart = chart,
            showsResting = resting,
            latest = present.lastOrNull(),
            average = if (present.isEmpty()) null else present.average(),
            daysWithValue = present.size,
            requestedDays = i.range.dailyDays,
            dayStartTs = window.map { it.startTs },
        )
    }

    private fun values(metric: HomeTrendMetric, days: List<TrendDay>, extras: HomeExtras?): List<Double?> = when (metric) {
        HomeTrendMetric.HEART_RATE -> days.map { it.restingHr }
        HomeTrendMetric.SPO2 -> days.map { it.spo2Pct }
        HomeTrendMetric.CALORIES -> days.map { extras?.kcalByDay?.get(it.key) }
        HomeTrendMetric.TEMP_DEVIATION -> days.map { it.tempDevC }
        HomeTrendMetric.SLEEP -> days.map { it.sleepScore }
        HomeTrendMetric.BATTERY -> emptyList()
    }
}
