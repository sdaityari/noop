package com.noop.findring

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingFlat
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PlaceOutlined
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.noop.ui.ouraBackdropFullBleed
import com.noop.ui.ouraBackdropSlot
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette
import com.noop.ui.ScreenScaffold
import com.noop.ui.StatePill
import com.noop.ui.StrandTone

// TODO(find-ring): an inline map would use osmdroid (free, no API key). Deliberately not added now; this
// screen only hands coordinates to whatever maps app the phone has via a geo: intent.

/** Everything the screen can ask for; the screen itself holds no logic. */
class FindRingEvents(
    val onSearchNearby: () -> Unit = {},
    val onOpenInMaps: (FindRingRecord) -> Unit = {},
    val onClearHistory: () -> Unit = {},
    val permissions: FindRingPermissionActions = FindRingPermissionActions({}, {}, {}, {}),
)

/** Route entry: wires the ViewModel, the permission prompts and the lifecycle. */
@Composable
fun FindRingRoute(onBack: (() -> Unit)? = null, vm: FindRingViewModel = viewModel()) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val permissions = rememberFindRingPermissions(onChanged = vm::onPermissionsChanged)
    // Poll RSSI only while the screen is actually visible.
    LifecycleResumeEffect(vm) {
        vm.setScreenActive(true)
        onPauseOrDispose { vm.setScreenActive(false) }
    }
    val events = remember(vm, permissions, context) {
        FindRingEvents(
            onSearchNearby = vm::searchNearby,
            onOpenInMaps = { openInMaps(context, it) },
            onClearHistory = vm::clearHistory,
            permissions = permissions,
        )
    }
    FindRingScreen(state, events, nowMs = System.currentTimeMillis())
}

private fun openInMaps(context: Context, record: FindRingRecord) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(buildGeoUri(record.latitude, record.longitude)))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.find_ring_no_maps, Toast.LENGTH_LONG).show()
    }
}

/** State in, events out. [nowMs] is a parameter so the relative "x min ago" is deterministic in previews. */
@Composable
fun FindRingScreen(state: FindRingScreenState, events: FindRingEvents, nowMs: Long, modifier: Modifier = Modifier) {
    ScreenScaffold(
        title = stringResource(R.string.find_ring_title),
        subtitle = state.ringName,
        modifier = modifier,
        topBackground = ouraBackdropSlot(),
        fullBleedBackground = ouraBackdropFullBleed(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
            MainCard(state, events, nowMs)
            if (state.ui !is FindRingUiState.PermissionNeeded && state.ui !is FindRingUiState.NoRing) {
                LocationBanner(state, events.permissions)
                BackgroundBanner(state, events.permissions)
            }
            if (state.ui is FindRingUiState.Connected && state.latestRecord != null) {
                LastSeenCard(state.latestRecord, nowMs, events, scan = ScanOutcome.NOT_RUN, showTitle = true, collapsible = true)
            }
            FootnoteCard(state, events)
        }
    }
}

@Composable
private fun MainCard(state: FindRingScreenState, events: FindRingEvents, nowMs: Long) {
    when (val ui = state.ui) {
        is FindRingUiState.Connected -> ConnectedCard(ui, events)
        FindRingUiState.Searching -> InfoCard(
            title = stringResource(R.string.find_ring_searching),
            body = stringResource(R.string.find_ring_searching_hint),
            pill = null,
        )
        is FindRingUiState.NotConnectedLastSeen -> {
            NotConnectedHeader(ui.scan, events)
            LastSeenCard(ui.record, nowMs, events, ui.scan, showTitle = true)
        }
        is FindRingUiState.NoRecord -> {
            NotConnectedHeader(ui.scan, events)
            InfoCard(
                title = stringResource(R.string.find_ring_no_record),
                body = stringResource(R.string.find_ring_no_record_hint),
                pill = null,
            )
        }
        is FindRingUiState.PermissionNeeded -> InfoCard(
            title = stringResource(R.string.find_ring_perm_bt_title),
            body = stringResource(R.string.find_ring_perm_bt_body),
            pill = null,
            actionLabel = stringResource(R.string.find_ring_perm_bt_action),
            onAction = events.permissions.requestBluetooth,
            secondaryLabel = stringResource(R.string.find_ring_open_settings),
            onSecondary = events.permissions.openAppSettings,
        )
        FindRingUiState.BluetoothOff -> InfoCard(
            title = stringResource(R.string.find_ring_bt_off_title),
            body = stringResource(R.string.find_ring_bt_off_body),
            pill = null,
        )
        FindRingUiState.NoRing -> InfoCard(
            title = stringResource(R.string.find_ring_no_ring_title),
            body = stringResource(R.string.find_ring_no_ring_body),
            pill = null,
        )
    }
}

