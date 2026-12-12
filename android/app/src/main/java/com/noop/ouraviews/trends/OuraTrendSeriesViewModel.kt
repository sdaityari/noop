package com.noop.ouraviews.trends

import android.app.Application
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ui.ProfileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * OuraTrendSeriesViewModel.kt — the one place the 90-day series is loaded. The Trends and Insights
 * ViewModels extend it, so both read the same numbers. A range or metric change never reloads: only
 * resume (via refresh) and a ring or day change do.
 */

abstract class OuraTrendSeriesViewModel(app: Application) : OuraDayViewModel(app) {

    protected val series: StateFlow<OuraTrendLoad> = screenState(
        loading = OuraTrendLoad.Loading,
        extra = MutableStateFlow(Unit),
        failed = { OuraTrendLoad.Failed },
        withChip = { s, _ -> s },
    ) { reader, day, _ ->
        OuraTrendLoad.Ready(
            OuraTrendsLoader.load(
                reader = reader,
                repo = noop.repository,
                deviceId = noop.sourceCoordinator.activeDeviceId.value ?: noop.activeDeviceId,
                days = days,
                day = day,
                maxHrBpm = ProfileStore.from(getApplication()).hrMax.toDouble(),
                estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
            ),
        )
    }
}
