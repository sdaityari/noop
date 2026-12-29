package com.noop.ui

import com.noop.analytics.VitalBands

/**
 * Which vital tiles the Health tab shows when an Oura ring is the active device (fork polish).
 *
 * The ring supplies overnight resting HR and skin temperature, and its own per-night HRV (0x5D). It does NOT
 * supply respiratory rate (README "Oura ring support", docs/SCORING.md), so that tile stays on screen as a muted
 * "Not from ring" tile that can never carry a number, instead of silently vanishing or, worse, showing a
 * value derived from data the ring does not transmit. HRV carries a number only from the ring's own nightly
 * report ([forRing]'s `ringHrvByDay`), shown as an estimate with no in-range judgement; with none it is the
 * same placeholder as before. SpO₂ (calibrated, candidate and raw) is not shown
 * on this screen at all for a ring.
 *
 * Pure and Compose-free so it is unit-testable. Android-only (no Swift twin): a presentation decision with
 * no stored value or formula, like [RingCapabilityGate].
 */
internal object RingHealthVitals {

    const val NOT_FROM_RING_CAPTION = "Not from ring"

    /** Keys whose tile is a permanent placeholder for a ring. */
    private val NOT_FROM_RING_KEYS = setOf("hrv") // WHOOP-only, disabled: "resp"

    /** Display order: the two real readings first, then the two the ring cannot provide. */
    private val ORDER = listOf("rhr", "skin", "hrv") // WHOOP-only, disabled: "resp"

    fun isNotFromRing(key: String): Boolean = key in NOT_FROM_RING_KEYS

    /** [vitals] reduced and ordered for a ring. Unknown keys (every SpO₂ tile) are dropped. */
    fun forRing(
        vitals: List<Vital>,
        ringHrvByDay: Map<String, Double> = emptyMap(),
        dayKey: String? = null,
    ): List<Vital> {
        val byKey = vitals.associateBy { it.key }
        return ORDER.mapNotNull { key ->
            byKey[key]?.let {
                when {
                    key == "hrv" -> ringHrv(it, ringHrvByDay, dayKey) ?: placeholder(it)
                    isNotFromRing(key) -> placeholder(it)
                    else -> it
                }
            }
        }
    }

    const val RING_HRV_CAPTION = "Ring estimate"

    /**
     * The HRV tile from the ring's own nightly report: the night of [dayKey] (or the newest night when null),
     * with the change from the night before. No band, no sparkline from derived data, no in-range claim: the
     * ring's RMSSD is not comparable with population ranges or with another device's HRV. Null when that night
     * has no report.
     */
    internal fun ringHrv(base: Vital, byDay: Map<String, Double>, dayKey: String?): Vital? {
        val day = (if (dayKey != null) dayKey.takeIf { it in byDay } else byDay.keys.maxOrNull()) ?: return null
        val value = byDay[day] ?: return null
        val earlier = byDay.filterKeys { it < day }.toSortedMap()
        val previous = earlier.takeIf { it.isNotEmpty() }?.let { it[it.lastKey()] }
        val delta = previous?.let {
            val d = Math.round(value) - Math.round(it)
            "(" + (if (d >= 0) "+" else "-") + kotlin.math.abs(d) + ")"
        }
        return base.copy(
            value = value,
            deltaText = delta,
            readingDay = day,
            asOfLabel = asOfLabel(day),
            rangeCaption = null,
            missingCaption = RING_HRV_CAPTION,
            banding = VitalBands.Result(VitalBands.Band.NO_DATA, VitalBands.Basis.POPULATION, 0),
            sparkline = byDay.toSortedMap().values.toList().takeLast(14),
            isEstimate = false,
            caveat = null,
            secondary = null,
        )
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
