package com.noop.findring

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTrackerTest {
    @Test fun connectOncePerAuthenticatedLink() {
        val t = FindRingCaptureTracker()
        assertNull(t.onLink(linkUp = true, authenticated = false))
        assertEquals(FindRingEvent.CONNECT, t.onLink(true, true))
        assertNull(t.onLink(true, true))
    }

    @Test fun disconnectOnlyAfterLinkWasUp() {
        val t = FindRingCaptureTracker()
        assertNull(t.onLink(false, false)) // failed attempt, never up
        t.onLink(true, true)
        assertEquals(FindRingEvent.DISCONNECT, t.onLink(false, false))
        assertNull(t.onLink(false, false))
    }

    @Test fun reconnectRecordsConnectAgain() {
        val t = FindRingCaptureTracker()
        t.onLink(true, true); t.onLink(false, false)
        assertEquals(FindRingEvent.CONNECT, t.onLink(true, true))
    }

    @Test fun deliberateStopSuppressesDisconnect() {
        val t = FindRingCaptureTracker()
        t.onLink(true, true)
        t.deliberateStop()
        assertNull(t.onLink(false, false))
    }
}

class LocationPolicyTest {
    private fun fix(ageMs: Long, acc: Float = 10f, now: Long = 1_000_000L) = LocationFix(1.0, 2.0, acc, now - ageMs)

    @Test fun freshness() {
        val now = 1_000_000L
        assertTrue(FindRingLocationPolicy.isFresh(fix(0), now))
        assertTrue(FindRingLocationPolicy.isFresh(fix(FindRingConfig.FRESH_FIX_MAX_AGE_MS), now))
        assertFalse(FindRingLocationPolicy.isFresh(fix(FindRingConfig.FRESH_FIX_MAX_AGE_MS + 1), now))
        assertFalse(FindRingLocationPolicy.isFresh(fix(-5), now)) // future-dated fix is not trusted
    }

    @Test fun bestCachedPrefersNewestThenAccuracy() {
        val older = fix(60_000, 5f); val newer = fix(1_000, 50f); val newerSharper = fix(1_000, 8f)
        assertEquals(newer, FindRingLocationPolicy.bestCached(listOf(older, newer)))
        assertEquals(newerSharper, FindRingLocationPolicy.bestCached(listOf(newer, newerSharper, older)))
        assertNull(FindRingLocationPolicy.bestCached(emptyList()))
    }

    @Test fun chooseUsesFreshCacheWithoutRequesting() = runBlocking {
        var requested = false
        val got = FindRingLocationPolicy.choose(fix(1_000), 1_000_000L) { requested = true; null }
        assertFalse(requested); assertEquals(fix(1_000), got)
    }

    @Test fun chooseFallsBackToStaleCacheWhenRequestFails() = runBlocking {
        val stale = fix(10 * 60_000L)
        assertEquals(stale, FindRingLocationPolicy.choose(stale, 1_000_000L) { null })
        assertNull(FindRingLocationPolicy.choose(null, 1_000_000L) { null })
    }

    @Test fun chooseTakesNewFixWhenCacheStale() = runBlocking {
        val fresh = fix(0, 3f)
        assertEquals(fresh, FindRingLocationPolicy.choose(fix(10 * 60_000L), 1_000_000L) { fresh })
    }
}

class ReducerTest {
    private val ring = RingInfo("d1", "Oura", "AA:BB:CC:DD:EE:FF", isActive = true)
    private val record = FindRingRecord(1, 100, 1.0, 2.0, 10f, 100, FindRingEvent.DISCONNECT.name)
    private val now = 100_000L
    private fun base() = FindRingInputs(ring = ring, nowMs = now)

    @Test fun noRing() = assertEquals(FindRingUiState.NoRing, reduceFindRingState(base().copy(ring = null)))

    @Test fun bluetoothPermissionBeforeRadio() {
        val i = base().copy(permissions = PermissionSnapshot(bluetoothGranted = false), bluetoothOn = false)
        assertEquals(FindRingUiState.PermissionNeeded(PermissionKind.BLUETOOTH), reduceFindRingState(i))
    }

    @Test fun bluetoothOff() = assertEquals(FindRingUiState.BluetoothOff, reduceFindRingState(base().copy(bluetoothOn = false)))

