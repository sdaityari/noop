package com.noop.ouraviews.today

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.noop.R
import com.noop.ui.Palette

/**
 * A quiet "Find my ring" entry for the ring home's header (top right), replacing the full-width card
 * there. The destination is unchanged; only the entry point shrinks. It reuses the existing localized
 * "Find my ring" string as its accessibility label, and the IconButton keeps the standard 48 dp touch
 * target, so the visible icon can be small without being hard to hit.
 *
 * Lives beside the ring home rather than in `findring/` so that package stays untouched: the classic
 * home still uses `FindRingHomeCard`.
 */
@Composable
fun FindRingTopIconButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            imageVector = Icons.Filled.NearMe,
            contentDescription = stringResource(R.string.find_ring_title),
            tint = Palette.textSecondary,
        )
    }
}
