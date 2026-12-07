package com.noop.findring

/** How strong the ring's signal is, in the three bands the UI names. Higher segments = closer. */
enum class Strength(val segments: Int) {
    VERY_STRONG(FindRingConfig.SEGMENTS_VERY_STRONG),
    STRONG(FindRingConfig.SEGMENTS_STRONG),
    WEAK(FindRingConfig.SEGMENTS_WEAK),
}

/**
 * Pure mapping from an RSSI reading (dBm) to a [Strength] band, using only [FindRingConfig]:
 * `>= -60` Very strong, `-61..-75` Strong, below `-75` Weak. No smoothing here; feed it the smoothed
 * value from [RssiSmoother].
 */
fun rssiToStrength(rssi: Int): Strength = when {
    rssi >= FindRingConfig.VERY_STRONG_MIN_DBM -> Strength.VERY_STRONG
    rssi >= FindRingConfig.STRONG_MIN_DBM -> Strength.STRONG
    else -> Strength.WEAK
}

/** True when [rssi] is a plausible measurement rather than a stack's "no reading" placeholder. */
fun isUsableRssi(rssi: Int): Boolean = rssi in FindRingConfig.MIN_VALID_DBM..FindRingConfig.MAX_VALID_DBM

/**
 * Fixed-window moving average over the most recent RSSI samples, to stop the bar flickering.
 * Unusable readings are dropped without disturbing the window. The average is rounded to the nearest
 * dBm. Not thread-safe: own it from one coroutine.
 */
class RssiSmoother(private val window: Int = FindRingConfig.SMOOTHING_WINDOW) {

    init {
        require(window >= 1) { "window must be >= 1" }
    }

    private val samples = ArrayDeque<Int>()

    /** Add [rssi] and return the smoothed value, or null when it was unusable and the window is empty. */
    @Synchronized
    fun add(rssi: Int): Int? {
        if (isUsableRssi(rssi)) {
            samples.addLast(rssi)
            while (samples.size > window) samples.removeFirst()
        }
        return current()
    }

    /** The current smoothed value, or null when no usable sample has been added since the last [reset]. */
    @Synchronized
    fun current(): Int? =
        if (samples.isEmpty()) null else Math.round(samples.sum().toDouble() / samples.size).toInt()

    /** Forget every sample, e.g. when the link drops, so a stale value never seeds the next reading. */
    @Synchronized
    fun reset() = samples.clear()
}