    @Test fun linkWithoutSampleIsSearching() =
        assertEquals(FindRingUiState.Searching, reduceFindRingState(base().copy(linkAuthenticated = true)))

    @Test fun linkSampleMapsToBand() {
        val i = base().copy(linkAuthenticated = true, linkSample = SignalSample(-72, -80, now - 1000))
        val s = reduceFindRingState(i) as FindRingUiState.Connected
        assertEquals(Strength.STRONG, s.strength); assertEquals(-80, s.rssi); assertEquals(-72, s.averageRssi)
        assertEquals(SignalSource.LINK, s.source); assertFalse(s.stale)
    }

    @Test fun linkSampleGoesStale() {
        val i = base().copy(linkAuthenticated = true, linkSample = SignalSample(-50, -50, now - FindRingConfig.STALE_AFTER_MS - 1))
        assertTrue((reduceFindRingState(i) as FindRingUiState.Connected).stale)
    }

    @Test fun authenticatedButInactiveRingIsNotLinkConnected() {
        val i = base().copy(ring = ring.copy(isActive = false), linkAuthenticated = true, linkSample = SignalSample(-50, -50, now))
        assertEquals(FindRingUiState.NoRecord(), reduceFindRingState(i))
    }

    @Test fun scanSampleLiveThenSnapshot() {
        val s = SignalSample(-80, -82, now - 500)
        val live = reduceFindRingState(base().copy(scan = ScanProgress(running = true, sample = s))) as FindRingUiState.Connected
        assertEquals(SignalSource.ADVERTISEMENT, live.source); assertFalse(live.stale); assertEquals(Strength.WEAK, live.strength)
        val done = reduceFindRingState(base().copy(scan = ScanProgress(running = false, sample = s))) as FindRingUiState.Connected
        assertTrue(done.stale)
    }

    @Test fun scanningWithoutSampleIsSearching() =
        assertEquals(FindRingUiState.Searching, reduceFindRingState(base().copy(scan = ScanProgress(running = true))))

    @Test fun lastSeenAndNoRecordCarryScanOutcome() {
        val nf = ScanProgress(outcome = ScanOutcome.NOT_FOUND)
        assertEquals(FindRingUiState.NotConnectedLastSeen(record, ScanOutcome.NOT_FOUND),
            reduceFindRingState(base().copy(latestRecord = record, scan = nf)))
        assertEquals(FindRingUiState.NoRecord(ScanOutcome.FAILED),
            reduceFindRingState(base().copy(scan = ScanProgress(outcome = ScanOutcome.FAILED))))
    }

    @Test fun screenStateCarriesContext() {
        val st = toFindRingScreenState(base().copy(
            latestRecord = record,
            permissions = PermissionSnapshot(location = LocationAccess.BLOCKED, background = BackgroundLocationAccess.NOT_GRANTED),
        ))
        assertEquals(LocationAccess.BLOCKED, st.location)
        assertEquals(BackgroundLocationAccess.NOT_GRANTED, st.backgroundLocation)
        assertEquals(record, st.latestRecord); assertEquals("Oura", st.ringName)
    }
}

class PermissionClassifyTest {
    @Test fun location() {
        assertEquals(LocationAccess.PRECISE, classifyLocationAccess(true, true, false, false))
        assertEquals(LocationAccess.APPROXIMATE, classifyLocationAccess(false, true, true, false))
        assertEquals(LocationAccess.DENIED, classifyLocationAccess(false, false, false, false)) // never asked
        assertEquals(LocationAccess.DENIED, classifyLocationAccess(false, false, true, true)) // can still ask
        assertEquals(LocationAccess.BLOCKED, classifyLocationAccess(false, false, true, false))
    }

    @Test fun background() {
        assertEquals(BackgroundLocationAccess.GRANTED, classifyBackgroundAccess(28, false))
        assertEquals(BackgroundLocationAccess.NOT_GRANTED, classifyBackgroundAccess(29, false))
        assertEquals(BackgroundLocationAccess.GRANTED, classifyBackgroundAccess(34, true))
    }
}

class GeoUriTest {
    @Test fun usesDotAndSixDecimals() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("geo:51.501350,-0.141890?q=51.501350,-0.141890", buildGeoUri(51.50135, -0.14189))
            assertEquals("51.50135", formatCoordinate(51.50135))
        } finally { java.util.Locale.setDefault(saved) }
    }
}
