package com.noop.ouraviews.insights

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ouraviews.trends.OuraNotFromRingFootnote
import com.noop.ouraviews.trends.OuraPlainScaffold
import com.noop.ui.NoopType
import com.noop.ui.Palette
import java.util.Locale

/*
 * OuraInsightsScreen.kt — correlations between the user's own ring-derived estimates. Each shows its
 * direction, strength, r and the number of days compared. Nothing is shown below 14 day pairs, and no
 * wording claims a cause.
 */

@Composable
fun OuraInsightsRoute(vm: OuraInsightsViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraInsightsContent(state)
}

/** Stateless screen. */
@Composable
fun OuraInsightsContent(state: OuraInsightsUiState, modifier: Modifier = Modifier) {
    OuraPlainScaffold(
        title = stringResource(R.string.oura_ins_title),
        status = state.status,
        modifier = modifier,
        emptyContent = { OuraNotFromRingFootnote() },
    ) {
        Text(
            stringResource(R.string.oura_ins_intro, state.minPairs),
            style = NoopType.subhead,
            color = Palette.textSecondary,
        )
        state.insights.forEach { InsightCard(it) }
        if (state.waiting.isNotEmpty()) WaitingCard(state)
        OuraCaption(stringResource(R.string.oura_ins_overlap_note))
        OuraNotFromRingFootnote()
    }
}

@Composable
private fun InsightCard(insight: InsightUi) {
    OuraCard(stringResource(kindTitle(insight.kind))) {
        Text(stringResource(kindBody(insight.kind)), style = NoopType.subhead, color = Palette.textSecondary)
        OuraValueRow(
            stringResource(R.string.oura_ins_direction),
            stringResource(if (insight.positive) R.string.oura_ins_dir_positive else R.string.oura_ins_dir_negative),
        )
        OuraValueRow(stringResource(R.string.oura_ins_strength), stringResource(strengthName(insight.strength)))
        OuraValueRow(stringResource(R.string.oura_ins_r), String.format(Locale.getDefault(), "%.2f", insight.r))
        OuraValueRow(stringResource(R.string.oura_ins_days), stringResource(R.string.oura_d_range_days, insight.n))
        OuraCaption(
            stringResource(if (insight.beyondChance) R.string.oura_ins_beyond_chance else R.string.oura_ins_within_chance),
        )
    }
}

@Composable
private fun WaitingCard(state: OuraInsightsUiState) {
    OuraCard(stringResource(R.string.oura_ins_waiting_title)) {
        state.waiting.forEach { w ->
            OuraValueRow(
                stringResource(kindTitle(w.kind)),
                when (w.reason) {
                    WaitingReason.TOO_FEW_DAYS -> stringResource(R.string.oura_ins_waiting_days, w.pairs, state.minPairs)
                    WaitingReason.NO_VARIATION -> stringResource(R.string.oura_ins_waiting_flat)
                },
            )
        }
        OuraCaption(stringResource(R.string.oura_ins_waiting_note, state.minPairs))
    }
}

@StringRes
internal fun kindTitle(kind: InsightKind): Int = when (kind) {
    InsightKind.SLEEP_TO_READINESS -> R.string.oura_ins_k_sleep_ready
    InsightKind.ASLEEP_TO_READINESS -> R.string.oura_ins_k_asleep_ready
    InsightKind.ASLEEP_TO_RESTING_HR -> R.string.oura_ins_k_asleep_rhr
    InsightKind.READINESS_CARRYOVER -> R.string.oura_ins_k_carry
}

@StringRes
private fun kindBody(kind: InsightKind): Int = when (kind) {
    InsightKind.SLEEP_TO_READINESS -> R.string.oura_ins_b_sleep_ready
    InsightKind.ASLEEP_TO_READINESS -> R.string.oura_ins_b_asleep_ready
    InsightKind.ASLEEP_TO_RESTING_HR -> R.string.oura_ins_b_asleep_rhr
    InsightKind.READINESS_CARRYOVER -> R.string.oura_ins_b_carry
}

@StringRes
private fun strengthName(strength: CorrelationStrength): Int = when (strength) {
    CorrelationStrength.NONE -> R.string.oura_ins_s_none
    CorrelationStrength.WEAK -> R.string.oura_ins_s_weak
    CorrelationStrength.MODERATE -> R.string.oura_ins_s_moderate
    CorrelationStrength.STRONG -> R.string.oura_ins_s_strong
    CorrelationStrength.VERY_STRONG -> R.string.oura_ins_s_very_strong
}
