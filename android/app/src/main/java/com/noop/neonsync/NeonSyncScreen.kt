package com.noop.neonsync

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ui.NoopButton
import com.noop.ui.NoopButtonKind
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.ScreenScaffold
import com.noop.ui.SettingsCard
import com.noop.ui.SettingsToggleRow
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal fun neonFailureMessage(context: Context, failure: NeonFailure): String = context.getString(
    when (failure.kind) {
        NeonFailureKind.NO_NETWORK -> R.string.neon_fail_no_network
        NeonFailureKind.SERVER_BUSY -> R.string.neon_fail_server_busy
        NeonFailureKind.AUTH_REJECTED -> R.string.neon_fail_auth
        NeonFailureKind.PERMISSION_DENIED -> R.string.neon_fail_permission
        NeonFailureKind.SCHEMA_MISMATCH -> R.string.neon_fail_schema
        NeonFailureKind.REJECTED -> R.string.neon_fail_rejected
        NeonFailureKind.BAD_RESPONSE -> R.string.neon_fail_bad_response
        NeonFailureKind.BAD_CONFIG -> R.string.neon_fail_config
        NeonFailureKind.LOCAL_ERROR -> R.string.neon_fail_local
        NeonFailureKind.NO_BACKUP -> R.string.neon_fail_no_backup
    },
)

