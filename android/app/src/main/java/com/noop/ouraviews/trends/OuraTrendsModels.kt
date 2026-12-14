package com.noop.ouraviews.trends

import androidx.compose.runtime.Immutable
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraTrendsModels.kt — the plain data behind the Oura Trends and Insights screens. One local day per
 * [TrendDay], oldest first. Every value is an on-device estimate computed from the ring's data by the
 * same functions the Today, Sleep, Readiness and Temperature screens use; a null is "the ring supplied
 * nothing for that day", never zero.
 */

/** The charts the metric picker can offer. [SPO2_CANDIDATE] is offered only while the Settings toggle is on. */
enum class TrendMetric { SLEEP_SCORE, READINESS, RESTING_HR, TEMP_DEVIATION, TIME_ASLEEP, SPO2_CANDIDATE, HEART_RATE, BATTERY }

/**
 * True for the metrics the ring reports through the day, so a 24-hour view has a line to draw. The rest
 * are nightly: one value per day, so [TrendRange.DAY] shows only the latest night.
 */
val TrendMetric.isIntraday: Boolean get() = this == TrendMetric.HEART_RATE || this == TrendMetric.BATTERY

/** The range picker. [DAY] is the last 24 hours. */
enum class TrendRange(val days: Int) { DAY(1), WEEK(7), MONTH(30), QUARTER(90) }

/** One local day, keyed by the day the night ended on. Temperature is a deviation in degrees C. */
@Immutable
data class TrendDay(
    val key: String,
    val startTs: Long,
    val sleepScore: Double? = null,
    val readiness: Double? = null,
    val restingHr: Double? = null,
    val tempDevC: Double? = null,
    val timeAsleepMin: Double? = null,
    val spo2Pct: Double? = null,
) {
    fun value(metric: TrendMetric): Double? = when (metric) {
        TrendMetric.SLEEP_SCORE -> sleepScore
        TrendMetric.READINESS -> readiness
        TrendMetric.RESTING_HR -> restingHr
        TrendMetric.TEMP_DEVIATION -> tempDevC
        TrendMetric.TIME_ASLEEP -> timeAsleepMin
        TrendMetric.SPO2_CANDIDATE -> spo2Pct
        // Read from timestamped samples, not per-day values (see OuraTrendsMapper.buildIntraday).
        TrendMetric.HEART_RATE, TrendMetric.BATTERY -> null
    }

    /** True when the ring gave this day nothing at all for the metrics shown by default. */
    val isEmpty: Boolean
        get() = sleepScore == null && readiness == null && restingHr == null &&
            tempDevC == null && timeAsleepMin == null
}

/** Exactly [TrendRange.QUARTER] days, oldest first, ending on the selected day. */
@Immutable
data class OuraTrendSeries(val days: List<TrendDay>)

/** How a shared load of the series ended. */
sealed interface OuraTrendLoad {
    data object Loading : OuraTrendLoad
    data object Failed : OuraTrendLoad
    data class Ready(val series: OuraTrendSeries) : OuraTrendLoad
}

/** The chart for one metric over one range. [latest] and [average] are null when no day has a value. */
@Immutable
data class TrendChartUi(
    val chart: SeriesChartModel,
    val dayLabels: List<String>,
    val daysWithValue: Int,
    val requestedDays: Int,
    val latest: Double?,
    val latestLabel: String?,
    val average: Double?,
    /** Set for the intraday metrics: x is a unix second, [latestTs] is when the latest reading was taken. */
    val timeAxis: Boolean = false,
    val latestTs: Long? = null,
)

@Immutable
data class OuraTrendsUiState(
    val status: OuraScreenStatus,
    val metric: TrendMetric = TrendMetric.SLEEP_SCORE,
    val range: TrendRange = TrendRange.MONTH,
    val metrics: List<TrendMetric> = emptyList(),
    val chart: TrendChartUi? = null,
    /** A nightly metric on the 24-hour range: only the latest night is shown, with a note. */
    val needsLongerRange: Boolean = false,
) {
    companion object {
        val Loading = OuraTrendsUiState(OuraScreenStatus.LOADING)
        val Error = OuraTrendsUiState(OuraScreenStatus.ERROR)
    }
}
