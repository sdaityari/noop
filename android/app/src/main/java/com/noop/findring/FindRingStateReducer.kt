package com.noop.findring

/** A smoothed signal reading with the time the latest raw sample arrived. */
data class SignalSample(val averageRssi: Int, val latestRssi: Int, val atMs: Long)

/** Progress of the "Search nearby" scan. [sample] is the newest advertisement reading, kept after the scan ends. */
data class ScanProgress(
    val running: Boolean = false,
    val sample: SignalSample? = null,
    val outcome: ScanOutcome = ScanOutcome.NOT_RUN,
)

/** The runtime permissions as last observed by the UI layer, which is the only place that can query them. */
data class PermissionSnapshot(
    val bluetoothGranted: Boolean = true,
    val location: LocationAccess = LocationAccess.PRECISE,
    val background: BackgroundLocationAccess = BackgroundLocationAccess.GRANTED,
)

/** Every input the screen state is derived from. One immutable value, so the derivation is a pure function. */
data class FindRingInputs(
    val ring: RingInfo? = null,
    val permissions: PermissionSnapshot = PermissionSnapshot(),
    val bluetoothOn: Boolean = true,
    /** The Oura source reports its link as authenticated. Only counts when [ring] is the active device. */
    val linkAuthenticated: Boolean = false,
    val linkSample: SignalSample? = null,
    val scan: ScanProgress = ScanProgress(),
    val latestRecord: FindRingRecord? = null,
    val nowMs: Long = 0L,
) {
    /** The ring is the active device and its link is ready, so link RSSI can be read. */
    val linkConnected: Boolean get() = linkAuthenticated && ring?.isActive == true
}

/**
 * The single place that decides what the screen shows. Order matters and is the whole policy:
 * no ring, then missing Bluetooth permission, then radio off (nothing below can work without those),
 * then a live link, then a nearby scan, and finally the recorded last-seen location.
 */
fun reduceFindRingState(i: FindRingInputs): FindRingUiState {
    if (i.ring == null) return FindRingUiState.NoRing
    if (!i.permissions.bluetoothGranted) return FindRingUiState.PermissionNeeded(PermissionKind.BLUETOOTH)
    if (!i.bluetoothOn) return FindRingUiState.BluetoothOff

    if (i.linkConnected) {
        val s = i.linkSample ?: return FindRingUiState.Searching
        return FindRingUiState.Connected(
            strength = rssiToStrength(s.averageRssi),
            rssi = s.latestRssi,
            averageRssi = s.averageRssi,
            source = SignalSource.LINK,
            stale = i.nowMs - s.atMs > FindRingConfig.STALE_AFTER_MS,
        )
    }

    val scanSample = i.scan.sample
    if (scanSample != null) {
        return FindRingUiState.Connected(
            strength = rssiToStrength(scanSample.averageRssi),
            rssi = scanSample.latestRssi,
            averageRssi = scanSample.averageRssi,
            source = SignalSource.ADVERTISEMENT,
            // While scanning the reading is live; once the scan has ended it is a snapshot, and says so.
            stale = !i.scan.running || i.nowMs - scanSample.atMs > FindRingConfig.STALE_AFTER_MS,
        )
    }
    if (i.scan.running) return FindRingUiState.Searching

    val record = i.latestRecord
    return if (record != null) FindRingUiState.NotConnectedLastSeen(record, i.scan.outcome)
    else FindRingUiState.NoRecord(i.scan.outcome)
}

/** The full screen state: the main state plus the permission and record context around it. */
fun toFindRingScreenState(i: FindRingInputs): FindRingScreenState = FindRingScreenState(
    ui = reduceFindRingState(i),
    location = i.permissions.location,
    backgroundLocation = i.permissions.background,
    latestRecord = i.latestRecord,
    ringName = i.ring?.name,
)
