package com.noop.ouraviews.heartrate

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.noop.analytics.oura.TsRange
import com.noop.ble.OuraLiveSource
import com.noop.oura.OuraWearState
import com.noop.ouraviews.common.OuraDayViewModel
import com.noop.ouraviews.common.OuraDays
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.today.OuraTodayMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** State holder for the Oura heart-rate screen. Observes live HR; it never asks the ring for anything. */
class OuraHeartRateViewModel(app: Application) : OuraDayViewModel(app) {

    private val range = MutableStateFlow(RestingRange.WEEK)

    fun selectRange(value: RestingRange) {
        range.value = value
    }

    private val rows: StateFlow<OuraHeartRateUiState> = screenState(
        loading = OuraHeartRateUiState.Loading,
        extra = range,
        failed = { OuraHeartRateUiState(OuraScreenStatus.ERROR, days.nav(it)) },
        withChip = { s, c -> s.copy(ring = c) },
    ) { reader, day, selectedRange ->
        val from = OuraTodayMapper.addDays(day.startTs, -(selectedRange.days + 1), days.zone)
        val nights = reader.nights(from, day.asOfTs)
        val night = days.nightFor(nights, day)
        val restingDays = (selectedRange.days - 1 downTo 0).map { back ->
            val start = OuraTodayMapper.addDays(day.startTs, -back, days.zone)
            val key = days.key(start)
            val n = if (back == 0) night else nights.firstOrNull { days.key(it.endTs) == key }
            val bpm = n?.let { OuraTodayMapper.restingFor(it, reader.hr(it.effectiveStartTs, it.endTs)) }
            RestingDay(days.label(start, "d MMM"), bpm)
        }
        OuraHeartRateMapper.build(
            OuraHeartRateInputs(
                day = day,
                nav = days.nav(day),
                dayHr = reader.hr(day.startTs, day.endTs - 1),
                motion = reader.motion(day.startTs, day.endTs - 1),
                sleepRanges = nights
                    .filter { it.effectiveStartTs < day.endTs && it.endTs > day.startTs - OuraDays.SEC_PER_DAY }
                    .map { TsRange(it.effectiveStartTs, it.endTs) },
                night = night,
                nightHr = night?.let { reader.hr(it.effectiveStartTs, it.endTs) }.orEmpty(),
                range = selectedRange,
                restingDays = restingDays,
            ),
        )
    }

    private val liveHr = noop.ble.state.map { it.heartRate }.distinctUntilChanged()

    /** What the screen renders. */
    val state: StateFlow<OuraHeartRateUiState> = combine(
        rows,
        liveHr,
        noop.sourceCoordinator.ouraLinkPhase,
        noop.sourceCoordinator.ouraWearState,
    ) { s, bpm, link, wear ->
        s.copy(
            liveBpm = OuraHeartRateMapper.liveBpm(
                isToday = s.nav.offset == 0,
                connected = link == OuraLiveSource.LinkPhase.AUTHENTICATED,
                worn = wear == OuraWearState.WORN,
                bpm = bpm,
            ),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraHeartRateUiState.Loading)
}
