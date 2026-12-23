package com.noop.ouraviews.stress

import android.app.Application
import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.RingStress
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.RingChipUi
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.home.HomeSeries
import com.noop.ui.RingHealthData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TREND_DAYS = 14

@Immutable
data class OuraStressUiState(
    val status: OuraScreenStatus,
    val nav: DayNavUi,
    val ring: RingChipUi = RingChipUi(),
    val result: RingStress.Result? = null,
    val trend: SeriesChartModel? = null,
    val factorTrends: Map<RingStress.Key, SeriesChartModel> = emptyMap(),
    val dayLabels: List<String> = emptyList(),
) {
    companion object {
        val Loading = OuraStressUiState(OuraScreenStatus.LOADING, DayNavUi("", 0, false, false))
    }
}

/** State holder for the Stress (estimate) screen. */
class OuraStressViewModel(app: Application) : OuraDayViewModel(app) {

    val state: StateFlow<OuraStressUiState> = screenState(
        loading = OuraStressUiState.Loading,
        extra = MutableStateFlow(Unit),
        failed = { OuraStressUiState(OuraScreenStatus.ERROR, days.nav(it)) },
        withChip = { s, c -> s.copy(ring = c) },
    ) { _, day, _ ->
        // Oldest first, ending on the selected day.
        val window = (TREND_DAYS - 1 downTo 0).map { days.day(day.offset + it, day.nowSec) }
        val results = RingHealthData.stressFor(
            noop.repository,
            noop.sourceCoordinator.activeDeviceId.value ?: noop.activeDeviceId,
            window.map { RingHealthData.StressAsOf(it.asOfTs, days.key(it.startTs), strict = !it.isToday) },
        )
        val selected = results.last()
        OuraStressUiState(
            status = if (selected != null) OuraScreenStatus.READY else OuraScreenStatus.NO_DATA,
            nav = days.nav(day),
            result = selected,
            trend = HomeSeries.daily(results.map { it?.score?.toDouble() }, bars = false),
            factorTrends = RingStress.Key.entries.associateWith { key ->
                HomeSeries.daily(
                    results.map { r -> r?.components?.firstOrNull { it.key == key }?.stress?.toDouble() },
                    bars = false,
                )
            },
            dayLabels = window.map { days.label(it.startTs, "d MMM") },
        )
    }
}
