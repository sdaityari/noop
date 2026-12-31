package com.noop.ouraviews.activity

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.analytics.oura.InactivityKind
import com.noop.analytics.oura.ScoringConfig
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraDetailScaffold
import com.noop.ouraviews.common.OuraInfoHeader
import com.noop.ouraviews.common.OuraInfoSheet
import com.noop.ouraviews.common.OuraNotFromRingRow
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ui.ClockPrefs
import com.noop.ui.Metrics
import com.noop.ui.NoopType
import com.noop.ui.Palette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/*
 * OuraActivityScreen.kt — what is honestly knowable about daytime activity: Effort, active minutes,
 * still stretches, HR load and a seven-day trend. Every figure is an estimate; there is no step count.
 */

@Composable
fun OuraActivityRoute(vm: OuraActivityViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraActivityContent(
        state = state,
        onOlderDay = vm::olderDay,
        onNewerDay = vm::newerDay,
        use24Hour = ClockPrefs.uses24Hour(context),
    )
}

/** Stateless screen; the only local state is whether the info sheet is open. */
@Composable
fun OuraActivityContent(
    state: OuraActivityUiState,
    onOlderDay: () -> Unit,
    onNewerDay: () -> Unit,
    modifier: Modifier = Modifier,
    use24Hour: Boolean = false,
) {
    var showInfo by rememberSaveable { mutableStateOf(false) }
    val clock: (Long) -> String = { ts ->
        SimpleDateFormat(if (use24Hour) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ts * 1000L))
    }
    OuraDetailScaffold(
        title = stringResource(R.string.oura_d_act_title),
        status = state.status,
        nav = state.nav,
        ring = state.ring,
        onOlderDay = onOlderDay,
        onNewerDay = onNewerDay,
        modifier = modifier,
        emptyContent = {
            state.trend?.let { TrendCard(it) }
            LimitsCards()
        },
    ) {
        OuraInfoHeader(stringResource(R.string.oura_d_act_estimates)) { showInfo = true }
        state.day?.let {
            StepsCard(it, clock)
            EffortCard(it)
            DayCard(it)
        }
        state.inactivity?.let { InactivityCard(it, clock) }
        state.day?.takeIf { it.hasSignals }?.let { LoadCard(it) }
        state.hourly?.let { HourlyCard(it) }
        state.trend?.let { TrendCard(it) }
        LimitsCards()
    }
    if (showInfo) {
        OuraInfoSheet(stringResource(R.string.oura_d_act_info_title), { showInfo = false }) {
            Text(stringResource(R.string.oura_d_act_info_body), style = NoopType.subhead, color = Palette.textSecondary)
        }
    }
}

@Composable
private fun StepsCard(day: ActivityDayUi, clock: (Long) -> String) {
    val title = stringResource(R.string.oura_today_a_steps)
    OuraCard(title) {
        val steps = day.steps
        val chart = day.stepsChart
        if (steps == null || chart == null) {
            OuraCaption(stringResource(R.string.oura_d_no_data))
            return@OuraCard
        }
        Text("%,d".format(steps), style = NoopType.number(40f), color = Palette.textPrimary)
        val format: (Double) -> String = { "%,d".format(it.roundToInt()) }
        val noReading = stringResource(R.string.oura_d_chart_gap)
        OuraSeriesChart(
            model = chart,
            description = title,
            color = Palette.effortColor,
            readout = { x, y -> clock(x) + " · " + (y?.let(format) ?: noReading) },
            valueLabel = format,
            xLabel = clock,
        )
    }
}

@Composable
private fun EffortCard(day: ActivityDayUi) {
    OuraCard(stringResource(R.string.oura_d_act_effort)) {
        Text(
            day.effort?.toString() ?: "—",
            style = NoopType.number(40f),
            color = if (day.effort != null) Palette.effortColor else Palette.textTertiary,
        )
        if (day.effort == null) OuraCaption(stringResource(R.string.oura_d_act_effort_none))
        if (day.hasSignals) OuraCaption(stringResource(R.string.oura_d_act_coverage, day.coveragePercent))
    }
}

@Composable
private fun DayCard(day: ActivityDayUi) {
    OuraCard(stringResource(R.string.oura_d_act_movement)) {
        if (!day.hasSignals) {
            OuraCaption(stringResource(R.string.oura_d_act_no_signals))
            return@OuraCard
        }
        OuraValueRow(stringResource(R.string.oura_d_act_active), stringResource(R.string.oura_d_minutes, day.activeMinutes))
        OuraValueRow(stringResource(R.string.oura_d_act_motion), stringResource(R.string.oura_d_minutes, day.motionMinutes))
        OuraValueRow(
            stringResource(R.string.oura_d_act_still),
            day.longestStillMin?.let { stringResource(R.string.oura_d_minutes, it) }
                ?: stringResource(R.string.oura_d_no_data),
        )
        day.activeKcal?.let {
            OuraValueRow(stringResource(R.string.oura_d_act_kcal), stringResource(R.string.oura_d_kcal, it))
        }
    }
}

