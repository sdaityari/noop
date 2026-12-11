package com.noop.ble

/**
 * Lightweight in-memory counters for the Oura link, shown in Settings > Diagnostics and printed once per
 * sync pass in the strap log. They answer "is NOOP the reason the battery drains?" without adb:
 * connects/hour, DB writes/hour, sync passes, live-HR commands/hour.
 *
 * In-memory only (nothing is written to disk, nothing leaves the device): the counters reset when the
 * process is killed, and [Snapshot.sinceMs] says when they started.
 */
enum class OuraLinkEvent(val label: String) {
    CONNECT("Connect attempts"),
    DISCONNECT("Disconnects"),
    DB_WRITE("Database writes"),
    SYNC_PASS("History sync passes"),
    LIVE_HR_WRITE("Live-HR commands sent"),
}

/** Sliding one-hour window of event times plus a lifetime total. Not thread-safe by itself. */
class OuraRateWindow(private val windowMs: Long = HOUR_MS, private val maxEntries: Int = 20_000) {
    private val times = ArrayDeque<Long>()
    var total: Long = 0
        private set

    fun record(nowMs: Long) {
        total += 1
        times.addLast(nowMs)
        if (times.size > maxEntries) times.removeFirst()
        trim(nowMs)
    }

    /** Events inside the window ending at [nowMs]. */
    fun countInWindow(nowMs: Long): Int {
        trim(nowMs)
        return times.size
    }

    private fun trim(nowMs: Long) {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    }

    companion object {
        const val HOUR_MS = 3_600_000L
    }
}

class OuraLinkStatsCounters(private val startedAtMs: Long) {
    private val windows = OuraLinkEvent.values().associateWith { OuraRateWindow() }

    class Row(val event: OuraLinkEvent, val lastHour: Int, val perHour: Double?, val total: Long)
    class Snapshot(val sinceMs: Long, val uptimeMs: Long, val rows: List<Row>)

    @Synchronized
    fun record(event: OuraLinkEvent, nowMs: Long) {
        windows.getValue(event).record(nowMs)
    }

    /**
     * [Row.perHour] is the last-hour count scaled to a full hour once the process has been counting for at
     * least [MIN_RATE_UPTIME_MS]; before that it is null rather than a misleading extrapolation.
     */
    @Synchronized
    fun snapshot(nowMs: Long): Snapshot {
        val uptime = (nowMs - startedAtMs).coerceAtLeast(0L)
        val rows = OuraLinkEvent.values().map { e ->
            val w = windows.getValue(e)
            val n = w.countInWindow(nowMs)
            val rate = if (uptime >= MIN_RATE_UPTIME_MS) {
                n * (OuraRateWindow.HOUR_MS.toDouble() / minOf(uptime, OuraRateWindow.HOUR_MS))
            } else null
            Row(e, n, rate, w.total)
        }
        return Snapshot(startedAtMs, uptime, rows)
    }

    /** One strap-log line: counts in the last hour and lifetime totals, no addresses or payloads. */
    fun logLine(nowMs: Long): String {
        val s = snapshot(nowMs)
        val parts = s.rows.joinToString(", ") { "${it.event.name.lowercase()} ${it.lastHour}/h (total ${it.total})" }
        return "Oura: link stats (up ${s.uptimeMs / 60_000} min) - $parts"
    }

    companion object {
        const val MIN_RATE_UPTIME_MS = 5 * 60_000L
    }
}

/** Process-wide instance the BLE layer records into and the Diagnostics card reads. */
object OuraLinkStats {
    private val counters = OuraLinkStatsCounters(System.currentTimeMillis())

    fun record(event: OuraLinkEvent, nowMs: Long = System.currentTimeMillis()) = counters.record(event, nowMs)
    fun snapshot(nowMs: Long = System.currentTimeMillis()) = counters.snapshot(nowMs)
    fun logLine(nowMs: Long = System.currentTimeMillis()) = counters.logLine(nowMs)
}
