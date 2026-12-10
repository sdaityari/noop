package com.noop.ouraviews.spo2

import androidx.compose.runtime.Immutable
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraSpo2UiState.kt — state of the nightly Blood Oxygen CANDIDATE screen. The value is never a clinical
 * figure: it is the ring's own per-second SpO2 percentage averaged over the night on this phone.
 */

/** DISABLED means the Settings toggle is off; nothing is read in that state. */
enum class Spo2Status { LOADING, ERROR, DISABLED, NO_DATA, READY }

/** One night of the strip. A null [percent] is a night with no candidate, drawn as a gap. */
@Immutable
data class Spo2NightUi(val dayLabel: String, val percent: Int?)

@Immutable
data class OuraSpo2UiState(
    val status: Spo2Status,
    val latestPercent: Int? = null,
    val latestLabel: String? = null,
    val nights: List<Spo2NightUi> = emptyList(),
    val chart: SeriesChartModel? = null,
    val nightsWithValue: Int = 0,
) {
    companion object {
        val Loading = OuraSpo2UiState(Spo2Status.LOADING)
        val Error = OuraSpo2UiState(Spo2Status.ERROR)
        val Disabled = OuraSpo2UiState(Spo2Status.DISABLED)
    }
}
