package com.noop.ui

/**
 * Which screens an Oura ring user should not see (fork polish, item 1).
 *
 * A ring cannot supply what these screens are built on (live strap HR and its biofeedback loops, HRV
 * driven stress, the strap's haptic alarm, WHOOP 4.0 step calibration, the HRV-gated Charge reads), so
 * showing them to a ring user only produces empty or misleading pages. They are HIDDEN, never deleted:
 * every route stays registered in the nav graph and every screen's code is untouched, so upstream merges
 * stay trivial and flipping the active device back to a strap brings everything back.
 *
 * Pure and Compose-free so the decision is unit-testable. The device check itself (is the active device
 * an Oura ring) is made by the caller with `DeviceBrandCatalog.isOura`, the same check the Today route
 * uses, so the two cannot disagree about whether a ring is active.
 *
 * Android-only (no Swift twin): this is a navigation decision with no stored value or formula, and the
 * fork's ring views exist on Android only (docs/OURA_VIEWS_SPEC.md).
 */
internal object RingCapabilityGate {

    /** Routes of the strap-only screens. Built from [Destination] so a renamed route cannot drift. */
    val STRAP_ONLY_ROUTES: Set<String> = setOf(
        Destination.Live.route,
        Destination.Intervals.route,
        Destination.Breathe.route,
        Destination.Stress.route,
        Destination.SmartAlarm.route,
        Destination.StepsCalibration.route,
        Destination.CoupledView.route,
        Destination.Intelligence.route,
    )

    /** True when [route] must not be shown because a ring is the active device. */
    fun isHidden(
        route: String?,
        ringActive: Boolean,
        strapOnlyRoutes: Set<String> = STRAP_ONLY_ROUTES,
    ): Boolean = ringActive && route != null && route in strapOnlyRoutes

    /**
     * [groups] with the hidden destinations removed and any group left empty dropped. Group headers are the
     * persistence key of the More page's open/closed state, so they are never rewritten here.
     */
    fun visibleGroups(
        groups: List<DrawerGroup>,
        ringActive: Boolean,
        strapOnlyRoutes: Set<String> = STRAP_ONLY_ROUTES,
    ): List<DrawerGroup> {
        if (!ringActive) return groups
        return groups.mapNotNull { group ->
            val items = group.items.filterNot { isHidden(it.route, ringActive, strapOnlyRoutes) }
            if (items.isEmpty()) null else group.copy(items = items)
        }
    }
}
