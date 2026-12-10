package com.noop.ringalerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Palette
import com.noop.ui.SettingsRowDivider
import com.noop.ui.SettingsToggleRow

/**
 * The ring alerts settings: four local, user-toggleable notifications. Shown on the Notifications screen
 * only while an Oura ring is the active device. SharedPreferences is not reactive, so each switch mirrors
 * into local state and writes straight through, the idiom the rest of Settings uses.
 */
@Composable
fun RingAlertsSettingsCard() {
    val context = LocalContext.current
    var low by remember { mutableStateOf(RingAlertPrefs.lowBattery(context)) }
    var sync by remember { mutableStateOf(RingAlertPrefs.noSync(context)) }
    var worn by remember { mutableStateOf(RingAlertPrefs.notWorn(context)) }
    var range by remember { mutableStateOf(RingAlertPrefs.outOfRange(context)) }

    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.ring_alert_card_title), style = NoopType.headline, color = Palette.textPrimary)
            Text(stringResource(R.string.ring_alert_card_blurb), style = NoopType.footnote, color = Palette.textTertiary)
            SettingsToggleRow(
                title = stringResource(R.string.ring_alert_low_battery_title),
                detail = stringResource(R.string.ring_alert_low_battery_detail),
                checked = low,
                onCheckedChange = {
                    low = it
                    RingAlertPrefs.set(context, RingAlertPrefs.KEY_LOW_BATTERY, it)
                },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = stringResource(R.string.ring_alert_no_sync_title),
                detail = stringResource(R.string.ring_alert_no_sync_detail),
                checked = sync,
                onCheckedChange = {
                    sync = it
                    RingAlertPrefs.set(context, RingAlertPrefs.KEY_NO_SYNC, it)
                },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = stringResource(R.string.ring_alert_not_worn_title),
                detail = stringResource(R.string.ring_alert_not_worn_detail),
                checked = worn,
                onCheckedChange = {
                    worn = it
                    RingAlertPrefs.set(context, RingAlertPrefs.KEY_NOT_WORN, it)
                },
            )
            SettingsRowDivider()
            SettingsToggleRow(
                title = stringResource(R.string.ring_alert_out_of_range_title),
                detail = stringResource(R.string.ring_alert_out_of_range_detail, RingAlertConfig.OUT_OF_RANGE_MINUTES.toInt()),
                checked = range,
                onCheckedChange = {
                    range = it
                    RingAlertPrefs.set(context, RingAlertPrefs.KEY_OUT_OF_RANGE, it)
                    RingRangeWatcher.sync(context)
                },
            )
        }
    }
}
