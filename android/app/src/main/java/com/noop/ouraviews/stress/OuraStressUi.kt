package com.noop.ouraviews.stress

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.analytics.oura.RingStress
import com.noop.ouraviews.common.OuraCaption
import com.noop.ouraviews.common.OuraValueRow
import com.noop.ui.Metrics
import com.noop.ui.Palette

/*
 * OuraStressUi.kt — the stress factor rows shared by the home card and the details screen. All three factors
 * are always listed, so a missing one reads as missing. A bar is strain: longer is worse.
 */

@Composable
fun StressFactorRows(result: RingStress.Result?, onClick: ((RingStress.Key) -> Unit)? = null) {
    RingStress.Key.entries.forEach { key ->
        val c = result?.components?.firstOrNull { it.key == key }
        Column(
            modifier = Modifier.fillMaxWidth().then(
                if (onClick != null) Modifier.clickable(role = Role.Button) { onClick(key) } else Modifier,
            ),
            verticalArrangement = Arrangement.spacedBy(Metrics.space6),
        ) {
            OuraValueRow(stringResource(stressFactorRes(key)), c?.stress?.toString() ?: stringResource(R.string.oura_d_no_data))
            val shape = RoundedCornerShape(Metrics.cornerXs)
            Box(Modifier.fillMaxWidth().height(4.dp).clip(shape).background(Palette.surfaceInset)) {
                if (c != null) {
                    Box(Modifier.fillMaxWidth(c.stress / 100f).fillMaxHeight().clip(shape).background(Palette.stressColor))
                }
            }
            c?.let { OuraCaption(it.detail) }
            // Say which filter left too little calm heart rate, not just "No data".
            val calm = result?.calm
            if (c == null && key == RingStress.Key.HEART_RATE && calm != null && calm.epochs < RingStress.MIN_CALM_EPOCHS) {
                OuraCaption(
                    stringResource(
                        R.string.oura_stress_calm_short,
                        calm.epochs, RingStress.MIN_CALM_EPOCHS, calm.withHr, calm.asleep, calm.moving,
                    ),
                )
            }
        }
    }
}

@StringRes
fun stressFactorRes(key: RingStress.Key): Int = when (key) {
    RingStress.Key.HRV -> R.string.oura_stress_comp_hrv
    RingStress.Key.HEART_RATE -> R.string.oura_stress_comp_hr
    RingStress.Key.SLEEP -> R.string.oura_stress_comp_sleep
}

@StringRes
fun stressLevelRes(level: RingStress.Level): Int = when (level) {
    RingStress.Level.RELAXED -> R.string.oura_stress_level_relaxed
    RingStress.Level.STEADY -> R.string.oura_stress_level_steady
    RingStress.Level.ELEVATED -> R.string.oura_stress_level_elevated
    RingStress.Level.HIGH -> R.string.oura_stress_level_high
}
