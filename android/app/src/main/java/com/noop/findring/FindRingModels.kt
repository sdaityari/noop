package com.noop.findring

import androidx.room.Entity
import androidx.room.PrimaryKey

/** What happened to the ring's link when a location was captured. Stored by [name]. */
enum class FindRingEvent { CONNECT, DISCONNECT }

/** A phone location reading. [fixTimeMs] is when the platform took the fix, which can be older than the event. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float,
    val fixTimeMs: Long,
)

/**
 * One last-seen record: the PHONE's location at the moment the ring connected or disconnected, i.e. where the
 * ring last was within Bluetooth range of the phone. It is not the ring's own position (the ring has no GPS).
 *
 * [timestampMs] is the event time; [fixTimeMs] is the age of the location fix used, kept so a stale cached
 * fix is shown honestly instead of looking like it was taken at the event.
 */
@Entity(tableName = "findRingLocation")
data class FindRingRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float,
    val fixTimeMs: Long,
    val eventType: String,
) {
    /** The event as an enum, or null for an unrecognised stored value. */
    val event: FindRingEvent? get() = FindRingEvent.entries.firstOrNull { it.name == eventType }
}

/** Where a strength reading came from. */
enum class SignalSource {
    /** Read over the live GATT connection. */
    LINK,

    /** Taken from the ring's advertisement during "Search nearby"; the ring is not connected. */
    ADVERTISEMENT,
}

/**
 * The result of the last "Search nearby", shown plainly so a miss is never dressed up as a reading.
 * [FAILED] is a scan that could not run, which says nothing about whether the ring is nearby.
 */
enum class ScanOutcome { NOT_RUN, NOT_FOUND, FAILED }

/** A runtime permission the screen can ask for. */
enum class PermissionKind { BLUETOOTH, LOCATION }

/** What the screen shows. Immutable; one variant at a time. */
sealed interface FindRingUiState {

    /**
     * A signal reading. [rssi] is the latest raw reading and [averageRssi] the moving average the
     * [strength] band and bar are derived from, so the two numbers never silently disagree: the UI labels both.
     * [stale] means no reading arrived recently and the bar should not be trusted.
     */
    data class Connected(
        val strength: Strength,
        val rssi: Int,
        val averageRssi: Int = rssi,
        val source: SignalSource = SignalSource.LINK,
        val stale: Boolean = false,
    ) : FindRingUiState

    /** A "Search nearby" scan is running and has not seen the ring yet. */
    data object Searching : FindRingUiState

    /** Not connected; the last recorded location is shown. */
    data class NotConnectedLastSeen(
        val record: FindRingRecord,
        val scan: ScanOutcome = ScanOutcome.NOT_RUN,
    ) : FindRingUiState

    /** Not connected and nothing has ever been recorded. */
    data class NoRecord(val scan: ScanOutcome = ScanOutcome.NOT_RUN) : FindRingUiState

    /** A permission without which nothing can be shown. */
    data class PermissionNeeded(val which: PermissionKind) : FindRingUiState

    /** The phone's Bluetooth radio is off. */
    data object BluetoothOff : FindRingUiState

    /** No Oura ring is paired in NOOP, so there is nothing to find. */
    data object NoRing : FindRingUiState
}

/** State of the location permission the last-seen capture depends on. */
enum class LocationAccess {
    /** Precise location is granted. */
    PRECISE,

    /** Only approximate location is granted; fixes work but with a coarse accuracy radius. */
    APPROXIMATE,

    /** Not granted, but the system will show the prompt. */
    DENIED,

    /** Denied with "don't ask again" (or twice); only the system Settings page can grant it now. */
    BLOCKED,
}

/** Whether the optional background-location opt-in is in place. */
enum class BackgroundLocationAccess {
    /** Granted, or not a separate permission on this Android version. */
    GRANTED,

    /** Not granted: connect/disconnect events while the app is off screen cannot read the location. */
    NOT_GRANTED,
}

/** Everything the screen needs besides the main [FindRingUiState]. */
data class FindRingScreenState(
    val ui: FindRingUiState,
    val location: LocationAccess = LocationAccess.PRECISE,
    val backgroundLocation: BackgroundLocationAccess = BackgroundLocationAccess.GRANTED,
    /** The latest record, also while connected, so the place the ring was last recorded stays visible. */
    val latestRecord: FindRingRecord? = null,
    val ringName: String? = null,
)
