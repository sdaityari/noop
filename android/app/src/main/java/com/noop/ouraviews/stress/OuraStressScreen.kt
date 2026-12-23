package com.noop.ouraviews.stress

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.analytics.oura.RingStress
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraDetailScaffold
import com.noop.ouraviews.common.OuraInfoSheet
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ui.GlowRing
import com.noop.ui.Metrics
import com.noop.ui.NoopType
import com.noop.ui.Palette
import kotlin.math.roundToInt

/*
 * OuraStressScreen.kt — the Stress (estimate) score, its factors and 14-day trend. Tapping a factor opens how
 * it is worked out and its own trend.
 */

@Composable
fun OuraStressRoute(vm: OuraStressViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraStressContent(state = state, onOlderDay = vm::olderDay, onNewerDay = vm::newerDay)
}

@Composable
fun OuraStressContent(state: OuraStressUiState, onOlderDay: () -> Unit, onNewerDay: () -> Unit) {
    var openKey by rememberSaveable { mutableStateOf<RingStress.Key?>(null) }
    OuraDetailScaffold(
        title = stringResource(R.string.oura_stress_title),
        status = state.status,
        nav = state.nav,
        ring = state.ring,
        onOlderDay = onOlderDay,
        onNewerDay = onNewerDay,
        emptyContent = {
            OuraCaption(stringResource(R.string.oura_stress_none))
            TrendCard(state)
        },
    ) {
        state.result?.let { ScoreHero(it) }
        OuraCard(stringResource(R.string.oura_stress_factors)) {
            StressFactorRows(state.result) { openKey = it }
        }
        TrendCard(state)
        OuraCaption(stringResource(R.string.oura_stress_disclaimer))
    }
    openKey?.let { key ->
        val c = state.result?.components?.firstOrNull { it.key == key }
        OuraInfoSheet(stringResource(stressFactorRes(key)), { openKey = null }) {
            OuraValueRow(
                stringResource(R.string.oura_stress_factor_strain),
                c?.stress?.toString() ?: stringResource(R.string.oura_d_no_data),
            )
            c?.let { Text(it.detail, style = NoopType.subhead, color = Palette.textSecondary) }
            Text(stringResource(howRes(key)), style = NoopType.subhead, color = Palette.textSecondary)
            OuraCaption(stringResource(R.string.oura_stress_weight, (weight(key) * 100).roundToInt()))
            state.factorTrends[key]?.let { Trend(it, state.dayLabels, stringResource(stressFactorRes(key))) }
        }
    }
}

@Composable
private fun ScoreHero(result: RingStress.Result) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Metrics.space8),
    ) {
        Box(contentAlignment = Alignment.Center) {
            GlowRing(
                fraction = result.score / 100f,
                value = result.score.toDouble(),
                color = Palette.stressColor,
                diameter = 200.dp,
                lineWidth = 14.dp,
                showsLabel = true,
            )
        }
        Text(stringResource(stressLevelRes(result.level)), style = NoopType.headline, color = Palette.textPrimary)
        OuraCaption(stringResource(R.string.oura_stress_higher))
    }
}

@Composable
private fun TrendCard(state: OuraStressUiState) {
    val trend = state.trend ?: return
    val title = stringResource(R.string.oura_stress_trend)
    OuraCard(title) { Trend(trend, state.dayLabels, title) }
}

@Composable
private fun Trend(model: SeriesChartModel, labels: List<String>, description: String) {
    if (!model.hasValues) {
        OuraCaption(stringResource(R.string.oura_d_no_data))
        return
    }
    val noReading = stringResource(R.string.oura_d_chart_gap)
    val label: (Long) -> String = { labels.getOrElse(it.toInt()) { "" } }
    OuraSeriesChart(
        model = model,
        description = description,
        color = Palette.stressColor,
        readout = { x, y -> label(x) + " · " + (y?.roundToInt()?.toString() ?: noReading) },
        valueLabel = { it.roundToInt().toString() },
        xLabel = label,
    )
}

private fun weight(key: RingStress.Key): Double = when (key) {
    RingStress.Key.HRV -> RingStress.W_HRV
    RingStress.Key.HEART_RATE -> RingStress.W_HR
    RingStress.Key.SLEEP -> RingStress.W_SLEEP
}

@StringRes
private fun howRes(key: RingStress.Key): Int = when (key) {
    RingStress.Key.HRV -> R.string.oura_stress_how_hrv
    RingStress.Key.HEART_RATE -> R.string.oura_stress_how_hr
    RingStress.Key.SLEEP -> R.string.oura_stress_how_sleep
}
