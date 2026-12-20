package com.noop.ouraviews.heartrate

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
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraDetailScaffold
import com.noop.ouraviews.common.OuraNotFromRingRow
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ui.ClockPrefs
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.SegmentedPillControl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/*
 * OuraHeartRateScreen.kt — day curve, overnight HR, resting trend and live HR from the Oura ring.
 */

@Composable
fun OuraHeartRateRoute(vm: OuraHeartRateViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraHeartRateContent(
        state = state,
        onOlderDay = vm::olderDay,
        onNewerDay = vm::newerDay,
        onSelectRange = vm::selectRange,
        use24Hour = ClockPrefs.uses24Hour(context),
    )
}

/** Stateless screen. */
@Composable
fun OuraHeartRateContent(
    state: OuraHeartRateUiState,
    onOlderDay: () -> Unit,
    onNewerDay: () -> Unit,
    onSelectRange: (RestingRange) -> Unit,
    modifier: Modifier = Modifier,
    use24Hour: Boolean = false,
) {
    val clock: (Long) -> String = { ts ->
        SimpleDateFormat(if (use24Hour) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ts * 1000L))
    }
    OuraDetailScaffold(
        title = stringResource(R.string.oura_d_hr_title),
        status = state.status,
        nav = state.nav,
        ring = state.ring,
        onOlderDay = onOlderDay,
        onNewerDay = onNewerDay,
        modifier = modifier,
        // The live card is useful before anything has been banked.
        emptyContent = { LiveCard(state.liveBpm) },
    ) {
        LiveCard(state.liveBpm)
        DayCard(state, clock)
        NightCard(state.night, clock)
        state.resting?.let { TrendCard(it, onSelectRange) }
        OuraCard(stringResource(R.string.oura_d_nfr_title)) {
            OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_hrv), stringResource(R.string.oura_d_nfr_hrv_reason))
            OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_stress), stringResource(R.string.oura_d_nfr_stress_reason))
        }
    }
}

@Composable
private fun LiveCard(liveBpm: Int?) {
    if (liveBpm == null) return
    OuraCard(stringResource(R.string.oura_d_hr_live)) {
        Text(stringResource(R.string.oura_d_bpm, liveBpm), style = NoopType.number(40f), color = Palette.textPrimary)
        OuraCaption(stringResource(R.string.oura_d_hr_live_note))
    }
}

@Composable
private fun DayCard(state: OuraHeartRateUiState, clock: (Long) -> String) {
    OuraCard(stringResource(R.string.oura_d_hr_day)) {
        state.last?.let { last ->
            val age = last.ageMin
            OuraValueRow(
                stringResource(R.string.oura_d_hr_last),
                if (age != null) {
                    stringResource(R.string.oura_d_hr_last_age, last.bpm, age)
                } else {
                    stringResource(R.string.oura_d_hr_at, last.bpm, clock(last.ts))
                },
            )
        }
        val day = state.day
        if (day == null) {
            OuraCaption(stringResource(R.string.oura_d_hr_day_empty))
        } else {
            val bpmText = bpmFormatter()
            val noReading = stringResource(R.string.oura_d_chart_gap)
            OuraSeriesChart(
                model = day.chart,
                description = stringResource(R.string.oura_d_hr_day_desc, day.minBpm, day.maxBpm),
                zoomable = true,
                readout = { x, y -> clock(x) + " · " + (y?.let(bpmText) ?: noReading) },
                valueLabel = bpmText,
                xLabel = clock,
            )
            OuraValueRow(stringResource(R.string.oura_d_hr_min), bpmText(day.minBpm.toDouble()))
            OuraValueRow(stringResource(R.string.oura_d_hr_avg), bpmText(day.avgBpm.toDouble()))
            OuraValueRow(stringResource(R.string.oura_d_hr_max), bpmText(day.maxBpm.toDouble()))
            OuraCaption(stringResource(R.string.oura_d_hr_coverage, day.coveragePercent))
        }
        OuraCaption(stringResource(R.string.oura_d_hr_quality))
    }
}

@Composable
private fun NightCard(night: NightHrUi?, clock: (Long) -> String) {
    OuraCard(stringResource(R.string.oura_d_hr_night)) {
        if (night == null) {
            OuraCaption(stringResource(R.string.oura_d_hr_night_empty))
            return@OuraCard
        }
        val bpmText = bpmFormatter()
        val noReading = stringResource(R.string.oura_d_chart_gap)
        OuraSeriesChart(
            model = night.chart,
            description = stringResource(R.string.oura_d_hr_night),
            color = Palette.restColor,
            readout = { x, y -> clock(x) + " · " + (y?.let(bpmText) ?: noReading) },
            valueLabel = bpmText,
            xLabel = clock,
        )
        val lowest = night.lowestBpm
        val lowestTs = night.lowestTs
        if (lowest != null && lowestTs != null) {
            OuraValueRow(stringResource(R.string.oura_d_hr_lowest), stringResource(R.string.oura_d_hr_at, lowest, clock(lowestTs)))
        } else {
            OuraCaption(stringResource(R.string.oura_d_hr_thin))
        }
        night.restingBpm?.let {
            OuraValueRow(stringResource(R.string.oura_d_hr_resting_est), stringResource(R.string.oura_d_bpm, it))
        }
        OuraCaption(stringResource(R.string.oura_d_hr_night_coverage, night.coveragePercent))
    }
}

@Composable
private fun TrendCard(trend: RestingTrendUi, onSelectRange: (RestingRange) -> Unit) {
    OuraCard(stringResource(R.string.oura_d_hr_trend)) {
        val labels = mapOf(
            RestingRange.WEEK to stringResource(R.string.oura_d_range_days, 7),
            RestingRange.MONTH to stringResource(R.string.oura_d_range_days, 30),
            RestingRange.QUARTER to stringResource(R.string.oura_d_range_days, 90),
        )
        SegmentedPillControl(
            items = RestingRange.entries.toList(),
            selection = trend.range,
            label = { labels.getValue(it) },
            onSelect = onSelectRange,
        )
        if (trend.nightsWithValue == 0) {
            OuraCaption(stringResource(R.string.oura_d_hr_trend_empty))
        } else {
            val bpmText = bpmFormatter()
            val noReading = stringResource(R.string.oura_d_chart_gap)
            val label: (Long) -> String = { trend.dayLabels.getOrElse(it.toInt()) { "" } }
            OuraSeriesChart(
                model = trend.chart,
                description = stringResource(R.string.oura_d_hr_trend),
                readout = { x, y -> label(x) + " · " + (y?.let(bpmText) ?: noReading) },
                valueLabel = bpmText,
                xLabel = label,
            )
            trend.averageBpm?.let { OuraValueRow(stringResource(R.string.oura_d_hr_trend_avg), bpmText(it.toDouble())) }
            OuraCaption(stringResource(R.string.oura_d_nights_of, trend.nightsWithValue, trend.range.days))
        }
        OuraCaption(stringResource(R.string.oura_d_hr_resting_note))
    }
}

/** "n bpm" for values read inside non-composable chart callbacks. */
@Composable
private fun bpmFormatter(): (Double) -> String {
    val template = stringResource(R.string.oura_d_bpm)
    return { String.format(Locale.getDefault(), template, it.roundToInt()) }
}
