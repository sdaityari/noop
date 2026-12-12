package com.noop.ble

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences-backed store for the user-visible subset of [OuraCadenceConfig]. A separate file from
 * the Room database on purpose: no migration, and nothing here crosses the `.noopbak` boundary. Every read
 * is sanitised, so a corrupt value falls back to the documented default instead of looping.
 */
object OuraCadencePrefs {
    private const val FILE_NAME = "noop_oura_cadence"
    private const val KEY_LIVE_HR_ALWAYS = "live_hr_always"
    private const val KEY_SYNC_INTERVAL_MS = "history_sync_interval_ms"
    private const val KEY_ADVANCE_CURSOR = "advance_cursor_from_stored"
    private const val KEY_TAG_HISTOGRAM = "tag_histogram_logging"
    private const val KEY_SEND_FLUSH = "send_flush_buffer"
    private const val KEY_RAW_CAPTURE = "raw_capture"
    private const val KEY_ESTIMATED_HYPNOGRAM = "estimated_hypnogram"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun read(ctx: Context): OuraCadenceConfig {
        val d = OuraCadenceConfig()
        return runCatching {
            val p = prefs(ctx)
            OuraCadenceConfig(
                liveHrMode = if (p.getBoolean(KEY_LIVE_HR_ALWAYS, false)) OuraLiveHrMode.ALWAYS else OuraLiveHrMode.WHEN_NEEDED,
                historySyncIntervalMs = p.getLong(KEY_SYNC_INTERVAL_MS, d.historySyncIntervalMs),
                advanceCursorFromStoredSamples = p.getBoolean(KEY_ADVANCE_CURSOR, d.advanceCursorFromStoredSamples),
                tagHistogramLogging = p.getBoolean(KEY_TAG_HISTOGRAM, d.tagHistogramLogging),
                sendFlushBuffer = p.getBoolean(KEY_SEND_FLUSH, d.sendFlushBuffer),
                rawCapture = p.getBoolean(KEY_RAW_CAPTURE, d.rawCapture),
                estimatedHypnogram = p.getBoolean(KEY_ESTIMATED_HYPNOGRAM, d.estimatedHypnogram),
            ).sanitized()
        }.getOrDefault(d)
    }

    fun setLiveHrAlways(ctx: Context, always: Boolean) {
        runCatching { prefs(ctx).edit().putBoolean(KEY_LIVE_HR_ALWAYS, always).apply() }
    }

    fun setHistorySyncIntervalMs(ctx: Context, ms: Long) {
        runCatching { prefs(ctx).edit().putLong(KEY_SYNC_INTERVAL_MS, ms).apply() }
    }

    fun setAdvanceCursorFromStoredSamples(ctx: Context, on: Boolean) {
        runCatching { prefs(ctx).edit().putBoolean(KEY_ADVANCE_CURSOR, on).apply() }
    }

    fun setTagHistogramLogging(ctx: Context, on: Boolean) {
        runCatching { prefs(ctx).edit().putBoolean(KEY_TAG_HISTOGRAM, on).apply() }
    }

    fun setSendFlushBuffer(ctx: Context, on: Boolean) {
        runCatching { prefs(ctx).edit().putBoolean(KEY_SEND_FLUSH, on).apply() }
    }

    fun setRawCapture(ctx: Context, on: Boolean) {
        runCatching { prefs(ctx).edit().putBoolean(KEY_RAW_CAPTURE, on).apply() }
    }

    fun setEstimatedHypnogram(ctx: Context, on: Boolean) {
        runCatching { prefs(ctx).edit().putBoolean(KEY_ESTIMATED_HYPNOGRAM, on).apply() }
    }
}
