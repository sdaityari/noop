package com.noop.ouraviews.temperature

import android.app.Application
import com.noop.ouraviews.common.OuraAsOf
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** State holder for the Oura temperature screen. */
class OuraTemperatureViewModel(app: Application) : OuraDayViewModel(app) {

    private val range = MutableStateFlow(TempRange.MONTH)

    fun selectRange(value: TempRange) {
        range.value = value
    }

    /** What the screen renders. */
    val state: StateFlow<OuraTemperatureUiState> = screenState(
        loading = OuraTemperatureUiState.Loading,
        extra = range,
        failed = { OuraTemperatureUiState(OuraScreenStatus.ERROR, days.nav(it)) },
        withChip = { s, c -> s.copy(ring = c) },
    ) { reader, day, selectedRange ->
        val back = maxOf(selectedRange.days, OuraTemperatureMapper.BAR_DAYS) + OuraAsOf.LOOKBACK_DAYS.toInt()
        val from = OuraTodayMapper.addDays(day.startTs, -back, days.zone)
        OuraTemperatureMapper.build(
            OuraTemperatureInputs(
                day = day,
                days = days,
                nav = days.nav(day),
                nights = reader.nights(from, day.asOfTs).filter { it.endTs <= day.asOfTs },
                skinTempByDay = reader.daily(from, day.asOfTs).skinTempByDay,
                range = selectedRange,
            ),
        )
    }
}
