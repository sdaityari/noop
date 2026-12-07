package com.noop.findring

/**
 * Every tunable of the Find my ring feature in one place, so a threshold is changed here and nowhere
 * else. All values are plain constants: nothing is read from a preference, nothing is learned.
 *
 * The strength thresholds are the starting point of the feature spec. Real-world BLE RSSI varies a lot
 * by phone antenna, ring orientation and body position, so expect to tune them after a walk-away test.
 */
object FindRingConfig {

    // MARK: Strength bands (dBm, higher = closer). A reading >= the band's minimum falls in that band.

    /** At or above this the ring is very close: "Very strong". */
    const val VERY_STRONG_MIN_DBM = -60

    /** At or above this (and below [VERY_STRONG_MIN_DBM]) the signal is "Strong"; anything lower is "Weak". */
    const val STRONG_MIN_DBM = -75

    // MARK: Signal bar

    /** Segments in the signal bar. */
    const val BAR_SEGMENTS = 4

    /** Lit segments per band. Weak keeps one lit so a present-but-faint signal never reads as "no signal". */
    const val SEGMENTS_VERY_STRONG = 4
    const val SEGMENTS_STRONG = 3
    const val SEGMENTS_WEAK = 1

    // MARK: Sampling

    /** Samples in the moving average that steadies the displayed value. */
    const val SMOOTHING_WINDOW = 5

    /** How often a connected link is asked for RSSI while the screen is open. */
    const val POLL_INTERVAL_MS = 1_500L

    /** A reading outside this range is not a signal measurement and is ignored (127 is "not available"). */
    const val MIN_VALID_DBM = -127
    const val MAX_VALID_DBM = -1

    /** If no reading arrives for this long, the displayed value is stale and the bar is greyed out. */
    const val STALE_AFTER_MS = 6_000L

    // MARK: Nearby search

    /** How long "Search nearby" scans for the bonded ring's advertisement. */
    const val SCAN_DURATION_MS = 10_000L

    // MARK: Last-seen location

    /** Records kept besides the latest one. The table therefore holds at most [HISTORY_LIMIT] + 1 rows. */
    const val HISTORY_LIMIT = 20

    /** A cached fix younger than this is used straight away on a disconnect, so the capture is prompt. */
    const val FRESH_FIX_MAX_AGE_MS = 2 * 60_000L

    /** How long a disconnect waits for a brand-new fix before settling for the cached one. */
    const val LOCATION_TIMEOUT_MS = 5_000L
}
