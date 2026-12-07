package com.noop.findring

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Turns a stream of ring link states into discrete CONNECT / DISCONNECT events. Pure and synchronous.
 *
 * - CONNECT fires once per link, when the ring finishes authenticating (the point NOOP can actually talk to it).
 * - DISCONNECT fires when a link that had come up goes down. A connection attempt that never reached the
 *   link-up stage (the ring simply not being around) fires nothing, so reconnect retries do not spam history.
 * - [deliberateStop] forgets the current link, so a teardown NOOP itself caused (switching device, removing
 *   the ring) is not recorded as the ring walking away.
 */
class FindRingCaptureTracker {
    private var linkWasUp = false
    private var connectRecorded = false

    /** [linkUp]: the GATT link is established. [authenticated]: the ring has also completed NOOP's handshake. */
    @Synchronized
    fun onLink(linkUp: Boolean, authenticated: Boolean): FindRingEvent? {
        if (!linkUp) {
            val wasUp = linkWasUp
            linkWasUp = false
            connectRecorded = false
            return if (wasUp) FindRingEvent.DISCONNECT else null
        }
        linkWasUp = true
        if (authenticated && !connectRecorded) {
            connectRecorded = true
            return FindRingEvent.CONNECT
        }
        return null
    }

    @Synchronized
    fun deliberateStop() {
        linkWasUp = false
        connectRecorded = false
    }
}

/**
 * Captures the phone's location when the ring connects or disconnects and stores it as a last-seen record.
 *
 * Fed by [com.noop.ble.SourceCoordinator], which lives at application scope and is kept alive in the
 * background by the connection foreground service, so events are captured with the screen off too. Whether
 * the location can actually be READ off screen depends on the optional ACCESS_BACKGROUND_LOCATION grant; when
 * it cannot, [FindRingLocationProvider.capture] returns null and nothing is stored: a gap, never a guess.
 *
 * Everything stays on device. No telemetry, no network.
 */
class FindRingRecorder(
    private val dao: FindRingDao,
    private val location: FindRingLocationProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val tracker = FindRingCaptureTracker()

    /** Called on every ring link-state change. Cheap and non-blocking; the capture runs on [scope]. */
    fun onLinkChanged(linkUp: Boolean, authenticated: Boolean) {
        tracker.onLink(linkUp, authenticated)?.let { record(it) }
    }

    /** The source was stopped on purpose (device switch/removal): the next link-down is not a disconnect. */
    fun onDeliberateStop() = tracker.deliberateStop()

    private fun record(event: FindRingEvent) {
        val eventAtMs = clock()
        scope.launch {
            runCatching {
                val fix = location.capture(eventAtMs) ?: return@launch
                dao.insertAndTrim(
                    FindRingRecord(
                        timestampMs = eventAtMs,
                        latitude = fix.latitude,
                        longitude = fix.longitude,
                        accuracyM = fix.accuracyM,
                        fixTimeMs = fix.fixTimeMs,
                        eventType = event.name,
                    ),
                )
            }
        }
    }

    companion object {
        @Volatile
        private var instance: FindRingRecorder? = null

        /** The process-wide recorder, built on first use over the on-device database. */
        fun get(context: Context): FindRingRecorder =
            instance ?: synchronized(this) {
                instance ?: FindRingRecorder(
                    dao = FindRingDatabase.get(context).dao(),
                    location = PlatformLocationProvider(context),
                ).also { instance = it }
            }
    }
}
