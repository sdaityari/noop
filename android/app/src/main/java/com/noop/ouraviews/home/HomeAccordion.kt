package com.noop.ouraviews.home

import com.noop.ouraviews.today.TodayRingKind

/*
 * HomeAccordion.kt — the open/closed logic of the three ring sections on the Today screen. Pure, so it is
 * unit tested without Compose: at most one section is open, tapping the open ring closes it, tapping
 * another ring switches. Nothing is open on launch.
 */

/** Which ring section is open, or none. The saved form is [code], an Int that survives rotation. */
data class RingAccordionState(val open: TodayRingKind? = null) {

    fun isOpen(kind: TodayRingKind): Boolean = open == kind

    /** The state after the ring for [kind] is tapped. */
    fun onTap(kind: TodayRingKind): RingAccordionState =
        if (open == kind) RingAccordionState(null) else RingAccordionState(kind)

    /** [NONE] while collapsed, otherwise the open ring's ordinal. */
    val code: Int get() = open?.ordinal ?: NONE

    companion object {
        const val NONE = -1

        /** Anything that is not a valid ordinal restores to collapsed. */
        fun fromCode(code: Int): RingAccordionState =
            RingAccordionState(TodayRingKind.entries.getOrNull(code))
    }
}
