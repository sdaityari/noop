package com.noop.ouraviews.insights

import androidx.compose.runtime.Immutable
import com.noop.ouraviews.common.OuraScreenStatus

/*
 * OuraInsightsUiState.kt — state of the Oura Insights screen. An insight is either visible (enough day
 * pairs and some variation) or waiting; a waiting one never shows a correlation.
 */

/** The ring-derived relationships the screen can show. */
enum class InsightKind { SLEEP_TO_READINESS, ASLEEP_TO_READINESS, ASLEEP_TO_RESTING_HR, READINESS_CARRYOVER }

/** A visible insight. [beyondChance] is true when |r| clears the rough chance level for [n] pairs. */
@Immutable
data class InsightUi(
    val kind: InsightKind,
    val r: Double,
    val n: Int,
    val strength: CorrelationStrength,
    val positive: Boolean,
    val beyondChance: Boolean,
)

enum class WaitingReason { TOO_FEW_DAYS, NO_VARIATION }

/** An insight held back. [pairs] is how many day pairs exist so far. */
@Immutable
data class WaitingInsightUi(val kind: InsightKind, val pairs: Int, val reason: WaitingReason)

@Immutable
data class OuraInsightsUiState(
    val status: OuraScreenStatus,
    val insights: List<InsightUi> = emptyList(),
    val waiting: List<WaitingInsightUi> = emptyList(),
    val minPairs: Int = OuraInsightsMapper.MIN_PAIRS,
) {
    companion object {
        val Loading = OuraInsightsUiState(OuraScreenStatus.LOADING)
        val Error = OuraInsightsUiState(OuraScreenStatus.ERROR)
    }
}
