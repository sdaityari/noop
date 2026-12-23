package com.noop.ouraviews.stress

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import com.noop.analytics.oura.RingStress
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraDay
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.RingChipUi
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.home.HomeSeries
import com.noop.ui.RingHealthData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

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

/** The 14 days ending on the day [offset] back, kept apart so they never hold up that day's score. */
private class StressHistory(
    val offset: Int,
    val trend: SeriesChartModel,
    val factorTrends: Map<RingStress.Key, SeriesChartModel>,
    val dayLabels: List<String>,
)

/** State holder for the Stress (estimate) screen. */
class OuraStressViewModel(app: Application) : OuraDayViewModel(app) {

    private val selected: StateFlow<OuraStressUiState> = screenState(
        loading = OuraStressUiState.Loading,
        extra = MutableStateFlow(Unit),
        failed = { OuraStressUiState(OuraScreenStatus.ERROR, days.nav(it)) },
        withChip = { s, c -> s.copy(ring = c) },
    ) { _, day, _ ->
        val result = score(listOf(day)).single()
        OuraStressUiState(
            status = if (result != null) OuraScreenStatus.READY else OuraScreenStatus.NO_DATA,
            nav = days.nav(day),
            result = result,
        )
    }

    private val history: StateFlow<StressHistory?> = screenState<StressHistory, Unit>(
        loading = EMPTY,
        extra = MutableStateFlow(Unit),
        failed = { EMPTY },
        withChip = { s, _ -> s },
    ) { _, day, _ ->
        // Oldest first, ending on the selected day.
        val window = (TREND_DAYS - 1 downTo 0).map { days.day(day.offset + it, day.nowSec) }
        val results = score(window)
        StressHistory(
            offset = day.offset,
            trend = HomeSeries.daily(results.map { it?.score?.toDouble() }, bars = false),
            factorTrends = RingStress.Key.entries.associateWith { key ->
                HomeSeries.daily(
                    results.map { r -> r?.components?.firstOrNull { it.key == key }?.stress?.toDouble() },
                    bars = false,
                )
            },
            dayLabels = window.map { days.label(it.startTs, "d MMM") },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<OuraStressUiState> = combine(selected, history) { s, h ->
        if (h == null || h.offset != s.nav.offset) {
            s
        } else {
            s.copy(trend = h.trend, factorTrends = h.factorTrends, dayLabels = h.dayLabels)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraStressUiState.Loading)

    private suspend fun score(window: List<OuraDay>) = RingHealthData.stressFor(
        noop.repository,
        noop.sourceCoordinator.activeDeviceId.value ?: noop.activeDeviceId,
        window.map { RingHealthData.StressAsOf(it.asOfTs, days.key(it.startTs), strict = !it.isToday) },
        com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
    )

    private companion object {
        /** Offset -1 matches no day, so it is never shown. */
        val EMPTY = StressHistory(-1, SeriesChartModel(emptyList(), 0L, 1L), emptyMap(), emptyList())
    }
}
