package com.noop.ouraviews.spo2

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
import com.noop.ouraviews.common.OuraNotFromRingRow
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.trends.OuraPlainScaffold
import com.noop.ui.NoopType
import com.noop.ui.Palette
import kotlin.math.roundToInt

/*
 * OuraSpo2Screen.kt — the nightly Blood Oxygen CANDIDATE. Shown only while its Settings toggle is on. The
 * copy says what it is (an unvalidated candidate, not a clinical value), how it is computed and why a night
 * can be missing. It never feeds Readiness (est.) or any other score.
 */

@Composable
fun OuraSpo2Route(vm: OuraSpo2ViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraSpo2Content(state)
}

/** Stateless screen. */
@Composable
fun OuraSpo2Content(state: OuraSpo2UiState, modifier: Modifier = Modifier) {
    val frame = when (state.status) {
        Spo2Status.LOADING -> OuraScreenStatus.LOADING
        Spo2Status.ERROR -> OuraScreenStatus.ERROR
        else -> OuraScreenStatus.READY
    }
    OuraPlainScaffold(title = stringResource(R.string.oura_spo2_title), status = frame, modifier = modifier) {
        when (state.status) {
            Spo2Status.DISABLED -> OuraCard(stringResource(R.string.oura_spo2_off_title)) {
                Text(stringResource(R.string.oura_spo2_off_body), style = NoopType.subhead, color = Palette.textSecondary)
            }

            Spo2Status.NO_DATA -> OuraCard(stringResource(R.string.oura_spo2_none_title)) {
                Text(stringResource(R.string.oura_spo2_none_body), style = NoopType.subhead, color = Palette.textSecondary)
            }

            else -> ValueCard(state)
        }
        OuraCard(stringResource(R.string.oura_spo2_candidate_title)) {
            Text(stringResource(R.string.oura_spo2_candidate_body), style = NoopType.subhead, color = Palette.textSecondary)
        }
        OuraCard(stringResource(R.string.oura_spo2_how_title)) {
            Text(stringResource(R.string.oura_spo2_how_body), style = NoopType.subhead, color = Palette.textSecondary)
        }
        OuraCard(stringResource(R.string.oura_spo2_missing_title)) {
            Text(stringResource(R.string.oura_spo2_missing_body), style = NoopType.subhead, color = Palette.textSecondary)
        }
        OuraCard(stringResource(R.string.oura_d_nfr_title)) {
            OuraNotFromRingRow(
                stringResource(R.string.oura_spo2_nfr_bdi),
                stringResource(R.string.oura_spo2_nfr_bdi_reason),
            )
        }
    }
}

@Composable
private fun ValueCard(state: OuraSpo2UiState) {
    OuraCard(stringResource(R.string.oura_spo2_title)) {
        state.latestPercent?.let {
            Text(stringResource(R.string.oura_d_percent, it), style = NoopType.number(40f), color = Palette.textPrimary)
        }
        state.latestLabel?.let { OuraCaption(stringResource(R.string.oura_spo2_latest, it)) }
        val chart = state.chart ?: return@OuraCard
        val context = LocalContext.current
        val percent: (Double) -> String = { context.getString(R.string.oura_d_percent, it.roundToInt()) }
        val noReading = stringResource(R.string.oura_d_chart_gap)
        val label: (Long) -> String = { state.nights.getOrNull(it.toInt())?.dayLabel.orEmpty() }
        OuraSeriesChart(
            model = chart,
            description = stringResource(R.string.oura_spo2_title),
            readout = { x, y -> label(x) + " · " + (y?.let(percent) ?: noReading) },
            valueLabel = percent,
            xLabel = label,
        )
        OuraCaption(stringResource(R.string.oura_d_nights_of, state.nightsWithValue, state.nights.size))
    }
}
