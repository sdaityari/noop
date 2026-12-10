package com.noop.ouraviews.trends

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraCard
import com.noop.ouraviews.common.OuraNotFromRingRow
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ui.DataPendingNote
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopPrefs
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.ScreenScaffold

/*
 * OuraTrendsUi.kt — the frame and small controls the Trends, SpO2 and Insights screens share: a scaffold
 * without a day selector (these screens look back over a range, not at one day), a scrollable pill row,
 * the "not available from ring" footnote and the link card the Oura Today screen shows.
 */

/** Scaffold, state handling and footer; [content] runs only when [status] is READY. */
@Composable
fun OuraPlainScaffold(
    title: String,
    status: OuraScreenStatus,
    modifier: Modifier = Modifier,
    emptyContent: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    ScreenScaffold(title = title, modifier = modifier) {
        com.noop.ouraviews.common.OuraEstimateBadge()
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
                    title = stringResource(R.string.oura_tr_no_data_title),
                    body = stringResource(R.string.oura_tr_no_data_body),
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

/** A horizontally scrolling row of single-select pills, for option sets too long for a segmented control. */
@Composable
fun <T> OuraPillRow(
    items: List<T>,
    selection: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
    ) {
        items.forEach { item ->
            val selected = item == selection
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) Palette.accent else Palette.surfaceInset)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(item) })
                    .padding(horizontal = Metrics.space14, vertical = Metrics.space8),
            ) {
                Text(
                    label(item),
                    style = NoopType.subhead,
                    color = if (selected) Palette.surfaceBase else Palette.textPrimary,
                )
            }
        }
    }
}

/** Signals the ring can never supply, shown once at the foot of a screen so absence reads as a hardware limit. */
@Composable
fun OuraNotFromRingFootnote() {
    OuraCard(stringResource(R.string.oura_d_nfr_title)) {
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_hrv), stringResource(R.string.oura_d_nfr_hrv_reason))
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_resp), stringResource(R.string.oura_d_nfr_resp_reason))
        OuraNotFromRingRow(stringResource(R.string.oura_d_nfr_steps), stringResource(R.string.oura_d_nfr_steps_reason))
    }
}

/** Reads the Settings toggle itself, then shows [OuraMoreLinks]. */
@Composable
fun OuraMoreLinksHost(onTrends: () -> Unit, onInsights: () -> Unit, onSpo2: () -> Unit) {
    val context = LocalContext.current
    val spo2On by NoopPrefs.spo2CandidateDisplayFlow(context)
        .collectAsStateWithLifecycle(initialValue = NoopPrefs.spo2CandidateDisplay(context))
    OuraMoreLinks(showSpo2 = spo2On, onTrends = onTrends, onInsights = onInsights, onSpo2 = onSpo2)
}

/** Stateless link card. The Blood Oxygen row exists only while its Settings toggle is on. */
@Composable
fun OuraMoreLinks(showSpo2: Boolean, onTrends: () -> Unit, onInsights: () -> Unit, onSpo2: () -> Unit) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
            LinkRow(stringResource(R.string.oura_tr_title), onTrends)
            LinkRow(stringResource(R.string.oura_ins_title), onInsights)
            if (showSpo2) LinkRow(stringResource(R.string.oura_spo2_title), onSpo2)
        }
    }
}

@Composable
private fun LinkRow(title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = Metrics.space12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.textTertiary)
    }
}

/** A captioned footnote shared by the three screens. */
@Composable
fun OuraEstimateCaption() {
    OuraCaption(stringResource(R.string.oura_tr_estimate_note))
}
