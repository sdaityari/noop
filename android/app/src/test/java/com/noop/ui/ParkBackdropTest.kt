package com.noop.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParkBackdropTest {
    @Test fun offHasNoScene() = assertNull(sceneFor(ParkMode.OFF, 20_000))

    @Test fun fixedModesIgnoreTheDay() {
        assertEquals(ParkScene.ZION, sceneFor(ParkMode.ZION, 1))
        assertEquals(ParkScene.OLYMPIC, sceneFor(ParkMode.OLYMPIC, 2))
        assertEquals(ParkScene.ARCHES, sceneFor(ParkMode.ARCHES, 3))
    }

    @Test fun autoRotatesDailyThroughEveryScene() {
        val seen = (0L until 3L).map { sceneFor(ParkMode.AUTO, 20_000 + it) }
        assertEquals(ParkScene.entries.toSet(), seen.toSet())
        assertEquals(sceneFor(ParkMode.AUTO, 20_000), sceneFor(ParkMode.AUTO, 20_003))
    }

    @Test fun autoSurvivesNegativeDays() {
        // floorMod, not %: a pre-1970 day must still land on a scene rather than a negative index.
        assertEquals(ParkScene.entries[2], sceneFor(ParkMode.AUTO, -1))
    }

    @Test fun parseModeFallsBackToAuto() {
        assertEquals(ParkMode.AUTO, ParkBackdropStore.parseMode(null))
        assertEquals(ParkMode.AUTO, ParkBackdropStore.parseMode("nonsense"))
        assertEquals(ParkMode.OFF, ParkBackdropStore.parseMode("OFF"))
    }
}
