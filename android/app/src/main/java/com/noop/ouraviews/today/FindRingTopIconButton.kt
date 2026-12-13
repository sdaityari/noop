package com.noop.ouraviews.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PinDrop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ui.Palette

/**
 * Compact header actions for Find my ring and manual sync. Both retain standard IconButton touch targets.
 *
 * Lives beside the ring home rather than in `findring/` so that package stays untouched: the classic
 * home still uses `FindRingHomeCard`.
 */
@Composable
fun FindRingTopIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onSync: (() -> Unit)? = null,
    syncing: Boolean = false,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (onSync != null) {
            IconButton(onClick = onSync, enabled = !syncing) {
                if (syncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = Palette.accent,
                    )
                } else {
                    Icon(
                        Icons.Filled.Sync,
                        contentDescription = stringResource(R.string.oura_home_sync),
                        tint = Palette.textSecondary,
                    )
                }
            }
        }
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Outlined.PinDrop,
                contentDescription = stringResource(R.string.find_ring_title),
                tint = Palette.textSecondary,
            )
        }
    }
}
