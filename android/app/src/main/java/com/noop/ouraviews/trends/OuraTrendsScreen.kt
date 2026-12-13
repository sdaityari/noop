package com.noop.ouraviews.trends

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.SegmentedPillControl
import com.noop.ui.TemperatureUnit
import com.noop.ui.UnitFormatter
import com.noop.ui.UnitPrefs
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * OuraTrendsScreen.kt — 7 / 30 / 90 day charts of the ring-derived estimates, with a range picker and a
 * metric picker. Every figure is an on-device estimate; days the ring did not cover are gaps, not zeros.
 */

@Composable
fun OuraTrendsRoute(vm: OuraTrendsViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // A Today tile may have asked for a specific metric; apply it once on arrival.
    LaunchedEffect(vm) { OuraTrendsLaunch.consume()?.let(vm::selectMetric) }
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraTrendsContent(
        state = state,
        onSelectMetric = vm::selectMetric,
        onSelectRange = vm::selectRange,
        tempUnit = UnitPrefs.temperature(context),
    )
}

/** Stateless screen. */
@Composable
fun OuraTrendsContent(
    state: OuraTrendsUiState,
    onSelectMetric: (TrendMetric) -> Unit,
    onSelectRange: (TrendRange) -> Unit,
    modifier: Modifier = Modifier,
    tempUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
) {
    OuraPlainScaffold(
        title = stringResource(R.string.oura_tr_title),
        status = state.status,
        modifier = modifier,
        emptyContent = { OuraNotFromRingFootnote() },
    ) {
        val labels = TrendRange.entries.associateWith { stringResource(R.string.oura_d_range_days, it.days) }
        SegmentedPillControl(
            items = TrendRange.entries.toList(),
            selection = state.range,
            label = { labels.getValue(it) },
            onSelect = onSelectRange,
            adaptsToAvailableWidth = true,
        )
        OuraPillRow(
            items = state.metrics,
            selection = state.metric,
            label = { stringResource(metricName(it)) },
            onSelect = onSelectMetric,
        )
        state.chart?.let { MetricCard(state.metric, it, tempUnit) }
        OuraEstimateCaption()
        OuraNotFromRingFootnote()
    }
}

@Composable
private fun MetricCard(metric: TrendMetric, chart: TrendChartUi, unit: TemperatureUnit) {
    val context = LocalContext.current
    val format: (Double) -> String = { formatTrendValue(context, metric, it, unit) }
    val name = stringResource(metricName(metric))
    OuraCard(name) {
        val latest = chart.latest
        if (latest == null) {
            OuraCaption(stringResource(R.string.oura_tr_none_in_range))
            return@OuraCard
        }
        Text(format(latest), style = NoopType.number(40f), color = Palette.textPrimary)
        chart.latestLabel?.let { OuraCaption(stringResource(R.string.oura_tr_latest, it)) }
        val noReading = stringResource(R.string.oura_d_chart_gap)
        val label: (Long) -> String = { chart.dayLabels.getOrElse(it.toInt()) { "" } }
        OuraSeriesChart(
            model = chart.chart,
            description = name,
            readout = { x, y -> label(x) + " · " + (y?.let(format) ?: noReading) },
            valueLabel = format,
            xLabel = label,
        )
        chart.average?.let { OuraValueRow(stringResource(R.string.oura_tr_average), format(it)) }
        OuraCaption(stringResource(R.string.oura_tr_days_of, chart.daysWithValue, chart.requestedDays))
        if (metric == TrendMetric.SPO2_CANDIDATE) OuraCaption(stringResource(R.string.oura_tr_spo2_note))
    }
}

@StringRes
internal fun metricName(metric: TrendMetric): Int = when (metric) {
    TrendMetric.SLEEP_SCORE -> R.string.oura_tr_m_sleep
    TrendMetric.READINESS -> R.string.oura_tr_m_ready
    TrendMetric.RESTING_HR -> R.string.oura_tr_m_rhr
    TrendMetric.TEMP_DEVIATION -> R.string.oura_tr_m_temp
    TrendMetric.TIME_ASLEEP -> R.string.oura_tr_m_asleep
    TrendMetric.SPO2_CANDIDATE -> R.string.oura_tr_m_spo2
}

/** A metric value as text. Temperature is a signed difference in the user's unit. */
internal fun formatTrendValue(context: Context, metric: TrendMetric, value: Double, unit: TemperatureUnit): String =
    when (metric) {
        TrendMetric.SLEEP_SCORE, TrendMetric.READINESS -> value.roundToInt().toString()
        TrendMetric.RESTING_HR -> context.getString(R.string.oura_d_bpm, value.roundToInt())
        TrendMetric.TEMP_DEVIATION -> signedDelta(value, unit)
        TrendMetric.TIME_ASLEEP -> {
            val minutes = value.roundToInt()
            context.getString(R.string.oura_tr_duration, minutes / 60, minutes % 60)
        }
        TrendMetric.SPO2_CANDIDATE -> context.getString(R.string.oura_d_percent, value.roundToInt())
    }

private fun signedDelta(deltaC: Double, unit: TemperatureUnit): String {
    val magnitude = UnitFormatter.temperatureDeltaFromCelsius(abs(deltaC), unit)
    return when {
        deltaC > 0.0 -> "+$magnitude"
        deltaC < 0.0 -> "−$magnitude"
        else -> magnitude
    }
}