/** Experimental, explicit-consent surface for the opt-in Neon backup and restore. Everything is off by default. */
@Composable
fun NeonSyncScreen() {
    val context = LocalContext.current
    val settings = remember { NeonSyncSettings.from(context) }
    var snapshot by remember { mutableStateOf(settings.snapshot()) }
    var connectionText by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }

    // WorkManager runs outside this composition, so poll while visible (same approach as the push screen).
    LaunchedEffect(settings) {
        while (currentCoroutineContext().isActive) {
            snapshot = settings.snapshot()
            delay(750)
        }
    }

    ScreenScaffold(
        title = stringResource(R.string.neon_title),
        subtitle = stringResource(R.string.neon_subtitle),
    ) {
        SettingsCard(
            icon = Icons.Filled.CloudSync,
            title = stringResource(R.string.neon_disclosure_title),
            blurb = stringResource(R.string.neon_disclosure),
        ) {}

        SettingsCard(
            icon = Icons.Filled.CloudSync,
            title = stringResource(R.string.neon_connection_title),
            blurb = stringResource(R.string.neon_connection_detail),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = connectionText,
                    onValueChange = { connectionText = it; message = null },
                    label = {
                        Text(
                            snapshot.host?.let { stringResource(R.string.neon_connection_saved, it) }
                                ?: stringResource(R.string.neon_connection_field),
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    textStyle = NoopType.mono(13f),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Palette.textPrimary,
                        unfocusedTextColor = Palette.textPrimary,
                        focusedBorderColor = Palette.accent,
                        unfocusedBorderColor = Palette.hairline,
                        cursorColor = Palette.accent,
                        focusedContainerColor = Palette.surfaceInset,
                        unfocusedContainerColor = Palette.surfaceInset,
                    ),
                )
                message?.let { Text(it, style = NoopType.footnote, color = Palette.statusWarning) }
                NoopButton(
                    text = stringResource(R.string.neon_save),
                    kind = NoopButtonKind.Secondary,
                    fullWidth = true,
                    enabled = connectionText.isNotBlank(),
                    onClick = {
                        val problem = settings.saveConnection(connectionText)
                        message = when (problem) {
                            null -> context.getString(R.string.neon_saved)
                            NeonConnection.Problem.EMPTY -> context.getString(R.string.neon_problem_empty)
                            NeonConnection.Problem.NOT_A_CONNECTION_STRING -> context.getString(R.string.neon_problem_format)
                            NeonConnection.Problem.NOT_A_NEON_HOST -> context.getString(R.string.neon_problem_host)
                        }
                        if (problem == null) connectionText = ""
                        snapshot = settings.snapshot()
                    },
                )
                if (snapshot.hasConnection) {
                    NoopButton(
                        text = stringResource(R.string.neon_clear),
                        kind = NoopButtonKind.Secondary,
                        fullWidth = true,
                        onClick = {
                            settings.clearConnection()
                            NeonSyncScheduler.cancelDaily(context)
                            message = context.getString(R.string.neon_cleared)
                            snapshot = settings.snapshot()
                        },
                    )
                }
            }
        }

        SettingsCard(
            icon = Icons.Filled.CloudSync,
            title = stringResource(R.string.neon_backup_now),
            blurb = stringResource(R.string.neon_backup_now_detail),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsToggleRow(
                    title = stringResource(R.string.neon_enabled),
                    detail = stringResource(R.string.neon_enabled_detail),
                    checked = snapshot.enabled,
                    onCheckedChange = { requested ->
                        if (requested && settings.setEnabled(true)) {
                            NeonSyncScheduler.scheduleDaily(context)
                        } else {
                            settings.setEnabled(false)
                            NeonSyncScheduler.cancelDaily(context)
                        }
                        snapshot = settings.snapshot()
                    },
                )
                SettingsToggleRow(
                    title = stringResource(R.string.neon_location),
                    detail = stringResource(R.string.neon_location_detail),
                    checked = snapshot.includeLocation,
                    onCheckedChange = { settings.setIncludeLocation(it); snapshot = settings.snapshot() },
                )
                SettingsToggleRow(
                    title = stringResource(R.string.neon_raw),
                    detail = stringResource(R.string.neon_raw_detail),
                    checked = snapshot.includeRaw,
                    onCheckedChange = { settings.setIncludeRaw(it); snapshot = settings.snapshot() },
                )
                NoopButton(
                    text = stringResource(R.string.neon_backup_now),
                    kind = NoopButtonKind.Secondary,
                    fullWidth = true,
                    enabled = snapshot.ready && !snapshot.busy,
                    onClick = { NeonSyncScheduler.backupNow(context); snapshot = settings.snapshot() },
                )
            }
        }

        SettingsCard(
            icon = Icons.Filled.CloudSync,
            title = stringResource(R.string.neon_restore_title),
            blurb = stringResource(R.string.neon_restore_detail),
        ) {
            NoopButton(
                text = if (confirmRestore) stringResource(R.string.neon_restore_confirm)
                else stringResource(R.string.neon_restore),
                kind = NoopButtonKind.Secondary,
                fullWidth = true,
                enabled = snapshot.ready && !snapshot.busy,
                onClick = {
                    if (!confirmRestore) {
                        confirmRestore = true
                    } else {
                        confirmRestore = false
                        NeonSyncScheduler.restoreNow(context)
                        snapshot = settings.snapshot()
                    }
                },
            )
        }

        SettingsCard(
            icon = Icons.Filled.CloudSync,
            title = stringResource(R.string.neon_status_title),
            blurb = stringResource(R.string.neon_estimate_footer),
        ) {
            if (snapshot.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Palette.accent)
            val operation = stringResource(
                if (snapshot.operation == NeonSyncSettings.Operation.RESTORE) R.string.neon_op_restore else R.string.neon_op_backup,
            )
            val state = stringResource(
                when (snapshot.state) {
                    NeonSyncSettings.RunState.IDLE -> R.string.neon_state_idle
                    NeonSyncSettings.RunState.RUNNING -> R.string.neon_state_running
                    NeonSyncSettings.RunState.RETRYING -> R.string.neon_state_retrying
                    NeonSyncSettings.RunState.COMPLETE -> R.string.neon_state_complete
                    NeonSyncSettings.RunState.FAILED -> R.string.neon_state_failed
                },
            )
            Text(stringResource(R.string.neon_current_state, operation, state), style = NoopType.body, color = Palette.textPrimary)
            if (snapshot.busy) {
                Text(
                    stringResource(R.string.neon_progress, snapshot.rowsSoFar, snapshot.currentTable.orEmpty()),
                    style = NoopType.footnote,
                    color = Palette.textSecondary,
                )
            }
            val never = stringResource(R.string.neon_never)
            fun format(ms: Long?) = ms?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) } ?: never
            Text(stringResource(R.string.neon_last_backup, format(snapshot.lastBackupSuccessAt)), style = NoopType.body, color = Palette.textPrimary)
            if (snapshot.lastRestoreSuccessAt != null) {
                Text(stringResource(R.string.neon_last_restore, format(snapshot.lastRestoreSuccessAt)), style = NoopType.footnote, color = Palette.textSecondary)
            }
            if (snapshot.skippedRawBlobs > 0) {
                Text(stringResource(R.string.neon_skipped_raw, snapshot.skippedRawBlobs), style = NoopType.footnote, color = Palette.statusWarning)
            }
            snapshot.lastFailure?.let {
                Text(neonFailureMessage(context, it), style = NoopType.footnote, color = Palette.statusWarning)
            }
        }
    }
}