@Composable
private fun InactivityCard(ui: InactivityUi, clock: (Long) -> String) {
    OuraCard(stringResource(R.string.oura_d_act_blocks)) {
        val still = Palette.effortColor
        val unknown = Palette.hairlineStrong
        val sleep = Palette.restColor
        val track = Palette.surfaceInset
        val description = stringResource(R.string.oura_d_act_blocks_desc, ui.blocks.size)
        Canvas(Modifier.fillMaxWidth().height(Metrics.stageStripHeight).semantics { contentDescription = description }) {
            val span = (ui.endTs - ui.startTs).coerceAtLeast(1L).toFloat()
            fun draw(from: Long, to: Long, color: androidx.compose.ui.graphics.Color) {
                val left = (from - ui.startTs) / span * size.width
                val right = (to - ui.startTs) / span * size.width
                drawRect(color, Offset(left, 0f), Size((right - left).coerceAtLeast(1f), size.height))
            }
            drawRect(track)
            ui.sleep.forEach { draw(it.startTs, it.endTs, sleep) }
            ui.blocks.forEach { draw(it.startTs, it.endTs, if (it.kind == InactivityKind.STILL_WORN) still else unknown) }
        }
        OuraCaption(stringResource(R.string.oura_d_act_blocks_key))
        if (ui.blocks.isEmpty()) OuraCaption(stringResource(R.string.oura_d_act_blocks_none))
        ui.blocks.forEach { b ->
            val kind = stringResource(
                if (b.kind == InactivityKind.STILL_WORN) R.string.oura_d_act_kind_still else R.string.oura_d_act_kind_unknown,
            )
            OuraValueRow(
                clock(b.startTs) + " – " + clock(b.endTs),
                kind + " · " + stringResource(R.string.oura_d_minutes, b.minutes.roundToInt()),
            )
        }
    }
}

@Composable
private fun LoadCard(day: ActivityDayUi) {
    OuraCard(stringResource(R.string.oura_d_act_load)) {
        val load = day.hrLoad
        if (load != null) {
            Text(load.toString(), style = NoopType.number(28f), color = Palette.textPrimary)
        } else {
            OuraCaption(day.loadNote.ifBlank { stringResource(R.string.oura_d_no_data) })
        }
        OuraCaption(stringResource(R.string.oura_d_act_load_note))
        if (load != null) {
            val floors = ScoringConfig.Activity.zoneFloors
            day.zoneMinutes.forEachIndexed { index, minutes ->
                OuraValueRow(
                    stringResource(R.string.oura_d_act_zone, index + 1, (floors[index] * 100).roundToInt()),
                    stringResource(R.string.oura_d_minutes, minutes),
                )
            }
        }
    }
}

@Composable
private fun HourlyCard(hourly: HourlyUi) {
    OuraCard(stringResource(R.string.oura_d_act_hourly)) {
        val hour = stringResource(R.string.oura_d_act_hour)
        val label: (Long) -> String = { String.format(Locale.getDefault(), hour, it.toInt()) }
        val minutes = stringResource(R.string.oura_d_minutes)
        val percent = stringResource(R.string.oura_d_percent)
        BarSeries(stringResource(R.string.oura_d_act_motion), hourly.motion, label) {
            String.format(Locale.getDefault(), minutes, it.roundToInt())
        }
        BarSeries(stringResource(R.string.oura_d_act_hr_coverage), hourly.coverage, label) {
            String.format(Locale.getDefault(), percent, it.roundToInt())
        }
    }
}

@Composable
private fun TrendCard(trend: ActivityTrendUi) {
    OuraCard(stringResource(R.string.oura_d_act_trend)) {
        val label: (Long) -> String = { trend.dayLabels.getOrElse(it.toInt()) { "" } }
        val minutes = stringResource(R.string.oura_d_minutes)
        BarSeries(stringResource(R.string.oura_d_act_active), trend.activeMinutes, label) {
            String.format(Locale.getDefault(), minutes, it.roundToInt())
        }
        BarSeries(stringResource(R.string.oura_d_act_load), trend.hrLoad, label) { it.roundToInt().toString() }
        OuraCaption(stringResource(R.string.oura_d_act_trend_note))
    }
}

@Composable
private fun BarSeries(
    title: String,
    model: SeriesChartModel,
    label: (Long) -> String,
    format: (Double) -> String,
) {
    Text(title, style = NoopType.subhead, color = Palette.textSecondary)
    if (!model.hasValues) {
        OuraCaption(stringResource(R.string.oura_d_no_data))
        return
    }
    val noReading = stringResource(R.string.oura_d_chart_gap)
    OuraSeriesChart(
        model = model,
        description = title,
        height = Metrics.trendStripHeight,
        color = Palette.effortColor,
        readout = { x, y -> label(x) + " · " + (y?.let(format) ?: noReading) },
        valueLabel = format,
        xLabel = label,
    )
}

@Composable
private fun LimitsCards() {
    OuraCard(stringResource(R.string.oura_d_act_workouts)) {
        OuraCaption(stringResource(R.string.oura_d_act_workouts_none))
    }
    OuraCard(stringResource(R.string.oura_d_nfr_title)) {
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_distance), stringResource(R.string.oura_d_nfr_distance_reason))
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_exercise_hr), stringResource(R.string.oura_d_nfr_exercise_hr_reason))
    }
}
