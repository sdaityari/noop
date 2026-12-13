package com.noop.findring

/** Which way the ring's signal is moving, from the newest reading against the recent average. */
enum class ProximityTrend { CLOSER, FARTHER, STEADY }

/** A change of at least this many dB between the latest reading and the average counts as movement. */
const val PROXIMITY_TREND_THRESHOLD_DB = 3

/**
 * Pure trend: `rssi - averageRssi >= 3` is [ProximityTrend.CLOSER] (stronger than lately), `<= -3` is
 * [ProximityTrend.FARTHER], anything between is [ProximityTrend.STEADY]. Android-only (the ring-first
 * screens have no Swift twin).
 */
fun proximityTrend(rssi: Int, averageRssi: Int): ProximityTrend {
    val delta = rssi - averageRssi
    return when {
        delta >= PROXIMITY_TREND_THRESHOLD_DB -> ProximityTrend.CLOSER
        delta <= -PROXIMITY_TREND_THRESHOLD_DB -> ProximityTrend.FARTHER
        else -> ProximityTrend.STEADY
    }
}
