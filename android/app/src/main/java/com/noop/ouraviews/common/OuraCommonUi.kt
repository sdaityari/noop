package com.noop.ouraviews.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ouraviews.today.RingLinkUi
import com.noop.ouraviews.today.RingWearUi
import com.noop.ui.DataPendingNote
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette
import com.noop.ui.ScreenScaffold
import com.noop.ui.StatePill
import com.noop.ui.StrandTone

/*
 * OuraCommonUi.kt — the frame every Oura detail screen shares: day selector, ring chip, empty and error
 * states, "not available from ring" rows, info sheet and the data-source footer.
 */

/** Scaffold plus the shared header, state handling and footer; [content] runs only when READY. */
@Composable
fun OuraDetailScaffold(
    title: String,
    status: OuraScreenStatus,
    nav: DayNavUi,
    ring: RingChipUi,
    onOlderDay: () -> Unit,
    onNewerDay: () -> Unit,
    modifier: Modifier = Modifier,
    emptyContent: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    ScreenScaffold(title = title, modifier = modifier) {
        OuraEstimateBadge()
        if (status != OuraScreenStatus.LOADING) {
            DaySelector(nav, onOlderDay, onNewerDay)
            RingChip(ring)
        }
        when (status) {
            OuraScreenStatus.LOADING -> Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Palette.accent)
            }

            OuraScreenStatus.ERROR -> DataPendingNote(
                title = stringResource(R.string.oura_d_error_title),
                body = stringResource(R.string.oura_d_error_body),
            )

            OuraScreenStatus.NO_DATA -> {
                DataPendingNote(
                    title = stringResource(R.string.oura_d_no_data_title),
                    body = stringResource(R.string.oura_d_no_data_body),
                )
                emptyContent()
            }

            OuraScreenStatus.READY -> content()
        }
        Text(
            stringResource(R.string.oura_d_footer),
            style = NoopType.footnote,
            color = Palette.textTertiary,
            modifier = Modifier.fillMaxWidth().padding(bottom = Metrics.space24),
        )
    }
}

@Composable
private fun DaySelector(nav: DayNavUi, onOlder: () -> Unit, onNewer: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = onOlder, enabled = nav.canGoOlder) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.oura_d_prev_day),
                tint = if (nav.canGoOlder) Palette.accent else Palette.textTertiary,
            )
        }
        Text(nav.dateLabel, style = NoopType.headline, color = Palette.textPrimary)
        IconButton(onClick = onNewer, enabled = nav.canGoNewer) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.oura_d_next_day),
                tint = if (nav.canGoNewer) Palette.accent else Palette.textTertiary,
            )
        }
    }
}

@Composable
private fun RingChip(ring: RingChipUi) {
    val link = stringResource(
        when (ring.link) {
            RingLinkUi.CONNECTED -> R.string.oura_d_ring_connected
            RingLinkUi.CONNECTING -> R.string.oura_d_ring_connecting
            RingLinkUi.DISCONNECTED -> R.string.oura_d_ring_disconnected
        },
    )
    val parts = mutableListOf(link)
    ring.batteryPct?.let { parts.add(stringResource(R.string.oura_d_percent, it)) }
    when (ring.wear) {
        RingWearUi.WORN -> parts.add(stringResource(R.string.oura_d_wear_worn))
        RingWearUi.CHARGING -> parts.add(stringResource(R.string.oura_d_wear_charging))
        RingWearUi.OFF -> parts.add(stringResource(R.string.oura_d_wear_off))
        RingWearUi.UNKNOWN -> Unit
    }
    StatePill(
        title = parts.joinToString(" · "),
        tone = if (ring.link == RingLinkUi.CONNECTED) StrandTone.Positive else StrandTone.Neutral,
    )
}

/** A card with an overline title and evenly spaced rows. */
@Composable
fun OuraCard(title: String, content: @Composable () -> Unit) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Overline(title)
            content()
        }
    }
}

@Composable
fun OuraValueRow(name: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
        Text(value, style = NoopType.subhead, color = Palette.textSecondary)
    }
}

@Composable
fun OuraCaption(text: String) {
    Text(text, style = NoopType.footnote, color = Palette.textTertiary)
}

/** A signal the ring can never supply. Shown, not hidden, so absence reads as a hardware limit. */
@Composable
fun OuraNotFromRingRow(name: String, reason: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
        Row {
            Text(name, style = NoopType.body, color = Palette.textTertiary, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.oura_d_nfr_value), style = NoopType.subhead, color = Palette.textTertiary)
        }
        OuraCaption(reason)
    }
}

/** Title row with an info button. */
@Composable
fun OuraInfoHeader(title: String, onInfo: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Overline(title, modifier = Modifier.weight(1f))
        IconButton(onClick = onInfo) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = stringResource(R.string.oura_d_info),
                tint = Palette.textSecondary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OuraInfoSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Palette.surfaceRaised) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Metrics.space24).padding(bottom = Metrics.space24),
            verticalArrangement = Arrangement.spacedBy(Metrics.space12),
        ) {
            Text(title, style = NoopType.headline, color = Palette.textPrimary)
            content()
        }
    }
}
