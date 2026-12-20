package com.noop.ouraviews.heartrate

import androidx.compose.runtime.Immutable
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.RingChipUi
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraHeartRateUiState.kt — the immutable state of the Oura heart-rate screen.
 */

/** Selectable resting-HR trend ranges. */
enum class RestingRange(val days: Int) { WEEK(7), MONTH(30), QUARTER(90) }

/** The selected day's curve of 5-minute medians (x = unix seconds). */
@Immutable
data class DayHrUi(
    val chart: SeriesChartModel,
    val minBpm: Int,
    val avgBpm: Int,
    val maxBpm: Int,
    val coveragePercent: Int,
)

/** The newest stored reading of the selected day. */
@Immutable
data class LastReadingUi(val bpm: Int, val ageMin: Int?, val ts: Long)

/** The night that woke on the selected day. [lowestBpm] is null when coverage is too thin. */
@Immutable
data class NightHrUi(
    val chart: SeriesChartModel,
    val startTs: Long,
    val endTs: Long,
    val lowestBpm: Int?,
    val lowestTs: Long?,
    val restingBpm: Int?,
    val coveragePercent: Int,
)

/** Resting HR per calendar day (x = index into [dayLabels]); a day without one is a gap. */
@Immutable
data class RestingTrendUi(
    val range: RestingRange,
    val chart: SeriesChartModel,
    val dayLabels: List<String>,
    val nightsWithValue: Int,
    /** Mean of the nights that have a resting HR in [range]; null when there are none. */
    val averageBpm: Int? = null,
)

@Immutable
data class OuraHeartRateUiState(
    val status: OuraScreenStatus,
    val nav: DayNavUi = DayNavUi(),
    val ring: RingChipUi = RingChipUi(),
    /** Non-null only on today, while connected, worn and receiving a live beat. */
    val liveBpm: Int? = null,
    val last: LastReadingUi? = null,
    val day: DayHrUi? = null,
    val night: NightHrUi? = null,
    val resting: RestingTrendUi? = null,
) {
    companion object {
        val Loading = OuraHeartRateUiState(OuraScreenStatus.LOADING)
    }
}
