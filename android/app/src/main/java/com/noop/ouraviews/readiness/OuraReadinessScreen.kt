package com.noop.ouraviews.readiness

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ReadinessBand
import com.noop.analytics.oura.ReadinessConfidence
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraDetailScaffold
import com.noop.ouraviews.common.OuraInfoSheet
import com.noop.ouraviews.common.OuraNotFromRingRow
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ui.GlowRing
import com.noop.ui.Metrics
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.StatePill
import com.noop.ui.StrandTone
import kotlin.math.roundToInt

/*
 * OuraReadinessScreen.kt — the HRV-free Readiness (est.) score, its contributors and 14-day trend.
 */

@Composable
fun OuraReadinessRoute(vm: OuraReadinessViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraReadinessContent(state = state, onOlderDay = vm::olderDay, onNewerDay = vm::newerDay)
}

/** Stateless screen; the only local state is which contributor sheet is open. */
@Composable
fun OuraReadinessContent(
    state: OuraReadinessUiState,
    onOlderDay: () -> Unit,
    onNewerDay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    OuraDetailScaffold(
        title = stringResource(R.string.oura_d_ready_title),
        status = state.status,
        nav = state.nav,
        ring = state.ring,
        onOlderDay = onOlderDay,
        onNewerDay = onNewerDay,
        modifier = modifier,
        emptyContent = {
            TrendCard(state.trend, state.dayLabels)
            MissingCard()
        },
    ) {
        state.score?.let { ScoreHero(it) }
        OuraCard(stringResource(R.string.oura_d_ready_contributors)) {
            state.contributors.forEach { c -> ContributorRow(c) { openKey = c.key } }
        }
        TrendCard(state.trend, state.dayLabels)
        MissingCard()
    }
    state.contributors.firstOrNull { it.key == openKey }?.let { c ->
        ContributorSheet(c, state.dayLabels) { openKey = null }
    }
}

@Composable
private fun ScoreHero(score: ReadinessScoreUi) {
    val value = score.value
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Metrics.space8),
    ) {
        Box(contentAlignment = Alignment.Center) {
            GlowRing(
                fraction = (value ?: 0) / 100f,
                value = (value ?: 0).toDouble(),
                color = Palette.accent,
                diameter = 200.dp,
                lineWidth = 14.dp,
                showsLabel = value != null,
            )
            if (value == null) Text("—", style = NoopType.number(48f), color = Palette.textTertiary)
        }
        score.band?.let { Text(stringResource(bandRes(it)), style = NoopType.headline, color = Palette.textPrimary) }
        StatePill(
            title = stringResource(R.string.oura_d_ready_confidence, stringResource(confidenceRes(score.confidence))),
            tone = StrandTone.Neutral,
            showsDot = false,
        )
        if (score.state == OuraScoreState.BUILDING_BASELINE) {
            OuraCaption(stringResource(R.string.oura_d_ready_building, score.availableInputs, score.requiredInputs))
            if (score.note.isNotBlank()) OuraCaption(score.note)
        }
        score.nightsToMedium?.let {
            OuraCaption(
                if (it > 0) {
                    stringResource(R.string.oura_d_ready_to_medium, it)
                } else {
                    stringResource(R.string.oura_d_ready_low_no_score)
                },
            )
        }
        OuraCaption(stringResource(R.string.oura_d_ready_note))
    }
}

@Composable
private fun ContributorRow(c: ReadinessContributorUi, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(Metrics.space4),
    ) {
        OuraValueRow(stringResource(contributorRes(c.key)), contributorValue(c))
        if (c.trend.hasValues) {
            Row {
                OuraSeriesChart(
                    model = c.trend,
                    description = stringResource(contributorRes(c.key)),
                    height = Metrics.sparklineHeight,
                )
            }
        }
        OuraCaption(c.reason)
    }
}

@Composable
private fun ContributorSheet(c: ReadinessContributorUi, labels: List<String>, onDismiss: () -> Unit) {
    OuraInfoSheet(stringResource(contributorRes(c.key)), onDismiss) {
        OuraValueRow(stringResource(R.string.oura_d_ready_score_est), contributorValue(c))
        Text(c.reason, style = NoopType.subhead, color = Palette.textSecondary)
        OuraCaption(stringResource(R.string.oura_d_ready_weight, c.weightPercent))
        TrendChart(c.trend, labels, stringResource(contributorRes(c.key)))
    }
}

@Composable
private fun TrendCard(trend: SeriesChartModel?, labels: List<String>) {
    if (trend == null) return
    OuraCard(stringResource(R.string.oura_d_ready_trend)) {
        TrendChart(trend, labels, stringResource(R.string.oura_d_ready_trend))
        OuraCaption(stringResource(R.string.oura_d_ready_trend_note))
    }
}

@Composable
private fun TrendChart(model: SeriesChartModel, labels: List<String>, description: String) {
    if (!model.hasValues) {
        OuraCaption(stringResource(R.string.oura_d_ready_trend_empty))
        return
    }
    val noReading = stringResource(R.string.oura_d_chart_gap)
    val label: (Long) -> String = { labels.getOrElse(it.toInt()) { "" } }
    OuraSeriesChart(
        model = model,
        description = description,
        readout = { x, y -> label(x) + " · " + (y?.roundToInt()?.toString() ?: noReading) },
        valueLabel = { it.roundToInt().toString() },
        xLabel = label,
    )
}

@Composable
private fun MissingCard() {
    OuraCard(stringResource(R.string.oura_d_nfr_title)) {
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_hrv_balance), stringResource(R.string.oura_d_nfr_hrv_reason))
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_recovery), stringResource(R.string.oura_d_nfr_recovery_reason))
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_resp), stringResource(R.string.oura_d_nfr_resp_reason))
    }
}

@Composable
private fun contributorValue(c: ReadinessContributorUi): String = when {
    c.score != null -> c.score.toString()
    c.state == OuraScoreState.BUILDING_BASELINE -> stringResource(R.string.oura_d_building)
    else -> stringResource(R.string.oura_d_no_data)
}

@StringRes
private fun contributorRes(key: String): Int = when (key) {
    "previous_night" -> R.string.oura_d_c_previous_night
    "sleep_balance" -> R.string.oura_d_c_sleep_balance
    "resting_hr" -> R.string.oura_d_c_resting_hr
    "temperature" -> R.string.oura_d_c_temperature
    "activity_load" -> R.string.oura_d_c_activity_load
    "regularity" -> R.string.oura_d_c_regularity
    else -> R.string.oura_d_c_other
}

@StringRes
private fun bandRes(band: ReadinessBand): Int = when (band) {
    ReadinessBand.HIGH -> R.string.oura_d_level_high
    ReadinessBand.MODERATE -> R.string.oura_d_level_moderate
    ReadinessBand.LOW -> R.string.oura_d_level_low
}

@StringRes
private fun confidenceRes(c: ReadinessConfidence): Int = when (c) {
    ReadinessConfidence.LOW -> R.string.oura_d_level_low
    ReadinessConfidence.MEDIUM -> R.string.oura_d_level_medium
    ReadinessConfidence.HIGH -> R.string.oura_d_level_high
}
