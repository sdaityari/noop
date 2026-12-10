package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RingCapabilityGate]: strap-only screens are hidden for a ring and untouched for every other device. */
class RingCapabilityGateTest {

    @Test
    fun ringHidesEveryStrapOnlyRoute() {
        for (route in RingCapabilityGate.STRAP_ONLY_ROUTES) {
            assertTrue("$route should be hidden for a ring", RingCapabilityGate.isHidden(route, ringActive = true))
        }
        // The documented list, spelled out so a silent removal from the set fails here.
        for (d in listOf(
            Destination.Live, Destination.Intervals, Destination.Breathe, Destination.Stress,
            Destination.SmartAlarm, Destination.StepsCalibration, Destination.CoupledView,
            Destination.Intelligence,
        )) {
            assertTrue(d.route, RingCapabilityGate.isHidden(d.route, ringActive = true))
        }
    }

    @Test
    fun nothingIsHiddenWithoutARing() {
        for (route in RingCapabilityGate.STRAP_ONLY_ROUTES) {
            assertFalse(RingCapabilityGate.isHidden(route, ringActive = false))
        }
    }

    @Test
    fun ringKeepsSharedAndRingScreens() {
        for (d in listOf(
            Destination.Today, Destination.Sleep, Destination.Trends, Destination.Workouts,
            Destination.Settings, Destination.Notifications, Destination.FindRing,
            Destination.OuraReadiness, Destination.More,
        )) {
            assertFalse(d.route, RingCapabilityGate.isHidden(d.route, ringActive = true))
        }
        assertFalse(RingCapabilityGate.isHidden(null, ringActive = true))
    }

    @Test
    fun visibleGroupsIsIdentityWithoutARing() {
        assertSame(drawerGroups, RingCapabilityGate.visibleGroups(drawerGroups, ringActive = false))
    }

    @Test
    fun visibleGroupsDropsOnlyHiddenItemsAndKeepsHeaders() {
        val shown = RingCapabilityGate.visibleGroups(drawerGroups, ringActive = true)
        val routes = shown.flatMap { g -> g.items.map { it.route } }
        assertTrue(routes.none { it in RingCapabilityGate.STRAP_ONLY_ROUTES })
        // Headers are the persistence key of the More page: unchanged and in the same order.
        assertEquals(drawerGroups.map { it.header }, shown.map { it.header })
        // Nothing but strap-only items was removed.
        val before = drawerGroups.flatMap { g -> g.items.map { it.route } }
        assertEquals(before.filter { it !in RingCapabilityGate.STRAP_ONLY_ROUTES }, routes)
    }

    @Test
    fun aGroupLeftEmptyIsDropped() {
        val only = listOf(DrawerGroup("X", 0, listOf(Destination.Live, Destination.Stress), defaultExpanded = true))
        assertTrue(RingCapabilityGate.visibleGroups(only, ringActive = true).isEmpty())
    }
}
