package com.noop.ringalerts

import com.noop.notif.BatteryAlertPolicy
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Every tunable of the ring alerts in one place. Plain constants: nothing is learned, nothing is read from
 * the network. The ring alerts are local notifications only and each one is user-toggleable.
 *
 * Android-only (no Swift twin): the fork's ring features exist on Android only (docs/OURA_VIEWS_SPEC.md,
 * docs/SCORING.md). The low-battery rule reuses [BatteryAlertPolicy] unchanged, so it cannot drift from it.
 */
internal object RingAlertConfig {
    /** Warn when nothing has been banked from the ring for this long. */
    const val NO_SYNC_AFTER_SEC = 24L * 60L * 60L

    /** Warn when a link that was up has stayed down this long. */
    const val OUT_OF_RANGE_MINUTES = 30L

    /** The "night" the not-worn check inspects: local 20:00 yesterday to local 10:00 today. */
    const val NIGHT_START_HOUR = 20
    const val NIGHT_END_HOUR = 10

    /** Fewer overnight heart-rate samples than this (and no sleep session) reads as "no overnight data". */
    const val MIN_OVERNIGHT_HR_SAMPLES = 30

    /** Wait this long after the night window closes, so a morning history drain can finish first. */
    const val NOT_WORN_SETTLE_SEC = 30L * 60L

    /** Stop offering the not-worn warning this long after the window closes; later it is just noise. */
    const val NOT_WORN_LATEST_SEC = 8L * 60L * 60L

    /** A timestamp this far ahead of the clock is a clock problem, not data. */
    const val CLOCK_SKEW_SEC = 5L * 60L

    /** Show the reading's age in the low-battery text once it is at least this old. */
    const val SHOW_AGE_AFTER_SEC = 60L * 60L
}

/** The local-time window the not-worn check inspects, plus the key that makes it fire once per morning. */
internal data class OvernightWindow(val startTs: Long, val endTs: Long, val dayKey: String)

/** Link state of the ring as the out-of-range watcher sees it. */
internal enum class RingLink { UP, DOWN, NOT_RING }

/**
 * Pure decisions behind the four ring alerts, so each is JVM-testable with no Android, clock or database.
 * The persisted gates (`lowAlerted`, `alertedForTs`, `alertedDayKey`) are passed in and returned, so a
 * decision is a deterministic function of its inputs and survives process death.
 */
internal object RingAlertPolicy {

    // MARK: Low battery

    data class LowBattery(val fire: Boolean, val newLowAlerted: Boolean)

    /** Reuses [BatteryAlertPolicy] (15% threshold, 25% re-arm, once per discharge) and ignores its "full" half. */
    fun lowBattery(pct: Int?, charging: Boolean?, lowAlerted: Boolean): LowBattery {
        if (pct == null) return LowBattery(fire = false, newLowAlerted = lowAlerted)
        val d = BatteryAlertPolicy.evaluate(pct, charging, lowAlerted, fullAlerted = true)
        return LowBattery(fire = d.fireLow, newLowAlerted = d.newLowAlerted)
    }

    // MARK: No sync

    data class NoSync(val fire: Boolean, val ageSeconds: Long)

    private val NO_FIRE = NoSync(fire = false, ageSeconds = 0L)

    /**
     * The newest moment anything was banked from the ring: its latest battery row or heart-rate sample.
     * A timestamp from the future is ignored rather than trusted.
     */
    fun lastDataTs(batteryTs: Long?, hrTs: Long?, nowSec: Long): Long? =
        listOfNotNull(batteryTs, hrTs)
            .filter { it <= nowSec + RingAlertConfig.CLOCK_SKEW_SEC }
            .maxOrNull()

    /**
     * Fire once per silent stretch. [alertedForTs] is keyed on the last-data timestamp, so a ring that
     * stays silent is announced once, and a later silence (after fresh data arrived) is a new event.
     */
    fun noSync(
        lastDataTs: Long?,
        nowSec: Long,
        alertedForTs: Long?,
        afterSec: Long = RingAlertConfig.NO_SYNC_AFTER_SEC,
    ): NoSync {
        if (lastDataTs == null) return NO_FIRE
        val age = nowSec - lastDataTs
        if (age < 0L) return NO_FIRE
        if (age < afterSec) return NO_FIRE
        if (alertedForTs == lastDataTs) return NO_FIRE
        return NoSync(fire = true, ageSeconds = age)
    }

    // MARK: Not worn overnight

    /**
     * The night window that ended this morning in [zone], or null before 10:00 local. Built with Calendar
     * field arithmetic rather than a fixed 86,400 s, so a 23 or 25 hour day (DST) cannot shift it.
     */
    fun overnightWindow(nowSec: Long, zone: TimeZone): OvernightWindow? {
        val end = Calendar.getInstance(zone).apply {
            timeInMillis = nowSec * 1000L
            set(Calendar.HOUR_OF_DAY, RingAlertConfig.NIGHT_END_HOUR)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (nowSec * 1000L < end.timeInMillis) return null
        val start = (end.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, RingAlertConfig.NIGHT_START_HOUR)
        }
        // Locale.ROOT so the key always uses ASCII digits, whatever the phone's language.
        val key = String.format(
            Locale.ROOT, "%04d-%02d-%02d",
            end.get(Calendar.YEAR), end.get(Calendar.MONTH) + 1, end.get(Calendar.DAY_OF_MONTH),
        )
        return OvernightWindow(start.timeInMillis / 1000L, end.timeInMillis / 1000L, key)
    }

    /**
     * True when the ring was heard from AFTER the night ended yet banked no overnight data at all.
     *
     * This states only what the data shows: nothing overnight. It does not claim the ring was off the
     * finger, because wear is not stored historically and a missed sync looks the same. A ring that has not
     * been heard from since the night ended is left to the no-sync alert instead.
     */
    fun notWorn(
        window: OvernightWindow,
        nowSec: Long,
        lastDataTs: Long?,
        hasSleepSession: Boolean,
        overnightHrSamples: Int,
        alertedDayKey: String?,
    ): Boolean {
        if (nowSec < window.endTs + RingAlertConfig.NOT_WORN_SETTLE_SEC) return false
        if (nowSec > window.endTs + RingAlertConfig.NOT_WORN_LATEST_SEC) return false
        val last = lastDataTs ?: return false
        if (last < window.endTs) return false
        if (last > nowSec + RingAlertConfig.CLOCK_SKEW_SEC) return false
        if (hasSleepSession) return false
        if (overnightHrSamples >= RingAlertConfig.MIN_OVERNIGHT_HR_SAMPLES) return false
        return alertedDayKey != window.dayKey
    }

    // MARK: Out of range

    /** Map the two inputs to a link state. Only a ring that is the active device can be out of range. */
    fun linkState(activeIsRing: Boolean, authenticated: Boolean): RingLink = when {
        !activeIsRing -> RingLink.NOT_RING
        authenticated -> RingLink.UP
        else -> RingLink.DOWN
    }

    /** True only for a link that WAS up and has gone down: a ring never reached is not "out of range". */
    fun startsDownTimer(previous: RingLink, now: RingLink): Boolean =
        previous == RingLink.UP && now == RingLink.DOWN

    /** Milliseconds still to wait before warning, given when the link went down. Never negative. */
    fun outOfRangeDelayMs(
        downSinceMs: Long,
        nowMs: Long,
        thresholdMinutes: Long = RingAlertConfig.OUT_OF_RANGE_MINUTES,
    ): Long = maxOf(0L, downSinceMs + thresholdMinutes * 60_000L - nowMs)
}
