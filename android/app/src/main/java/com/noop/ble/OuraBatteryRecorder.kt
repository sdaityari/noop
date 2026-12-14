package com.noop.ble

import com.noop.data.BatterySample

/*
 * OuraBatteryRecorder.kt — keeps a once-an-hour history of the ring's charge so the Battery trend has
 * something to draw. The Oura stream mapping deliberately drops battery readings (a reading is a command
 * reply with no ring timestamp), so nothing was stored. A row here is stamped with the phone's clock at the
 * moment the ring answered: when we read it, not a guessed ring time. An hour with no reading (ring off the
 * link) simply has no row; nothing is filled in. Android-only.
 */

/** Decides which readings become rows: at most one per [intervalSec]. Pure, so it is unit tested. */
class OuraBatterySampler(private val intervalSec: Long = 3_600L, private val slackSec: Long = 120L) {
    private var lastSec: Long? = null

    /** True when a reading at [nowSec] should be stored; remembers it if so. The slack keeps a poll that fires a few seconds early from skipping a whole hour. */
    @Synchronized
    fun accept(nowSec: Long): Boolean {
        val last = lastSec
        if (last != null && nowSec - last < intervalSec - slackSec) return false
        lastSec = nowSec
        return true
    }
}

class OuraBatteryRecorder(
    private val deviceId: String,
    private val insert: (List<BatterySample>) -> Unit,
    private val isCharging: () -> Boolean,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val sampler: OuraBatterySampler = OuraBatterySampler(),
) {
    /** A fresh reading from the ring (0..100). Stored if an hour has passed since the last stored one. */
    fun onReading(percent: Int) {
        if (percent !in 0..100) return
        val ts = nowSec()
        if (!sampler.accept(ts)) return
        insert(listOf(BatterySample(deviceId, ts, percent.toDouble(), null, if (isCharging()) true else null)))
    }

    companion object {
        const val POLL_INTERVAL_MS = 3_600_000L
    }
}