@Composable
private fun ConnectedCard(ui: FindRingUiState.Connected, events: FindRingEvents) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            val isLink = ui.source == SignalSource.LINK
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape).background(ui.strength.tint().copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isLink) Icons.Filled.Bluetooth else Icons.Filled.BluetoothSearching,
                        contentDescription = null,
                        tint = if (ui.stale) Palette.textTertiary else ui.strength.tint(),
                        modifier = Modifier.size(26.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    Text(ui.strength.label(), style = NoopType.title1, color = ui.strength.tint())
                    Text(
                        stringResource(if (isLink) R.string.find_ring_v2_in_range else R.string.find_ring_v2_nearby_range),
                        style = NoopType.subhead, color = Palette.textSecondary,
                    )
                }
            }
            SignalStrengthBar(ui.strength, dimmed = ui.stale)
            if (!ui.stale) TrendRow(proximityTrend(ui.rssi, ui.averageRssi))
            if (ui.strength == Strength.WEAK && !ui.stale) {
                Text(stringResource(R.string.find_ring_weak_hint), style = NoopType.subhead, color = Palette.textPrimary)
            }
            if (ui.stale) {
                Text(
                    stringResource(if (isLink) R.string.find_ring_stale else R.string.find_ring_scan_snapshot),
                    style = NoopType.caption, color = Palette.statusWarning,
                )
            }
            Text(
                stringResource(R.string.find_ring_v2_dbm_caption, ui.rssi, ui.averageRssi),
                style = NoopType.captionNumber, color = Palette.textTertiary,
            )
        }
    }
}

@Composable
private fun TrendRow(trend: ProximityTrend) {
    val (icon, textRes, color) = when (trend) {
        ProximityTrend.CLOSER -> Triple(Icons.Filled.TrendingUp, R.string.find_ring_v2_trend_closer, Palette.statusPositive)
        ProximityTrend.FARTHER -> Triple(Icons.Filled.TrendingDown, R.string.find_ring_v2_trend_farther, Palette.statusWarning)
        ProximityTrend.STEADY -> Triple(Icons.Filled.TrendingFlat, R.string.find_ring_v2_trend_steady, Palette.textSecondary)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Text(stringResource(textRes), style = NoopType.headline, color = color)
    }
}

@Composable
private fun NotConnectedHeader(scan: ScanOutcome, events: FindRingEvents) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatePill(title = stringResource(R.string.find_ring_not_connected), tone = StrandTone.Neutral)
            when (scan) {
                ScanOutcome.NOT_FOUND -> Text(
                    stringResource(R.string.find_ring_scan_not_found), style = NoopType.body, color = Palette.textPrimary,
                )
                ScanOutcome.FAILED -> Text(
                    stringResource(R.string.find_ring_scan_failed), style = NoopType.body, color = Palette.statusWarning,
                )
                ScanOutcome.NOT_RUN -> Unit
            }
            Button(onClick = events.onSearchNearby, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Metrics.space8))
                Text(stringResource(R.string.find_ring_search_nearby))
            }
            Text(stringResource(R.string.find_ring_limit), style = NoopType.caption, color = Palette.textTertiary)
        }
    }
}

@Composable
private fun LastSeenCard(
    record: FindRingRecord,
    nowMs: Long,
    events: FindRingEvents,
    scan: ScanOutcome,
    showTitle: Boolean,
    /** True while the ring is connected: the card is collapsed behind a toggle and titled for the phone's place. */
    collapsible: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(!collapsible) }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            if (collapsible) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                    Icon(Icons.Outlined.History, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(18.dp))
                    Text(
                        stringResource(R.string.find_ring_v2_last_seen_connected_title),
                        style = NoopType.subhead, color = Palette.textPrimary, modifier = Modifier.weight(1f),
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.find_ring_v2_hide_location else R.string.find_ring_v2_show_location))
                }
            } else if (showTitle) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                    Icon(Icons.Outlined.PlaceOutlined, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(18.dp))
                    Overline(stringResource(R.string.find_ring_last_seen))
                }
            }
            AnimatedVisibility(visible = expanded) {
                LastSeenBody(record, nowMs, events)
            }
        }
    }
}

