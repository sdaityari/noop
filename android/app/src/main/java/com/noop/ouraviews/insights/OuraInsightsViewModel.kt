package com.noop.ouraviews.insights

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.noop.ouraviews.trends.OuraTrendLoad
import com.noop.ouraviews.trends.OuraTrendSeriesViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** State holder for the Oura Insights screen. It reads the same 90-day series as Trends. */
class OuraInsightsViewModel(app: Application) : OuraTrendSeriesViewModel(app) {

    /** What the screen renders. */
    val state: StateFlow<OuraInsightsUiState> = series.map { load ->
        when (load) {
            OuraTrendLoad.Loading -> OuraInsightsUiState.Loading
            OuraTrendLoad.Failed -> OuraInsightsUiState.Error
            is OuraTrendLoad.Ready -> OuraInsightsMapper.build(load.series)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraInsightsUiState.Loading)
}
