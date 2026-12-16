package com.noop.ui

import com.noop.analytics.VitalBands

/**
 * Which vital tiles the Health tab shows when an Oura ring is the active device (fork polish).
 *
 * The ring supplies overnight resting HR and skin temperature. It does NOT supply HRV or respiratory
 * rate (README "Oura ring support", docs/SCORING.md), so those two stay on screen as muted
 * "Not from ring" tiles that can never carry a number, instead of silently vanishing or, worse, showing a
 * value derived from data the ring does not transmit. SpO₂ (calibrated, candidate and raw) is not shown
 * on this screen at all for a ring.
 *
 * Pure and Compose-free so it is unit-testable. Android-only (no Swift twin): a presentation decision with
 * no stored value or formula, like [RingCapabilityGate].
 */
internal object RingHealthVitals {

    const val NOT_FROM_RING_CAPTION = "Not from ring"

    /** Keys whose tile is a permanent placeholder for a ring. */
    private val NOT_FROM_RING_KEYS = setOf("hrv", "resp")

    /** Display order: the two real readings first, then the two the ring cannot provide. */
    private val ORDER = listOf("rhr", "skin", "hrv", "resp")

    fun isNotFromRing(key: String): Boolean = key in NOT_FROM_RING_KEYS

    /** [vitals] reduced and ordered for a ring. Unknown keys (every SpO₂ tile) are dropped. */
    fun forRing(vitals: List<Vital>): List<Vital> {
        val byKey = vitals.associateBy { it.key }
        return ORDER.mapNotNull { key ->
            byKey[key]?.let { if (isNotFromRing(key)) placeholder(it) else it }
        }
    }

    /** [v] stripped of every value-bearing field so no stale or derived number can leak through. */
    private fun placeholder(v: Vital): Vital = v.copy(
        value = null,
        deltaText = null,
        readingDay = null,
        asOfLabel = null,
        rangeCaption = null,
        missingCaption = NOT_FROM_RING_CAPTION,
        banding = VitalBands.Result(VitalBands.Band.NO_DATA, VitalBands.Basis.POPULATION, 0),
        sparkline = emptyList(),
        isEstimate = false,
        caveat = null,
        secondary = null,
    )
}
