package com.noop.ble

import java.util.Calendar
import java.util.TimeZone

/**
 * How aggressively NOOP keeps the Oura ring's link busy. ONE place for every cadence knob that costs
 * phone or ring battery, each with a documented default. Pure (no Android types) so the decisions are
 * unit-testable without a ring; [OuraCadencePrefs] persists the user-visible subset.
 *
 * Why these defaults (2026-12-10 strap log, Ring 5 on a vivo): the history drain re-read the same backlog
 * from cursor 0 for 7.1 h of a 9.4 h window, live HR was re-armed every 15 s around the clock, and the
 * ring lost ~3.8 %/h. Swift suspends live HR when the screen is dark; Android had no such gate (#1546).
 */
enum class OuraLiveHrMode {
    /** Default. Live HR runs only while the app is on screen (plus a short grace), then is switched off. */
    WHEN_NEEDED,

    /** The pre-fix behaviour: hold the ring in daytime-HR mode whenever connected. Costs ring battery. */
    ALWAYS,
}

data class OuraCadenceConfig(
    /** Live HR policy. Default [OuraLiveHrMode.WHEN_NEEDED]. */
    val liveHrMode: OuraLiveHrMode = OuraLiveHrMode.WHEN_NEEDED,
    /** How long live HR stays on after NOOP leaves the foreground or the screen goes dark. Default 60 s. */
    val liveHrGraceMs: Long = DEFAULT_LIVE_HR_GRACE_MS,
    /** Periodic history sync while connected, in addition to the one at connect. Default 3 h. */
    val historySyncIntervalMs: Long = DEFAULT_HISTORY_SYNC_INTERVAL_MS,
    /** While a drain left a backlog behind, retry this soon instead of waiting a full interval. Default 5 min. */
    val backlogRetryMs: Long = DEFAULT_BACKLOG_RETRY_MS,
    /** Opening the app triggers a sync only if the last pass began at least this long ago. Default 15 min. */
    val foregroundSyncMinGapMs: Long = DEFAULT_FOREGROUND_SYNC_MIN_GAP_MS,
    /** First reconnect delay; doubles per consecutive failure. Default 3 s. */
    val reconnectBaseMs: Long = DEFAULT_RECONNECT_BASE_MS,
    /** Reconnect delay ceiling. Default 5 min (the shared WHOOP schedule caps at 60 s). */
    val reconnectCapMs: Long = DEFAULT_RECONNECT_CAP_MS,
    /** A link must stay streaming this long before the failure count resets. Default 60 s. */
    val stableLinkMs: Long = DEFAULT_STABLE_LINK_MS,
    /**
     * Advance the persisted history cursor from every anchored stored sample (parity with Swift), not only
     * from hypnogram bursts. Default ON; OFF restores the old behaviour in which a drain that never reaches
     * a sleep burst restarts from cursor 0 on every pass.
     */
    val advanceCursorFromStoredSamples: Boolean = true,
    /**
     * Log a per-pass tag histogram (every record tag the ring sent, with counts, payload lengths and which
     * tags NOOP could not decode) plus a per-pass detail line. Read-only; default ON because it is the
     * evidence that tells "the ring sent no sleep record" from "the ring sent one NOOP ignores".
     */
    val tagHistogramLogging: Boolean = true,
    /**
     * Send `flush_buffer` before history reads. Default ON (the behaviour before this switch, including the
     * connect-time A/B probe). OFF sends no flush and skips the probe, for isolating whether the flush
     * changes what the ring serves.
     */
    val sendFlushBuffer: Boolean = true,
    /**
     * Append every undecoded history record (hex) to an app-private JSONL file that the user can share for
     * offline review. Default OFF: it writes a few MB per full drain and is only needed for investigation.
     */
    val rawCapture: Boolean = false,
    /**
     * EXPERIMENTAL. Show an estimated hypnogram on the Oura Sleep screen for a night where the ring sent a
     * sleep window but no stages. Estimated on this phone from heart rate and motion, not validated, never
     * feeds a score. Default OFF.
     */
    val estimatedHypnogram: Boolean = false,
) {
    /** Clamp every field into a safe range so a corrupt pref can never produce a 0 ms loop. */
    fun sanitized(): OuraCadenceConfig = copy(
        liveHrGraceMs = liveHrGraceMs.coerceIn(0L, 30 * MINUTE_MS),
        historySyncIntervalMs = historySyncIntervalMs.coerceIn(15 * MINUTE_MS, 24 * HOUR_MS),
        backlogRetryMs = backlogRetryMs.coerceIn(MINUTE_MS, 6 * HOUR_MS),
        foregroundSyncMinGapMs = foregroundSyncMinGapMs.coerceIn(MINUTE_MS, 24 * HOUR_MS),
        reconnectBaseMs = reconnectBaseMs.coerceIn(1_000L, MINUTE_MS),
        reconnectCapMs = reconnectCapMs.coerceIn(reconnectBaseMs.coerceIn(1_000L, MINUTE_MS), HOUR_MS),
        stableLinkMs = stableLinkMs.coerceIn(5_000L, 30 * MINUTE_MS),
    )

    companion object {
        const val SECOND_MS = 1_000L
        const val MINUTE_MS = 60 * SECOND_MS
        const val HOUR_MS = 60 * MINUTE_MS
        const val DEFAULT_LIVE_HR_GRACE_MS = MINUTE_MS
        const val DEFAULT_HISTORY_SYNC_INTERVAL_MS = 3 * HOUR_MS
        const val DEFAULT_BACKLOG_RETRY_MS = 5 * MINUTE_MS
        const val DEFAULT_FOREGROUND_SYNC_MIN_GAP_MS = 15 * MINUTE_MS
        const val DEFAULT_RECONNECT_BASE_MS = 3 * SECOND_MS
        const val DEFAULT_RECONNECT_CAP_MS = 5 * MINUTE_MS
        const val DEFAULT_STABLE_LINK_MS = MINUTE_MS
    }
}

