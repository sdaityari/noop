package com.noop.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.noop.ble.OuraCadenceConfig
import com.noop.ble.OuraCadencePrefs
import com.noop.ble.OuraLinkStats
import com.noop.ble.OuraLiveHrMode
import com.noop.ble.OuraRawCapture
import com.noop.ble.OuraSyncNow
import java.io.File
import kotlinx.coroutines.delay

/**
 * Settings > Diagnostics: Oura link counters and the cadence switches. Every behaviour-changing control
 * here is a plain on/off or a choice with a documented default (see [OuraCadenceConfig]), so any of them
 * can be reverted without a new build. The counters are in-memory and refresh only while this card is on
 * screen (the loop is tied to the STARTED lifecycle), so reading them costs nothing in the background.
 */
@Composable
internal fun OuraLinkDiagnostics() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var cfg by remember { mutableStateOf(OuraCadencePrefs.read(ctx)) }
    var snap by remember { mutableStateOf(OuraLinkStats.snapshot()) }

    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                snap = OuraLinkStats.snapshot()
                delay(2_000L)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Oura ring link", style = NoopType.subhead, color = Palette.textPrimary)
        Text(
            "Counters since NOOP started (${snap.uptimeMs / 60_000} min ago). They reset if Android kills the app. " +
                "Compare them with Android Settings > Battery usage; steps are in docs/OURA_LINK_CADENCE.md.",
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
        snap.rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(row.event.label, style = NoopType.footnote, color = Palette.textSecondary)
                val rate = row.perHour?.let { " · ≈%.0f/h".format(it) } ?: ""
                Text("${row.lastHour} last hour$rate · ${row.total} total", style = NoopType.mono, color = Palette.textPrimary)
            }
        }

        SettingsToggleRow(
            title = "Keep live heart rate on all day",
            detail = "Off (default): live HR runs only while NOOP is on screen, then is switched off after about a " +
                "minute. On: the ring is held in daytime-HR mode whenever connected, which costs ring battery. " +
                "Pauses from 22:00 to 08:00 so the ring can record sleep (live HR then runs only while NOOP is " +
                "on screen). Takes effect within ~15 s.",
            checked = cfg.liveHrMode == OuraLiveHrMode.ALWAYS,
            onCheckedChange = {
                OuraCadencePrefs.setLiveHrAlways(ctx, it)
                cfg = OuraCadencePrefs.read(ctx)
            },
        )
        SettingsToggleRow(
            title = "Resume history from the last stored sample",
            detail = "On (default): each history pass continues where the last one stopped. Off: restores the " +
                "old behaviour, which re-reads from the start whenever a pass ends before reaching a sleep record.",
            checked = cfg.advanceCursorFromStoredSamples,
            onCheckedChange = {
                OuraCadencePrefs.setAdvanceCursorFromStoredSamples(ctx, it)
                cfg = OuraCadencePrefs.read(ctx)
            },
        )
        SettingsToggleRow(
            title = "Log what the ring sends (tag histogram)",
            detail = "On (default): after each history pass the strap log gets one line per record type with counts " +
                "and lengths, and flags types NOOP does not decode. Read-only; use it to tell \"the ring sent no " +
                "sleep record\" from \"NOOP ignored one\".",
            checked = cfg.tagHistogramLogging,
            onCheckedChange = {
                OuraCadencePrefs.setTagHistogramLogging(ctx, it)
                cfg = OuraCadencePrefs.read(ctx)
            },
        )
        SettingsToggleRow(
            title = "Send flush_buffer before history reads",
            detail = "On (default, current behaviour): asks the ring to flush its buffer first, with a one-off " +
                "no-flush comparison pass at each connect. Off: never sends it and skips the comparison. Applies at the next pass.",
            checked = cfg.sendFlushBuffer,
            onCheckedChange = {
                OuraCadencePrefs.setSendFlushBuffer(ctx, it)
                cfg = OuraCadencePrefs.read(ctx)
            },
        )
        SettingsToggleRow(
            title = "Capture raw ring records",
            detail = "Off (default). On: saves the undecoded history records (hex) on this phone so they can be " +
                "reviewed offline; a full drain is a few MB. Nothing leaves the phone unless you share the file below.",
            checked = cfg.rawCapture,
            onCheckedChange = {
                OuraCadencePrefs.setRawCapture(ctx, it)
                cfg = OuraCadencePrefs.read(ctx)
            },
        )
        SettingsToggleRow(
            title = "Experimental: estimated hypnogram",
            detail = "Off (default). On: when the ring sends a sleep window but no sleep stages, the Oura Sleep " +
                "screen shows stages estimated on this phone from heart rate and motion. Not validated against " +
                "any reference and not the ring's own staging; it never feeds a score.",
            checked = cfg.estimatedHypnogram,
            onCheckedChange = {
                OuraCadencePrefs.setEstimatedHypnogram(ctx, it)
                cfg = OuraCadencePrefs.read(ctx)
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = {
                val ok = OuraSyncNow.requestSync()
                Toast.makeText(
                    ctx,
                    if (ok) "Asked the ring for a history pass" else "The ring is not connected",
                    Toast.LENGTH_SHORT,
                ).show()
            }) { Text("Sync now", style = NoopType.subhead, color = Palette.accent) }
            TextButton(onClick = {
                val ok = OuraSyncNow.requestFullReread()
                Toast.makeText(
                    ctx,
                    if (ok) "Re-read requested. A few days of history takes about 30-40 min: keep NOOP open and the screen on until the log says history caught up." else "The ring is not connected",
                    Toast.LENGTH_LONG,
                ).show()
            }) { Text("Re-read all", style = NoopType.subhead, color = Palette.accent) }
            TextButton(onClick = { shareRawCapture(ctx) }) {
                Text("Share raw capture", style = NoopType.subhead, color = Palette.accent)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("History sync interval", style = NoopType.subhead, color = Palette.textPrimary)
                Text(
                    "A pass also runs at every connect and when the app is opened. Default 3 h; applies at the next connect.",
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
            TextButton(onClick = {
                val next = INTERVAL_CHOICES_H.let { c ->
                    val cur = (cfg.historySyncIntervalMs / OuraCadenceConfig.HOUR_MS).toInt()
                    c[(c.indexOf(cur) + 1).mod(c.size)]
                }
                OuraCadencePrefs.setHistorySyncIntervalMs(ctx, next * OuraCadenceConfig.HOUR_MS)
                cfg = OuraCadencePrefs.read(ctx)
            }) {
                Text("${cfg.historySyncIntervalMs / OuraCadenceConfig.HOUR_MS} h", style = NoopType.mono, color = Palette.accent)
            }
        }
    }
}

private val INTERVAL_CHOICES_H = listOf(1, 3, 6, 12)

/** Copy the raw capture file(s) to the shared cache and open the share sheet. Nothing is sent anywhere else. */
private fun shareRawCapture(ctx: Context) {
    runCatching {
        val inputs = File(File(ctx.applicationContext.filesDir, "diagnostics"), "oura-hypno-inputs.json")
            .takeIf { it.length() > 0 }
        val files = OuraRawCapture.existingFiles(ctx).take(2) + listOfNotNull(inputs)
        if (files.isEmpty()) {
            Toast.makeText(ctx, "No raw capture yet. Turn the switch on, then run a sync.", Toast.LENGTH_LONG).show()
            return
        }
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val uris = ArrayList<android.net.Uri>()
        for (f in files) {
            val copy = File(dir, f.name).also { f.copyTo(it, overwrite = true) }
            uris.add(FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", copy))
        }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/octet-stream"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, "NOOP Oura raw capture")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Share raw capture").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        Toast.makeText(ctx, "Couldn't share the capture: ${it.message}", Toast.LENGTH_LONG).show()
    }
}
