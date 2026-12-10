package com.noop.ouraviews.methods

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.noop.R
import com.noop.analytics.oura.ScoringConfig
import com.noop.ouraviews.today.RingOnboardingPrefs
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette
import com.noop.ui.ScreenScaffold

/** Full text of the scoring doc. Opened only when the user taps the link; NOOP itself makes no request. */
internal const val SCORING_DOC_URL = "https://github.com/sdaityari/noop/blob/main/docs/SCORING.md"

/**
 * About these scores: the single place that explains how each ring score is made, what goes in, what is
 * never shown, and the known limits. Summarises docs/SCORING.md in the app's own locales.
 * Android-only (no Swift twin), like the scoring package (docs/SCORING.md "Parity").
 */
@Composable
fun OuraMethodsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    ScreenScaffold(title = stringResource(R.string.ring_methods_title), modifier = modifier) {
        Text(stringResource(R.string.ring_methods_intro), style = NoopType.subhead, color = Palette.textSecondary)
        MethodsCard(R.string.ring_methods_data_title, R.string.ring_methods_data_body)
        MethodsCard(R.string.ring_methods_sleep_title, R.string.ring_methods_sleep_body)
        MethodsCard(R.string.ring_methods_temp_title, R.string.ring_methods_temp_body)
        MethodsCard(R.string.ring_methods_rhr_title, R.string.ring_methods_rhr_body)
        MethodsCard(R.string.ring_methods_act_title, R.string.ring_methods_act_body)
        MethodsCard(R.string.ring_methods_ready_title, R.string.ring_methods_ready_body)
        MethodsCard(R.string.ring_methods_limits_title, R.string.ring_methods_limits_body)
        Text(
            stringResource(R.string.ring_methods_version, ScoringConfig.VERSION),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
            TextButton(onClick = {
                // Explicit, user-initiated only: the browser makes the request, not NOOP.
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SCORING_DOC_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(stringResource(R.string.ring_methods_full_doc)) }
            Text(stringResource(R.string.ring_methods_full_doc_note), style = NoopType.footnote, color = Palette.textTertiary)
            TextButton(onClick = { RingOnboardingPrefs.setSeen(context, false) }) {
                Text(stringResource(R.string.ring_methods_show_intro))
            }
        }
    }
}

@Composable
private fun MethodsCard(titleRes: Int, bodyRes: Int) {
    NoopCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space6)) {
            Overline(stringResource(titleRes))
            Text(stringResource(bodyRes), style = NoopType.body, color = Palette.textPrimary)
        }
    }
}
