package com.noop.ouraviews.temperature

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.TempStatus
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraDetailScaffold
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.SegmentedPillControl
import com.noop.ui.TemperatureUnit
import com.noop.ui.UnitFormatter
import com.noop.ui.UnitPrefs
import kotlin.math.abs

/*
 * OuraTemperatureScreen.kt — nightly finger skin-temperature deviation against the personal baseline.
 * Wording stays descriptive: no health claim is made from a temperature.
 */

@Composable
fun OuraTemperatureRoute(vm: OuraTemperatureViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraTemperatureContent(
        state = state,
        onOlderDay = vm::olderDay,
        onNewerDay = vm::newerDay,
        onSelectRange = vm::selectRange,
        tempUnit = UnitPrefs.temperature(context),
    )
}

/** Stateless screen. */
@Composable
fun OuraTemperatureContent(
    state: OuraTemperatureUiState,
    onOlderDay: () -> Unit,
    onNewerDay: () -> Unit,
    onSelectRange: (TempRange) -> Unit,
    modifier: Modifier = Modifier,
    tempUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
) {
    OuraDetailScaffold(
        title = stringResource(R.string.oura_d_temp_title),
        status = state.status,
        nav = state.nav,
        ring = state.ring,
        onOlderDay = onOlderDay,
        onNewerDay = onNewerDay,
        modifier = modifier,
        emptyContent = { ExplanationCard() },
    ) {
        TonightCard(state.tonight, tempUnit)
        state.bars?.let {
            OuraCard(stringResource(R.string.oura_d_temp_bars)) {
                DeviationChart(it, tempUnit, stringResource(R.string.oura_d_temp_bars))
                OuraCaption(
                    stringResource(
                        R.string.oura_d_temp_flag_note,
                        UnitFormatter.temperatureDeltaFromCelsius(ScoringConfig.Temp.notableC, tempUnit),
                    ),
                )
            }
        }
        state.trend?.let {
            OuraCard(stringResource(R.string.oura_d_temp_trend)) {
                val labels = mapOf(
                    TempRange.MONTH to stringResource(R.string.oura_d_range_days, 30),
                    TempRange.QUARTER to stringResource(R.string.oura_d_range_days, 90),
                )
                SegmentedPillControl(
                    items = TempRange.entries.toList(),
                    selection = state.range,
                    label = { r -> labels.getValue(r) },
                    onSelect = onSelectRange,
                )
                DeviationChart(it, tempUnit, stringResource(R.string.oura_d_temp_trend))
                OuraCaption(stringResource(R.string.oura_d_nights_of, it.nightsWithValue, state.range.days))
            }
        }
        ExplanationCard()
    }
}

@Composable
private fun TonightCard(tonight: TonightTempUi?, unit: TemperatureUnit) {
    OuraCard(stringResource(R.string.oura_d_temp_tonight)) {
        if (tonight == null || tonight.absoluteC == null) {
            OuraCaption(stringResource(R.string.oura_d_temp_none))
            return@OuraCard
        }
        val dev = tonight.deviationC
        if (dev != null) {
            Text(delta(dev, unit), style = NoopType.number(40f), color = Palette.textPrimary)
            OuraCaption(stringResource(R.string.oura_d_temp_vs_baseline))
            Text(stringResource(statusRes(tonight.status)), style = NoopType.subhead, color = Palette.textSecondary)
            if (tonight.baselineNights < tonight.targetNights) {
                OuraCaption(stringResource(R.string.oura_d_temp_short, tonight.baselineNights, tonight.targetNights))
            } else {
                OuraCaption(stringResource(R.string.oura_d_temp_full, tonight.targetNights))
            }
        } else {
            Text(
                stringResource(R.string.oura_d_temp_building, tonight.baselineNights, tonight.minNights),
                style = NoopType.headline,
                color = Palette.textPrimary,
            )
        }
        OuraValueRow(
            stringResource(R.string.oura_d_temp_absolute),
            UnitFormatter.temperatureFromCelsius(tonight.absoluteC, unit),
        )
    }
}

@Composable
private fun DeviationChart(series: TempSeriesUi, unit: TemperatureUnit, description: String) {
    if (series.nightsWithValue == 0) {
        OuraCaption(stringResource(R.string.oura_d_temp_no_deviation))
        return
    }
    val noReading = stringResource(R.string.oura_d_chart_gap)
    val label: (Long) -> String = { series.dayLabels.getOrElse(it.toInt()) { "" } }
    OuraSeriesChart(
        model = series.chart,
        description = description,
        readout = { x, y -> label(x) + " · " + (y?.let { delta(it, unit) } ?: noReading) },
        valueLabel = { delta(it, unit) },
        xLabel = label,
    )
}

@Composable
private fun ExplanationCard() {
    OuraCard(stringResource(R.string.oura_d_temp_explain_title)) {
        Text(stringResource(R.string.oura_d_temp_explain), style = NoopType.subhead, color = Palette.textSecondary)
        OuraCaption(stringResource(R.string.oura_d_temp_finger))
    }
}

/** A signed temperature difference in the user's unit. */
private fun delta(deltaC: Double, unit: TemperatureUnit): String {
    val magnitude = UnitFormatter.temperatureDeltaFromCelsius(abs(deltaC), unit)
    return when {
        deltaC > 0.0 -> "+$magnitude"
        deltaC < 0.0 -> "−$magnitude"
        else -> magnitude
    }
}

@StringRes
private fun statusRes(status: TempStatus): Int = when (status) {
    TempStatus.BUILDING_BASELINE -> R.string.oura_d_temp_s_building
    TempStatus.NO_DATA -> R.string.oura_d_temp_none
    TempStatus.NEAR_BASELINE -> R.string.oura_d_temp_s_near
    TempStatus.SLIGHTLY_ABOVE -> R.string.oura_d_temp_s_slightly_above
    TempStatus.SLIGHTLY_BELOW -> R.string.oura_d_temp_s_slightly_below
    TempStatus.ABOVE -> R.string.oura_d_temp_s_above
    TempStatus.BELOW -> R.string.oura_d_temp_s_below
}
