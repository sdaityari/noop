package com.noop.findring

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.noop.R
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopTheme
import com.noop.ui.NoopType
import com.noop.ui.Palette

/** The prominent first card on Today. Static on purpose: opening the screen is what starts any Bluetooth work. */
@Composable
fun FindRingHomeCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    NoopCard(
        modifier = modifier
            .clip(RoundedCornerShape(Metrics.cardRadius))
            .clickable(role = Role.Button, onClick = onClick),
        tint = Palette.accent,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.NearMe, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(28.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.find_ring_title), style = NoopType.headline, color = Palette.textPrimary)
                Text(stringResource(R.string.find_ring_card_body), style = NoopType.subhead, color = Palette.textSecondary)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PreviewHomeCard() = NoopTheme { FindRingHomeCard(onClick = {}) }
