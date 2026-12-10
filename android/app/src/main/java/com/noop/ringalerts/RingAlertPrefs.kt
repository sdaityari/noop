package com.noop.ringalerts

import android.content.Context
import com.noop.ui.NoopPrefs

/**
 * The four ring-alert toggles plus the persisted once-only gates. Device-local display and behaviour
 * choices in the app's existing preferences file, deliberately NOT part of the `.noopbak` backup
 * whitelist (nothing crosses the platform-parity boundary, and they are meaningless on another phone).
 *
 * Defaults: low battery and no-sync on (cheap, rarely wrong), not-worn and out-of-range off (they can be
 * noisy until the wearer has seen how their own ring behaves).
 */
internal object RingAlertPrefs {
    const val KEY_LOW_BATTERY = "noop.ringAlert.lowBattery"
    const val KEY_NO_SYNC = "noop.ringAlert.noSync"
    const val KEY_NOT_WORN = "noop.ringAlert.notWorn"
    const val KEY_OUT_OF_RANGE = "noop.ringAlert.outOfRange"

    private const val KEY_LOW_ALERTED = "noop.ringAlert.lowAlerted"
    private const val KEY_NO_SYNC_FOR_TS = "noop.ringAlert.noSyncForTs"
    private const val KEY_NOT_WORN_DAY = "noop.ringAlert.notWornDay"

    private fun p(c: Context) = NoopPrefs.of(c)

    fun lowBattery(c: Context): Boolean = p(c).getBoolean(KEY_LOW_BATTERY, true)
    fun noSync(c: Context): Boolean = p(c).getBoolean(KEY_NO_SYNC, true)
    fun notWorn(c: Context): Boolean = p(c).getBoolean(KEY_NOT_WORN, false)
    fun outOfRange(c: Context): Boolean = p(c).getBoolean(KEY_OUT_OF_RANGE, false)

    fun set(c: Context, key: String, value: Boolean) {
        p(c).edit().putBoolean(key, value).apply()
    }

    fun lowAlerted(c: Context): Boolean = p(c).getBoolean(KEY_LOW_ALERTED, false)
    fun setLowAlerted(c: Context, v: Boolean) {
        p(c).edit().putBoolean(KEY_LOW_ALERTED, v).apply()
    }

    /** The last-data timestamp the no-sync alert already fired for, or null. */
    fun noSyncFor(c: Context): Long? =
        p(c).getLong(KEY_NO_SYNC_FOR_TS, 0L).takeIf { it != 0L }

    fun setNoSyncFor(c: Context, ts: Long) {
        p(c).edit().putLong(KEY_NO_SYNC_FOR_TS, ts).apply()
    }

    /** The local-day key the not-worn alert already fired for, or null. */
    fun notWornDay(c: Context): String? = p(c).getString(KEY_NOT_WORN_DAY, null)

    fun setNotWornDay(c: Context, day: String) {
        p(c).edit().putString(KEY_NOT_WORN_DAY, day).apply()
    }
}
