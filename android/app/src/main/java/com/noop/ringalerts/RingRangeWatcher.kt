package com.noop.ringalerts

import android.content.Context
import com.noop.NoopApplication
import com.noop.ble.OuraLiveSource
import com.noop.data.DeviceBrandCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Warns when a ring link that WAS up has stayed down for [RingAlertConfig.OUT_OF_RANGE_MINUTES].
 *
 * It watches the coordinator's existing public flows (`activeDeviceId`, `ouraLinkPhase`), so no BLE file
 * is edited. It deliberately does not use Find my ring's history: that only records a disconnect when a
 * location fix succeeded, so it cannot answer "how long has the link been down".
 *
 * A ring that was never reached since launch is NOT reported (see [RingAlertPolicy.startsDownTimer]): the
 * app retries a missing ring forever and that would be a constant false alarm. The no-sync alert covers it.
 *
 * Off by default. While the toggle is off [sync] touches nothing but one preference, so the BLE
 * coordinator is never created on its account. The in-process timer relies on the connection service
 * keeping the process alive; if the process dies, [RingAlertWorker] restarts the watcher on its next run.
 */
internal object RingRangeWatcher {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var job: Job? = null

    /** Start or stop the watcher to match the toggle. Idempotent and cheap. */
    @Synchronized
    fun sync(context: Context) {
        val app = context.applicationContext
        if (!RingAlertPrefs.outOfRange(app)) {
            job?.cancel()
            job = null
            return
        }
        if (job?.isActive == true) return
        val noopApp = app as? NoopApplication ?: return
        job = scope.launch {
            val coordinator = noopApp.sourceCoordinator
            var previous = RingLink.NOT_RING
            combine(coordinator.activeDeviceId, coordinator.ouraLinkPhase) { id, phase ->
                RingAlertPolicy.linkState(
                    activeIsRing = id?.let { DeviceBrandCatalog.isOura(it) } == true,
                    authenticated = phase == OuraLiveSource.LinkPhase.AUTHENTICATED,
                )
            }.distinctUntilChanged().collectLatest { state ->
                val starts = RingAlertPolicy.startsDownTimer(previous, state)
                previous = state
                if (starts) {
                    val downSince = System.currentTimeMillis()
                    // collectLatest cancels this delay the moment the link comes back or the device changes.
                    delay(RingAlertPolicy.outOfRangeDelayMs(downSince, System.currentTimeMillis()))
                    if (RingAlertPrefs.outOfRange(app)) {
                        RingAlertNotifier.outOfRange(app, RingAlertConfig.OUT_OF_RANGE_MINUTES)
                    }
                }
            }
        }
    }
}
