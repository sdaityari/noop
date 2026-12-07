package com.noop.findring

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.noop.NoopApplication
import com.noop.ble.OuraLiveSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * State holder for the Find my ring screen. Everything shown is derived by [toFindRingScreenState] from one
 * [FindRingInputs] value that small collectors keep up to date, so the screen cannot show two states at once.
 *
 * Link RSSI is polled only between [setScreenActive] true and false, i.e. while the screen is visible.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FindRingViewModel internal constructor(
    app: Application,
    private val repo: FindRingRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) : AndroidViewModel(app) {

    constructor(app: Application) : this(
        app,
        (app as NoopApplication).let { noop ->
            FindRingRepository(app, noop.sourceCoordinator, noop.deviceRegistry, FindRingDatabase.get(app).dao())
        },
    )

    private val inputs = MutableStateFlow(FindRingInputs(nowMs = clock()))
    private val screenActive = MutableStateFlow(false)
    private val linkSmoother = RssiSmoother()
    private val scanSmoother = RssiSmoother()
    private var scanJob: Job? = null

    /** What the screen renders. */
    val state: StateFlow<FindRingScreenState> = inputs
        .map(::toFindRingScreenState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), toFindRingScreenState(inputs.value))

    init {
        refreshRing()
        viewModelScope.launch { repo.latestRecord().collect { r -> inputs.update { it.copy(latestRecord = r) } } }
        viewModelScope.launch { repo.bluetoothEnabled().collect { on -> inputs.update { it.copy(bluetoothOn = on) } } }
        viewModelScope.launch {
            repo.linkPhase.collect { phase ->
                val ready = phase == OuraLiveSource.LinkPhase.AUTHENTICATED
                refreshRing()
                if (!ready) linkSmoother.reset()
                inputs.update {
                    it.copy(linkAuthenticated = ready, linkSample = if (ready) it.linkSample else null)
                }
                // A live link supersedes a nearby scan: the connection is the better source.
                if (ready && inputs.value.linkConnected) cancelScan()
            }
        }
        viewModelScope.launch {
            screenActive.flatMapLatest { active -> if (active) repo.linkRssi() else emptyFlow() }
                .collect { raw ->
                    if (!inputs.value.linkConnected) return@collect
                    val avg = linkSmoother.add(raw) ?: return@collect
                    val now = clock()
                    inputs.update { it.copy(linkSample = SignalSample(avg, raw, now), nowMs = now) }
                }
        }
        viewModelScope.launch {
            // Keeps "stale" honest while the screen is open without any BLE traffic of its own.
            while (isActive) {
                delay(1_000L)
                if (screenActive.value) inputs.update { it.copy(nowMs = clock()) }
            }
        }
    }

    /** The screen became visible (true) or hidden (false). Hiding also stops any running nearby search. */
    fun setScreenActive(active: Boolean) {
        screenActive.value = active
        if (active) {
            refreshRing()
        } else {
            // A finished search is a snapshot; it must not still be on screen when the user comes back later.
            cancelScan()
            inputs.update { it.copy(scan = ScanProgress()) }
        }
    }

    /** The UI re-read the runtime permissions (on open, on resume, after a prompt). */
    fun onPermissionsChanged(snapshot: PermissionSnapshot) {
        inputs.update { it.copy(permissions = snapshot) }
        if (!snapshot.bluetoothGranted) cancelScan()
    }

    /** "Search nearby": a ~10 s scan for the bonded ring's advertisement. Ignored while connected or already scanning. */
    fun searchNearby() {
        val cur = inputs.value
        val address = cur.ring?.address ?: return
        if (cur.linkConnected || cur.scan.running || !cur.permissions.bluetoothGranted || !cur.bluetoothOn) return
        scanSmoother.reset()
        inputs.update { it.copy(scan = ScanProgress(running = true)) }
        scanJob = viewModelScope.launch {
            var failed = false
            repo.scanFor(address)
                .catch { failed = true }
                .collect { raw ->
                    val avg = scanSmoother.add(raw) ?: return@collect
                    val now = clock()
                    inputs.update { it.copy(scan = it.scan.copy(sample = SignalSample(avg, raw, now)), nowMs = now) }
                }
            inputs.update {
                it.copy(
                    scan = it.scan.copy(
                        running = false,
                        outcome = when {
                            it.scan.sample != null -> ScanOutcome.NOT_RUN
                            failed -> ScanOutcome.FAILED
                            else -> ScanOutcome.NOT_FOUND
                        },
                    ),
                )
            }
        }
    }

    /** "Clear location history": deletes every stored last-seen record. */
    fun clearHistory() {
        viewModelScope.launch { repo.clearHistory() }
    }

    private fun cancelScan() {
        scanJob?.cancel()
        scanJob = null
        inputs.update { if (it.scan.running) it.copy(scan = ScanProgress()) else it }
    }

    private fun refreshRing() {
        viewModelScope.launch {
            val ring = runCatching { repo.ring() }.getOrNull()
            inputs.update { it.copy(ring = ring) }
        }
    }
}
