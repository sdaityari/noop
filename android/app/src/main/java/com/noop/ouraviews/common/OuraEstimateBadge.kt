package com.noop.ouraviews.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ui.Metrics
import com.noop.ui.NoopType
import com.noop.ui.Palette

/**
 * Opens the About / Methods page. Provided once above the nav host (see AppRoot); null where no host
 * provides it (previews, tests), in which case the badge is shown but is not tappable.
 */
val LocalOpenOuraMethods = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * The one "this is an on-device estimate" marker every ring screen shows under its title, so the
 * treatment is the same everywhere. Tapping it opens the About / Methods page. [compact] shrinks it to an
 * "est." chip for use beside a single value or ring.
 * Android-only (no Swift twin): the ring-first screens exist on Android only.
 */
@Composable
fun OuraEstimateBadge(modifier: Modifier = Modifier, compact: Boolean = false) {
    val open = LocalOpenOuraMethods.current
    val description = stringResource(R.string.ring_est_badge_desc)
    Row(
        modifier = modifier
            .background(Palette.surfaceInset, RoundedCornerShape(Metrics.cornerPill))
            .let { if (open != null) it.clickable(onClick = open) else it }
            .semantics { contentDescription = description }
            .padding(horizontal = if (compact) Metrics.space6 else Metrics.space12, vertical = if (compact) Metrics.space6 else Metrics.space6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Metrics.space6),
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(14.dp))
        // The compact chip is the icon alone: the word "est." beside the glyph said the same thing twice.
        // It keeps the full description for screen readers and still opens Methods on tap.
        if (!compact) {
            Text(
                stringResource(R.string.ring_est_badge),
                style = NoopType.footnote,
                color = Palette.textSecondary,
            )
        }
    }
}
