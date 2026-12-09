package com.noop.ouraviews.readiness

import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ReadinessBand
import com.noop.analytics.oura.ReadinessConfidence
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.RingChipUi
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraReadinessUiState.kt — the immutable state of the Readiness (est.) screen. There is deliberately no
 * HRV field: the ring cannot supply it and no contributor stands in for it.
 */

/** One contributor with its 14-day history (x = index into the screen's day labels). */
@Immutable
data class ReadinessContributorUi(
    val key: String,
    val score: Int?,
    val state: OuraScoreState,
    val reason: String,
    val weightPercent: Int,
    val trend: SeriesChartModel,
)

@Immutable
data class ReadinessScoreUi(
    val value: Int?,
    val band: ReadinessBand?,
    val state: OuraScoreState,
    val confidence: ReadinessConfidence,
    val availableInputs: Int,
    val requiredInputs: Int,
    val note: String,
    /**
     * Only while confidence is Low: further nights of usable data needed for Medium. Zero means the nights
     * exist and a score is what is missing.
     */
    val nightsToMedium: Int?,
)

@Immutable
data class OuraReadinessUiState(
    val status: OuraScreenStatus,
    val nav: DayNavUi = DayNavUi(),
    val ring: RingChipUi = RingChipUi(),
    val score: ReadinessScoreUi? = null,
    val contributors: List<ReadinessContributorUi> = emptyList(),
    val trend: SeriesChartModel? = null,
    val dayLabels: List<String> = emptyList(),
) {
    companion object {
        val Loading = OuraReadinessUiState(OuraScreenStatus.LOADING)
    }
}
