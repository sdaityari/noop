package com.noop.findring

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ui.Metrics
import com.noop.ui.Palette

/** The localized name of a [Strength] band. */
@Composable
fun Strength.label(): String = stringResource(
    when (this) {
        Strength.VERY_STRONG -> R.string.find_ring_signal_very_strong
        Strength.STRONG -> R.string.find_ring_signal_strong
        Strength.WEAK -> R.string.find_ring_signal_weak
    },
)

/** Band colour from the design-system status tokens (no hard-coded colours). */
fun Strength.tint(): Color = when (this) {
    Strength.VERY_STRONG -> Palette.statusPositive
    Strength.STRONG -> Palette.accent
    Strength.WEAK -> Palette.statusWarning
}

/**
 * A segmented signal-strength bar: [FindRingConfig.BAR_SEGMENTS] segments, the first
 * `strength.segments` filled. Reusable and stateless. [dimmed] greys it for a stale reading.
 */
@Composable
fun SignalStrengthBar(
    strength: Strength,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
) {
    val label = strength.label()
    val description = stringResource(
        R.string.find_ring_signal_bars_desc, label, strength.segments, FindRingConfig.BAR_SEGMENTS,
    )
    val tint = strength.tint()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = description }
            .alpha(if (dimmed) 0.4f else 1f),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(FindRingConfig.BAR_SEGMENTS) { index ->
            Segment(filled = index < strength.segments, tint = tint)
        }
    }
}

@Composable
private fun RowScope.Segment(filled: Boolean, tint: Color) {
    Box(
        Modifier
            .weight(1f)
            .height(Metrics.segmentBarHeight)
            .clip(RoundedCornerShape(Metrics.cornerSm / 2))
            .background(if (filled) tint else Palette.hairline),
    )
}