@Composable
private fun LastSeenBody(record: FindRingRecord, nowMs: Long, events: FindRingEvents) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        val relative = DateUtils.getRelativeTimeSpanString(
            record.timestampMs, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
        ).toString()
        val absolute = DateUtils.formatDateTime(
            LocalContext.current, record.timestampMs,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
        )
        Text(
            stringResource(R.string.find_ring_last_seen_when, relative, absolute),
            style = NoopType.headline, color = Palette.textPrimary,
        )
        Text(
            stringResource(
                when (record.event) {
                    FindRingEvent.CONNECT -> R.string.find_ring_event_connect
                    else -> R.string.find_ring_event_disconnect
                },
            ),
            style = NoopType.caption, color = Palette.textSecondary,
        )
        // Coordinates are secondary: small mono text, an accuracy chip and a copy button.
        val coords = stringResource(
            R.string.find_ring_v2_coords, formatCoordinate(record.latitude), formatCoordinate(record.longitude),
        )
        val clipboard = LocalClipboardManager.current
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Text(coords, style = NoopType.mono, color = Palette.textSecondary)
            Text(
                stringResource(R.string.find_ring_v2_accuracy_chip, record.accuracyM.toInt()),
                style = NoopType.footnote, color = Palette.textSecondary,
                modifier = Modifier
                    .background(Palette.surfaceInset, RoundedCornerShape(Metrics.cornerPill))
                    .padding(horizontal = Metrics.space8, vertical = Metrics.space4),
            )
            Spacer(Modifier.weight(1f))
            val copyDesc = stringResource(R.string.find_ring_v2_copy_coords)
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(coords)) },
                modifier = Modifier.semantics { contentDescription = copyDesc },
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(18.dp))
            }
        }
        // Only flag a fix that was clearly older than the event it is attached to.
        val fixAgeMs = record.timestampMs - record.fixTimeMs
        if (fixAgeMs > DateUtils.MINUTE_IN_MILLIS) {
            val fixRel = DateUtils.getRelativeTimeSpanString(
                record.fixTimeMs, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
            ).toString()
            Text(stringResource(R.string.find_ring_v2_fix_age, fixRel), style = NoopType.caption, color = Palette.statusWarning)
        }
        Text(stringResource(R.string.find_ring_phone_location_note), style = NoopType.caption, color = Palette.textTertiary)
        Button(onClick = { events.onOpenInMaps(record) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Map, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Metrics.space8))
            Text(stringResource(R.string.find_ring_open_maps))
        }
    }
}

@Composable
private fun InfoCard(
    title: String,
    body: String,
    pill: String?,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pill != null) StatePill(title = pill)
            Text(title, style = NoopType.headline, color = Palette.textPrimary)
            Text(body, style = NoopType.body, color = Palette.textSecondary)
            if (actionLabel != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onAction) { Text(actionLabel) }
                    if (secondaryLabel != null) TextButton(onClick = onSecondary) { Text(secondaryLabel) }
                }
            }
        }
    }
}

@Composable
private fun LocationBanner(state: FindRingScreenState, actions: FindRingPermissionActions) {
    when (state.location) {
        LocationAccess.PRECISE -> Unit
        LocationAccess.APPROXIMATE -> InfoCard(
            title = stringResource(R.string.find_ring_loc_denied_title),
            body = stringResource(R.string.find_ring_loc_approx_body),
            pill = null,
            actionLabel = stringResource(R.string.find_ring_loc_allow),
            onAction = actions.requestLocation,
        )
        LocationAccess.DENIED -> InfoCard(
            title = stringResource(R.string.find_ring_loc_denied_title),
            body = stringResource(R.string.find_ring_loc_denied_body),
            pill = null,
            actionLabel = stringResource(R.string.find_ring_loc_allow),
            onAction = actions.requestLocation,
        )
        LocationAccess.BLOCKED -> InfoCard(
            title = stringResource(R.string.find_ring_loc_denied_title),
            body = stringResource(R.string.find_ring_loc_blocked_body),
            pill = null,
            actionLabel = stringResource(R.string.find_ring_open_settings),
            onAction = actions.openAppSettings,
        )
    }
}

/** Only shown once foreground location works: the opt-in is about off-screen capture specifically. */
@Composable
private fun BackgroundBanner(state: FindRingScreenState, actions: FindRingPermissionActions) {
    val usable = state.location == LocationAccess.PRECISE || state.location == LocationAccess.APPROXIMATE
    if (usable && state.backgroundLocation == BackgroundLocationAccess.NOT_GRANTED) {
        InfoCard(
            title = stringResource(R.string.find_ring_bg_title),
            body = stringResource(R.string.find_ring_bg_body),
            pill = null,
            actionLabel = stringResource(R.string.find_ring_bg_action),
            onAction = actions.requestBackgroundLocation,
        )
    }
}

@Composable
private fun FootnoteCard(state: FindRingScreenState, events: FindRingEvents) {
    var confirming by remember { mutableStateOf(false) }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(16.dp))
                Overline(stringResource(R.string.find_ring_v2_privacy_title))
            }
            Text(stringResource(R.string.find_ring_no_speaker), style = NoopType.caption, color = Palette.textSecondary)
            Text(stringResource(R.string.find_ring_privacy), style = NoopType.caption, color = Palette.textTertiary)
            if (state.latestRecord != null) {
                TextButton(onClick = { confirming = true }) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = Palette.statusCritical, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Metrics.space8))
                    Text(stringResource(R.string.find_ring_clear), color = Palette.statusCritical)
                }
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.find_ring_clear_title)) },
            text = { Text(stringResource(R.string.find_ring_clear_body)) },
            confirmButton = {
                TextButton(onClick = { confirming = false; events.onClearHistory() }) {
                    Text(stringResource(R.string.find_ring_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.find_ring_cancel)) }
            },
        )
    }
}

