package com.noop.ouraviews.readiness

import android.app.Application
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayMapper
import com.noop.ui.ProfileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** State holder for the Readiness (est.) screen. */
class OuraReadinessViewModel(app: Application) : OuraDayViewModel(app) {

    /** What the screen renders. */
    val state: StateFlow<OuraReadinessUiState> = screenState(
        loading = OuraReadinessUiState.Loading,
        extra = MutableStateFlow(Unit),
        failed = { OuraReadinessUiState(OuraScreenStatus.ERROR, days.nav(it)) },
        withChip = { s, c -> s.copy(ring = c) },
    ) { reader, day, _ ->
        val back = OuraReadinessMapper.TREND_DAYS + OuraAsOf.LOOKBACK_DAYS.toInt() + 1
        val from = OuraTodayMapper.addDays(day.startTs, -back, days.zone)
        val nights = reader.nights(from, day.asOfTs)
        val asOf = OuraAsOf(
            source = reader,
            days = days,
            allNights = nights,
            skinTempByDay = reader.daily(from, day.asOfTs).skinTempByDay,
            maxHrBpm = ProfileStore.from(getApplication()).hrMax.toDouble(),
            estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
        )
        val history = (OuraReadinessMapper.TREND_DAYS - 1 downTo 0).map { ago ->
            val d = days.day(day.offset + ago, day.nowSec)
            // A past day without its own night is a gap in the trend, never a repeat of the day before.
            // Today is always scored so a stale ring shows what is missing, as Today does.
            val scorable = d.isToday || days.nightFor(asOf.nightsAsOf(d.asOfTs), d) != null
            val result = if (scorable) OuraReadinessMapper.score(asOf.inputs(d)) else null
            ReadinessDay(days.label(d.startTs, "d MMM"), result)
        }
        OuraReadinessMapper.build(days.nav(day), history)
    }
}
