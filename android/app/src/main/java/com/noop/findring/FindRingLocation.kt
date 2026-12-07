package com.noop.findring

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/** Source of the phone's location for a last-seen record. An interface so the recorder is testable without Android. */
interface FindRingLocationProvider {
    /** A fix for an event happening at [nowMs], or null when no location is obtainable (no permission, no provider, timeout). */
    suspend fun capture(nowMs: Long): LocationFix?
}

/**
 * Pure decision of which fix to record, kept apart from the platform code so it is unit-testable.
 *
 * A cached fix younger than [FindRingConfig.FRESH_FIX_MAX_AGE_MS] is used straight away, which is what makes a
 * disconnect capture prompt. Otherwise a new fix is requested and, if that fails, the cached one is used
 * whatever its age (its [LocationFix.fixTimeMs] tells the UI how stale it is). With neither, nothing is
 * recorded: a missing location is never replaced by an invented one.
 */
object FindRingLocationPolicy {

    fun isFresh(fix: LocationFix, nowMs: Long): Boolean =
        nowMs - fix.fixTimeMs in 0..FindRingConfig.FRESH_FIX_MAX_AGE_MS

    /** The best cached fix: the freshest one, ties broken by the smaller accuracy radius. */
    fun bestCached(candidates: List<LocationFix>): LocationFix? =
        candidates.maxWithOrNull(compareBy<LocationFix> { it.fixTimeMs }.thenByDescending { it.accuracyM })

    suspend fun choose(
        cached: LocationFix?,
        nowMs: Long,
        requestNew: suspend () -> LocationFix?,
    ): LocationFix? {
        if (cached != null && isFresh(cached, nowMs)) return cached
        return requestNew() ?: cached
    }
}

/**
 * Platform location via [LocationManager] (no Google Play Services, matching the rest of the app).
 * Needs ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION; returns null, never throws, when it cannot read.
 *
 * Reading while the app is off screen additionally needs ACCESS_BACKGROUND_LOCATION; without it the system
 * refuses or returns nothing, and this provider reports null so the recorder skips the event rather than guess.
 */
class PlatformLocationProvider(context: Context) : FindRingLocationProvider {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private fun hasAnyLocationPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun providers(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }

    @SuppressLint("MissingPermission")
    override suspend fun capture(nowMs: Long): LocationFix? {
        val lm = manager ?: return null
        if (!hasAnyLocationPermission()) return null
        val cached = FindRingLocationPolicy.bestCached(
            providers().mapNotNull { name ->
                runCatching { lm.getLastKnownLocation(name) }.getOrNull()?.toFix()
            },
        )
        return FindRingLocationPolicy.choose(cached, nowMs) { requestCurrent(lm) }
    }

    /** One fresh fix, bounded by [FindRingConfig.LOCATION_TIMEOUT_MS]. API 30+ only; older versions rely on the cached fix. */
    @SuppressLint("MissingPermission")
    private suspend fun requestCurrent(lm: LocationManager): LocationFix? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val provider = providers().firstOrNull { name ->
            runCatching { lm.isProviderEnabled(name) }.getOrDefault(false)
        } ?: return null
        return withTimeoutOrNull(FindRingConfig.LOCATION_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                val executor = Executor { it.run() }
                runCatching {
                    lm.getCurrentLocation(provider, cancel, executor) { loc ->
                        if (cont.isActive) cont.resume(loc?.toFix())
                    }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    /** A fix without a reported accuracy is dropped: storing 0 m would claim a precision nobody measured. */
    private fun Location.toFix(): LocationFix? =
        if (!hasAccuracy()) null
        else LocationFix(latitude = latitude, longitude = longitude, accuracyM = accuracy, fixTimeMs = time)
}