// ---------------------------------------------------------------------------------------------------------
// Previews: one per state. Fixed clock so "x min ago" is stable.

private const val PREVIEW_NOW = 1_800_000_000_000L
private val previewRecord = FindRingRecord(
    id = 1, timestampMs = PREVIEW_NOW - 12 * DateUtils.MINUTE_IN_MILLIS, latitude = 51.50135, longitude = -0.14189,
    accuracyM = 18f, fixTimeMs = PREVIEW_NOW - 13 * DateUtils.MINUTE_IN_MILLIS, eventType = FindRingEvent.DISCONNECT.name,
)

@Composable
private fun PreviewHost(state: FindRingScreenState) =
    com.noop.ui.NoopTheme { FindRingScreen(state, FindRingEvents(), PREVIEW_NOW) }

@Preview(name = "Connected - very strong", showBackground = true)
@Composable
private fun PreviewVeryStrong() = PreviewHost(
    FindRingScreenState(FindRingUiState.Connected(Strength.VERY_STRONG, -52, -55), latestRecord = previewRecord, ringName = "Oura Ring"),
)

@Preview(name = "Connected - strong", showBackground = true)
@Composable
private fun PreviewStrong() = PreviewHost(
    FindRingScreenState(FindRingUiState.Connected(Strength.STRONG, -70, -68), latestRecord = previewRecord),
)

@Preview(name = "Connected - weak", showBackground = true)
@Composable
private fun PreviewWeak() = PreviewHost(
    FindRingScreenState(FindRingUiState.Connected(Strength.WEAK, -84, -82), latestRecord = previewRecord),
)

@Preview(name = "Connected - stale", showBackground = true)
@Composable
private fun PreviewStale() = PreviewHost(
    FindRingScreenState(FindRingUiState.Connected(Strength.STRONG, -70, -68, stale = true)),
)

@Preview(name = "Nearby - advertisement", showBackground = true)
@Composable
private fun PreviewAdvert() = PreviewHost(
    FindRingScreenState(FindRingUiState.Connected(Strength.WEAK, -80, -80, SignalSource.ADVERTISEMENT), latestRecord = previewRecord),
)

@Preview(name = "Searching", showBackground = true)
@Composable
private fun PreviewSearching() = PreviewHost(FindRingScreenState(FindRingUiState.Searching))

@Preview(name = "Not connected - last seen", showBackground = true)
@Composable
private fun PreviewLastSeen() = PreviewHost(
    FindRingScreenState(FindRingUiState.NotConnectedLastSeen(previewRecord), latestRecord = previewRecord),
)

@Preview(name = "Not connected - scan found nothing", showBackground = true)
@Composable
private fun PreviewNotFound() = PreviewHost(
    FindRingScreenState(FindRingUiState.NotConnectedLastSeen(previewRecord, ScanOutcome.NOT_FOUND), latestRecord = previewRecord),
)

@Preview(name = "No record", showBackground = true)
@Composable
private fun PreviewNoRecord() = PreviewHost(FindRingScreenState(FindRingUiState.NoRecord(), location = LocationAccess.DENIED))

@Preview(name = "Permission needed - Bluetooth", showBackground = true)
@Composable
private fun PreviewPermission() = PreviewHost(FindRingScreenState(FindRingUiState.PermissionNeeded(PermissionKind.BLUETOOTH)))

@Preview(name = "Bluetooth off", showBackground = true)
@Composable
private fun PreviewBtOff() = PreviewHost(FindRingScreenState(FindRingUiState.BluetoothOff))

@Preview(name = "No ring", showBackground = true)
@Composable
private fun PreviewNoRing() = PreviewHost(FindRingScreenState(FindRingUiState.NoRing))

@Preview(name = "Location blocked + background off", showBackground = true)
@Composable
private fun PreviewLocationBlocked() = PreviewHost(
    FindRingScreenState(FindRingUiState.NotConnectedLastSeen(previewRecord), location = LocationAccess.BLOCKED, latestRecord = previewRecord),
)

@Preview(name = "Background opt-in", showBackground = true)
@Composable
private fun PreviewBackground() = PreviewHost(
    FindRingScreenState(
        FindRingUiState.Connected(Strength.STRONG, -66, -66),
        backgroundLocation = BackgroundLocationAccess.NOT_GRANTED, latestRecord = previewRecord,
    ),
)
