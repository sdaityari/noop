package com.noop.ouraviews.spo2

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ouraviews.trends.OuraTrendsLoader
import com.noop.ui.NoopPrefs
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** State holder for the Blood Oxygen (candidate) screen. With the Settings toggle off it reads nothing. */
class OuraSpo2ViewModel(app: Application) : OuraDayViewModel(app) {

    private val toggle: StateFlow<Boolean> = NoopPrefs.spo2CandidateDisplayFlow(app)
        .stateIn(viewModelScope, SharingStarted.Eagerly, NoopPrefs.spo2CandidateDisplay(app))

    /** What the screen renders. */
    val state: StateFlow<OuraSpo2UiState> = screenState(
        loading = OuraSpo2UiState.Loading,
        extra = toggle,
        failed = { OuraSpo2UiState.Error },
        withChip = { s, _ -> s },
    ) { _, day, enabled ->
        if (!enabled) return@screenState OuraSpo2UiState.Disabled
        val strip = (OuraSpo2Mapper.STRIP_NIGHTS - 1 downTo 0).map { ago ->
            val start = OuraTodayMapper.addDays(day.startTs, -ago, days.zone)
            Spo2Day(days.key(start), start)
        }
        val rows = noop.repository.metricSeriesComputedUnion(
            noop.sourceCoordinator.activeDeviceId.value ?: noop.activeDeviceId,
            OuraTrendsLoader.SPO2_CANDIDATE_KEY,
            strip.first().key,
            strip.last().key,
        )
        OuraSpo2Mapper.build(true, strip, rows.associate { it.day to it.value }) { days.label(it, "d MMM") }
    }
}
