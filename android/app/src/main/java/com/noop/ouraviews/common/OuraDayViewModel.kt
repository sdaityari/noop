package com.noop.ouraviews.common

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.noop.NoopApplication
import com.noop.ble.OuraLiveSource
import com.noop.oura.OuraWearState
import com.noop.ouraviews.today.RingLinkUi
import com.noop.ouraviews.today.RingWearUi
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Shared plumbing of the Oura detail ViewModels: the active ring's id, the selected day, reload on resume
 * and the status chip. Reads follow the registry's ACTIVE device id, never a raw BLE address.
 */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class OuraDayViewModel(app: Application) : AndroidViewModel(app) {
    protected val noop: NoopApplication = app as NoopApplication
    // A getter, not a stored value: the phone's zone can change (travel, DST rule update) while this
    // ViewModel is alive, and day boundaries must follow it.
    protected val days: OuraDays get() = OuraDays(TimeZone.getDefault())

    private val dayOffset = MutableStateFlow(0)
    private val reload = MutableStateFlow(0)

    fun olderDay() = dayOffset.update { (it + 1).coerceAtMost(OuraDays.MAX_OFFSET) }

    fun newerDay() = dayOffset.update { (it - 1).coerceAtLeast(0) }

    /** Re-read from the repository (called on resume). */
    fun refresh() = reload.update { it + 1 }

    private val chip: Flow<RingChipUi> = combine(
        noop.sourceCoordinator.ouraLinkPhase,
        noop.sourceCoordinator.ouraBatteryPct,
        noop.sourceCoordinator.ouraWearState,
    ) { link, battery, wear ->
        RingChipUi(
            link = when (link) {
                OuraLiveSource.LinkPhase.DISCONNECTED -> RingLinkUi.DISCONNECTED
                OuraLiveSource.LinkPhase.CONNECTING, OuraLiveSource.LinkPhase.AUTHENTICATING -> RingLinkUi.CONNECTING
                OuraLiveSource.LinkPhase.AUTHENTICATED -> RingLinkUi.CONNECTED
            },
            batteryPct = battery,
            wear = when (wear) {
                OuraWearState.WORN -> RingWearUi.WORN
                OuraWearState.CHARGING -> RingWearUi.CHARGING
                OuraWearState.OFF -> RingWearUi.OFF
                OuraWearState.UNKNOWN, null -> RingWearUi.UNKNOWN
            },
        )
    }

    /**
     * Builds a screen's state flow: [load] runs when the ring, the day, [extra] or [refresh] changes, and
     * the live chip is laid over the result by [withChip]. A failed read yields [failed].
     */
    protected fun <S : Any, E : Any> screenState(
        loading: S,
        extra: StateFlow<E>,
        failed: (OuraDay) -> S,
        withChip: (S, RingChipUi) -> S,
        load: suspend (OuraRingReader, OuraDay, E) -> S,
    ): StateFlow<S> {
        val rows = combine(noop.sourceCoordinator.activeDeviceId, dayOffset, reload, extra) { id, offset, _, e ->
            Triple(id ?: noop.activeDeviceId, offset, e)
        }.mapLatest { (id, offset, e) ->
            val day = days.day(offset, System.currentTimeMillis() / 1000L)
            try {
                load(OuraRingReader(noop.repository, id, days), day, e)
            } catch (c: CancellationException) {
                throw c
            } catch (x: Exception) {
                Log.w("OuraDetailVM", "Oura detail read failed", x)
                failed(day)
            }
        }.flowOn(Dispatchers.IO)
        return combine(rows, chip) { s, c -> withChip(s, c) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), loading)
    }
}
