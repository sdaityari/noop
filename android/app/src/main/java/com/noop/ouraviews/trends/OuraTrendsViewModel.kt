package com.noop.ouraviews.trends

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.noop.ui.NoopPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** State holder for the Oura Trends screen. Picking a metric or range only re-maps the loaded series. */
class OuraTrendsViewModel(app: Application) : OuraTrendSeriesViewModel(app) {

    private val metric = MutableStateFlow(TrendMetric.SLEEP_SCORE)
    private val range = MutableStateFlow(TrendRange.MONTH)

    fun selectMetric(value: TrendMetric) {
        metric.value = value
    }

    fun selectRange(value: TrendRange) {
        range.value = value
    }

    /** What the screen renders. */
    val state: StateFlow<OuraTrendsUiState> = combine(
        series,
        metric,
        range,
        NoopPrefs.spo2CandidateDisplayFlow(app),
    ) { load, m, r, spo2On ->
        when (load) {
            OuraTrendLoad.Loading -> OuraTrendsUiState.Loading
            OuraTrendLoad.Failed -> OuraTrendsUiState.Error
            is OuraTrendLoad.Ready -> OuraTrendsMapper.build(load.series, m, r, spo2On) { days.label(it, "d MMM") }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraTrendsUiState.Loading)
}
