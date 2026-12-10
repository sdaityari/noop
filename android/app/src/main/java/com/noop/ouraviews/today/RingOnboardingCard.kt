package com.noop.ouraviews.today

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.noop.R
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.NoopPrefs
import com.noop.ui.Palette

/**
 * First-run explainer for ring users: what the ring provides, what it cannot, and that every score is an
 * on-device estimate. Dismissed once with "Got it" and then gone; it can be brought back from the About /
 * Methods page. Local, device-only state in the app's existing preferences file, deliberately NOT part of
 * the `.noopbak` backup whitelist (it is meaningless on another phone).
 *
 * Android-only (no Swift twin): the ring-first home exists on Android only (docs/OURA_VIEWS_SPEC.md).
 */
object RingOnboardingPrefs {
    const val KEY_SEEN = "noop.ringOnboardingSeen"

    fun seen(context: Context): Boolean = NoopPrefs.of(context).getBoolean(KEY_SEEN, false)

    fun setSeen(context: Context, seen: Boolean) {
        NoopPrefs.of(context).edit().putBoolean(KEY_SEEN, seen).apply()
    }
}

/**
 * Shown above the status content on the ring home until dismissed. Pass [onOpenMethods] to add a link to
 * the About / Methods page; null leaves the link out.
 */
@Composable
fun RingOnboardingCard(
    modifier: Modifier = Modifier,
    onOpenMethods: (() -> Unit)? = com.noop.ouraviews.common.LocalOpenOuraMethods.current,
) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(!RingOnboardingPrefs.seen(context)) }
    if (!visible) return

    NoopCard(modifier = modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Text(stringResource(R.string.ring_onb_title), style = NoopType.headline, color = Palette.textPrimary)
            Text(stringResource(R.string.ring_onb_intro), style = NoopType.subhead, color = Palette.textSecondary)
            Section(R.string.ring_onb_gives_title, R.string.ring_onb_gives_body)
            Section(R.string.ring_onb_cant_title, R.string.ring_onb_cant_body)
            Section(R.string.ring_onb_est_title, R.string.ring_onb_est_body)
            if (onOpenMethods != null) {
                TextButton(onClick = onOpenMethods) { Text(stringResource(R.string.ring_onb_methods)) }
            }
            TextButton(
                onClick = {
                    RingOnboardingPrefs.setSeen(context, true)
                    visible = false
                },
            ) { Text(stringResource(R.string.ring_onb_dismiss)) }
        }
    }
}

@Composable
private fun Section(titleRes: Int, bodyRes: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
        Overline(stringResource(titleRes))
        Text(stringResource(bodyRes), style = NoopType.footnote, color = Palette.textSecondary)
    }
}