/** Capped exponential reconnect schedule for the Oura link: base, 2x base, 4x base ... up to the cap. */
object OuraReconnectPolicy {
    /** Delay before the [attempt]th consecutive reconnect (1-based). Never overflows for any attempt. */
    fun nextDelayMs(attempt: Int, config: OuraCadenceConfig): Long {
        val c = config.sanitized()
        if (attempt <= 1) return c.reconnectBaseMs.coerceAtMost(c.reconnectCapMs)
        // 2^30 * base overflows nothing in a Long, and anything past ~20 doublings is far above any cap.
        val shift = (attempt - 1).coerceAtMost(30)
        val raw = c.reconnectBaseMs * (1L shl shift)
        return raw.coerceAtMost(c.reconnectCapMs)
    }
}

/** When to run the next history sync pass. A pure function of the config and whether a backlog remains. */
object OuraSyncSchedule {
    /** Delay until the next periodic pass: the short retry while a backlog remains, else the full interval. */
    fun nextFetchDelayMs(config: OuraCadenceConfig, backlogPending: Boolean): Long {
        val c = config.sanitized()
        return if (backlogPending) minOf(c.backlogRetryMs, c.historySyncIntervalMs) else c.historySyncIntervalMs
    }

    /** Whether bringing the app to the foreground should start a pass now. [lastPassStartMs] null = never. */
    fun shouldSyncOnForeground(nowMs: Long, lastPassStartMs: Long?, config: OuraCadenceConfig): Boolean {
        val last = lastPassStartMs ?: return true
        return nowMs - last >= config.sanitized().foregroundSyncMinGapMs
    }
}

/** Whether the ring should be held in daytime-HR mode right now. One predicate, so no two gates disagree. */
object OuraLiveHrPolicy {
    /** "All day" pauses from this local hour until [SLEEP_PAUSE_END_HOUR], so the ring can record sleep. */
    const val SLEEP_PAUSE_START_HOUR = 22
    const val SLEEP_PAUSE_END_HOUR = 8

    /** Whether [nowMs] falls inside the overnight pause of the "all day" setting. */
    fun inSleepPause(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        val hour = Calendar.getInstance(zone).apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY)
        return hour >= SLEEP_PAUSE_START_HOUR || hour < SLEEP_PAUSE_END_HOUR
    }

    /**
     * @param screenOn the display is interactive.
     * @param foregroundActivities how many NOOP activities are started (>0 means NOOP is on screen).
     * @param backgroundedAtMs when NOOP last left the foreground or the screen last went dark; null if it has not.
     */
    fun wanted(
        config: OuraCadenceConfig,
        screenOn: Boolean,
        foregroundActivities: Int,
        backgroundedAtMs: Long?,
        nowMs: Long,
        zone: TimeZone = TimeZone.getDefault(),
    ): Boolean {
        val c = config.sanitized()
        if (c.liveHrMode == OuraLiveHrMode.ALWAYS && !inSleepPause(nowMs, zone)) return true
        if (screenOn && foregroundActivities > 0) return true
        val since = backgroundedAtMs ?: return false
        return nowMs - since < c.liveHrGraceMs
    }

    /** Milliseconds until [wanted] flips from true to false by grace expiry alone, or null if it will not. */
    fun msUntilGraceExpiry(
        config: OuraCadenceConfig,
        backgroundedAtMs: Long?,
        nowMs: Long,
        zone: TimeZone = TimeZone.getDefault(),
    ): Long? {
        val c = config.sanitized()
        if (c.liveHrMode == OuraLiveHrMode.ALWAYS && !inSleepPause(nowMs, zone)) return null
        val since = backgroundedAtMs ?: return null
        return (c.liveHrGraceMs - (nowMs - since)).coerceAtLeast(0L)
    }
}

/**
 * Whether a history pass sends `flush_buffer`, and whether it is the connect-time comparison ("probe") pass.
 * One pure function so the switch and the probe cannot disagree: with flush disabled there is no probe.
 */
object OuraFlushPolicy {
    /** [skipFlush] = do not send `28 01 00` on this pass; [probePass] = a flushed comparison pass should follow. */
    data class Plan(val skipFlush: Boolean, val probePass: Boolean)

    fun plan(sendFlushBuffer: Boolean, probePending: Boolean): Plan {
        val probe = probePending && sendFlushBuffer
        return Plan(skipFlush = probe || !sendFlushBuffer, probePass = probe)
    }
}
