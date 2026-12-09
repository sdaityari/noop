package com.noop.ouraviews.temperature

import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.TempStatus
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.RingChipUi
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraTemperatureUiState.kt — the immutable state of the Oura temperature screen. Values are degrees C;
 * the screen converts to the user's unit.
 */

/** Trend ranges under the nightly bars. */
enum class TempRange(val days: Int) { MONTH(30), QUARTER(90) }

/** The selected night. [deviationC] is null while the baseline is building or the night has no reading. */
@Immutable
data class TonightTempUi(
    val state: OuraScoreState,
    val status: TempStatus,
    val deviationC: Double?,
    val absoluteC: Double?,
    val baselineNights: Int,
    /** Fewest prior nights before a deviation is shown. */
    val minNights: Int,
    /** Prior nights a full baseline uses. */
    val targetNights: Int,
)

/** Nightly deviation per calendar day (x = index into [dayLabels]). */
@Immutable
data class TempSeriesUi(val chart: SeriesChartModel, val dayLabels: List<String>, val nightsWithValue: Int)

@Immutable
data class OuraTemperatureUiState(
    val status: OuraScreenStatus,
    val nav: DayNavUi = DayNavUi(),
    val ring: RingChipUi = RingChipUi(),
    val tonight: TonightTempUi? = null,
    val bars: TempSeriesUi? = null,
    val trend: TempSeriesUi? = null,
    val range: TempRange = TempRange.MONTH,
) {
    companion object {
        val Loading = OuraTemperatureUiState(OuraScreenStatus.LOADING)
    }
}
