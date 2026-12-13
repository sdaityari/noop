package com.noop.ouraviews.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.noop.ui.AutoSizeValue
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette

/**
 * A metric tile for the ring screens: icon + one-line label, the value with a smaller unit, an optional
 * caption, and the shared compact estimate badge when the number is derived on this phone rather than
 * measured. Replaces putting "(est.)" in labels, which wrapped labels onto two lines and made tile heights
 * uneven. Same height token and card as StatTile, so it sits in the same grids.
 */
@Composable
fun OuraTile(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    caption: String? = null,
    estimate: Boolean = false,
    iconTint: Color = Palette.textSecondary,
) {
    NoopCard(modifier = modifier.height(Metrics.tileHeight), padding = 14.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space6)) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(Metrics.iconSmall))
                Overline(label, modifier = Modifier.weight(1f, fill = false))
                if (estimate) OuraEstimateBadge(compact = true)
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                AutoSizeValue(
                    value,
                    style = NoopType.number(26f),
                    color = Palette.textPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (unit != null) {
                    Spacer(Modifier.width(Metrics.space4))
                    Text(
                        unit,
                        style = NoopType.footnote,
                        color = Palette.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
            if (caption != null) {
                Text(
                    caption,
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            }
        }
    }
}
