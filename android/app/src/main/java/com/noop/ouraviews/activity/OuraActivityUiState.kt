package com.noop.ouraviews.activity

import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.InactivityBlock
import com.noop.analytics.oura.TsRange
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.RingChipUi
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraActivityUiState.kt — the immutable state of the Oura activity screen. Steps are an estimate: the ring
 * does not transmit step totals.
 */

/** The selected day's estimates. [effort] is the stored HR-based Effort, 0-100, the same number Today shows. */
@Immutable
data class ActivityDayUi(
    val effort: Int?,
    val hasSignals: Boolean,
    val activeMinutes: Int,
    val motionMinutes: Int,
    val longestStillMin: Int?,
    /** On its own scale, not comparable with Effort. Null when resting or max HR is missing. */
    val hrLoad: Int?,
    val loadNote: String,
    val zoneMinutes: List<Int>,
    val coveragePercent: Int,
    val activeKcal: Int?,
    /** Estimated steps and their running total through the day. Null when the day has no MET data. */
    val steps: Int? = null,
    val stepsChart: SeriesChartModel? = null,
)

/** The day strip: still / unknown gaps and sleep, positioned between [startTs] and [endTs]. */
@Immutable
data class InactivityUi(
    val startTs: Long,
    val endTs: Long,
    val blocks: List<InactivityBlock>,
    val sleep: List<TsRange>,
)

/** Hour-by-hour motion minutes and HR coverage percent; an hour with nothing recorded is a gap. */
@Immutable
data class HourlyUi(val motion: SeriesChartModel, val coverage: SeriesChartModel)

/** Seven days of estimates (x = index into [dayLabels]). */
@Immutable
data class ActivityTrendUi(
    val activeMinutes: SeriesChartModel,
    val hrLoad: SeriesChartModel,
    val dayLabels: List<String>,
)

@Immutable
data class OuraActivityUiState(
    val status: OuraScreenStatus,
    val nav: DayNavUi = DayNavUi(),
    val ring: RingChipUi = RingChipUi(),
    val day: ActivityDayUi? = null,
    val inactivity: InactivityUi? = null,
    val hourly: HourlyUi? = null,
    val trend: ActivityTrendUi? = null,
) {
    companion object {
        val Loading = OuraActivityUiState(OuraScreenStatus.LOADING)
    }
}
