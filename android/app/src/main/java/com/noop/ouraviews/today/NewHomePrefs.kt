package com.noop.ouraviews.today

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.noop.R
import com.noop.ui.NoopPrefs
import com.noop.ui.SettingsRowDivider
import com.noop.ui.SettingsToggleRow

/**
 * The "New home" flag. When ON (the default) an active Oura ring opens the ring-first Today screen; turning
 * it OFF brings back the original NOOP home. It only chooses which home an Oura ring gets, so every other
 * strap is unaffected whatever it is set to. Kept in its own file and in the app's existing preferences
 * file; it is a device-local display choice and is deliberately NOT part of the `.noopbak` backup whitelist.
 */
object NewHomePrefs {
    const val KEY_NEW_HOME = "noop.newHome"

    /** Default ON: a fresh install, or one that has never touched the setting, gets the new home. */
    fun enabled(context: Context): Boolean = NoopPrefs.of(context).getBoolean(KEY_NEW_HOME, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        NoopPrefs.of(context).edit().putBoolean(KEY_NEW_HOME, enabled).apply()
    }
}

/** The Settings row (divider + toggle). One call site in Settings keeps that shared file's edit tiny. */
@Composable
fun NewHomeSettingRow() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(NewHomePrefs.enabled(context)) }
    SettingsRowDivider()
    SettingsToggleRow(
        title = stringResource(R.string.oura_today_setting_title),
        detail = stringResource(R.string.oura_today_setting_detail),
        checked = on,
        onCheckedChange = {
            on = it
            NewHomePrefs.setEnabled(context, it)
        },
    )
}
