package com.noop.findring

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.noop.ui.NoopPrefs
import com.noop.ui.blePermissions

/**
 * Pure classification of the foreground location permission.
 *
 * "Denied" (the prompt will show again) and "blocked" (only system Settings can grant it) look identical to
 * `checkSelfPermission`; the difference is whether the user has already said no and the system will no longer
 * explain itself ([shouldShowRationale] false). [deniedBefore] is remembered only after an actual denial, never
 * after a grant, so a one-time ("Only this time") grant that has since expired reads as askable again instead
 * of wrongly as blocked.
 */
internal fun classifyLocationAccess(
    fineGranted: Boolean,
    coarseGranted: Boolean,
    deniedBefore: Boolean,
    shouldShowRationale: Boolean,
): LocationAccess = when {
    fineGranted -> LocationAccess.PRECISE
    coarseGranted -> LocationAccess.APPROXIMATE
    deniedBefore && !shouldShowRationale -> LocationAccess.BLOCKED
    else -> LocationAccess.DENIED
}

/** Before Android 10 there is no separate background grant: foreground location also works off screen. */
internal fun classifyBackgroundAccess(sdkInt: Int, backgroundGranted: Boolean): BackgroundLocationAccess =
    if (sdkInt < Build.VERSION_CODES.Q || backgroundGranted) BackgroundLocationAccess.GRANTED
    else BackgroundLocationAccess.NOT_GRANTED

/** What the screen can ask the system to do about permissions. */
class FindRingPermissionActions(
    val requestBluetooth: () -> Unit,
    val requestLocation: () -> Unit,
    /** Opt in to off-screen location capture. On Android 11+ this can only be granted on the Settings page. */
    val requestBackgroundLocation: () -> Unit,
    val openAppSettings: () -> Unit,
)

private const val KEY_LOCATION_DENIED = "findRing.locationDeniedBefore"

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private fun Context.granted(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** Reads the current permission state. Cheap; called on open, on every resume and after each prompt. */
internal fun readPermissionSnapshot(context: Context): PermissionSnapshot {
    val fine = context.granted(Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = context.granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    val activity = context.findActivity()
    val rationale = activity != null && (
        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION) ||
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
        )
    val deniedBefore = NoopPrefs.of(context).getBoolean(KEY_LOCATION_DENIED, false)
    val background = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    } else {
        true
    }
    return PermissionSnapshot(
        bluetoothGranted = blePermissions().all { context.granted(it) },
        location = classifyLocationAccess(fine, coarse, deniedBefore, rationale),
        background = classifyBackgroundAccess(Build.VERSION.SDK_INT, background),
    )
}

/**
 * Wires the permission prompts for Find my ring and reports every change through [onChanged]: once on open,
 * on each resume (the user may have flipped something in Settings) and after each prompt result.
 */
@Composable
fun rememberFindRingPermissions(onChanged: (PermissionSnapshot) -> Unit): FindRingPermissionActions {
    val context = LocalContext.current
    val latest = rememberUpdatedState(onChanged)
    fun publish() = latest.value(readPermissionSnapshot(context))

    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        publish()
    }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val any = result.values.any { it }
        NoopPrefs.of(context).edit().putBoolean(KEY_LOCATION_DENIED, !any).apply()
        publish()
    }
    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { publish() }

    LifecycleResumeEffect(Unit) {
        publish()
        onPauseOrDispose { }
    }

    return remember(context) {
        FindRingPermissionActions(
            requestBluetooth = { bluetoothLauncher.launch(blePermissions()) },
            requestLocation = {
                locationLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            },
            requestBackgroundLocation = {
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                    backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    openAppSettings(context)
                }
            },
            openAppSettings = { openAppSettings(context) },
        )
    }
}

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
