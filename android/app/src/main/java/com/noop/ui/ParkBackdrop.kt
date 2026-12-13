package com.noop.ui

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.noop.R
import java.time.LocalDate

/*
 * ParkBackdrop.kt — built-in national-park scenes drawn behind the ring-first screens (Today, Sleep,
 * Find my ring), in the spirit of the Oura app's landscape backgrounds.
 *
 * The scenes are ORIGINAL stylised vector artwork (res/drawable/bg_park_*.xml), not photographs: they are
 * a few KB each, scale to any screen, and need no network or licence. To use a real photo instead, drop
 * it into the app as a custom background (Settings), which takes priority over these.
 *
 * Android-only, device-local (a plain SharedPreferences file, NOT NoopPrefs and NOT in the .noopbak
 * whitelist), so there is no Swift twin and no backup contract to keep.
 */

enum class ParkScene(@DrawableRes val res: Int, @StringRes val label: Int) {
    ZION(R.drawable.bg_park_zion, R.string.park_zion),
    OLYMPIC(R.drawable.bg_park_olympic, R.string.park_olympic),
    ARCHES(R.drawable.bg_park_arches, R.string.park_arches),
}

enum class ParkMode { AUTO, ZION, OLYMPIC, ARCHES, OFF }

/** The scene to draw for [mode] on [epochDay] (days since 1970-01-01, local). Null means no park scene.
 *  AUTO rotates through every scene once per day, so the screens change daily without a setting. */
fun sceneFor(mode: ParkMode, epochDay: Long): ParkScene? = when (mode) {
    ParkMode.OFF -> null
    ParkMode.ZION -> ParkScene.ZION
    ParkMode.OLYMPIC -> ParkScene.OLYMPIC
    ParkMode.ARCHES -> ParkScene.ARCHES
    ParkMode.AUTO -> ParkScene.entries[Math.floorMod(epochDay, ParkScene.entries.size.toLong()).toInt()]
}

/** The chosen [ParkMode], snapshot-backed so every ring screen re-draws live when Settings changes it. */
object ParkBackdropStore {
    private const val PREFS = "noop_park_backdrop"
    private const val KEY_MODE = "mode"

    var mode by mutableStateOf(ParkMode.AUTO)
        private set

    internal fun parseMode(raw: String?): ParkMode = ParkMode.entries.firstOrNull { it.name == raw } ?: ParkMode.AUTO

    fun load(ctx: Context) {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = parseMode(prefs.getString(KEY_MODE, null))
    }

    fun setMode(ctx: Context, newMode: ParkMode) {
        mode = newMode
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, newMode.name).apply()
    }
}

/** The scene, full-bleed, with a scrim that settles into [Palette.surfaceBase] so the lower screen (where
 *  the cards live) is calm. The scrim is stronger on the light theme so cards stay legible. */
@Composable
fun ParkBackdrop(modifier: Modifier = Modifier) {
    val epochDay = remember { LocalDate.now().toEpochDay() }
    val scene = sceneFor(ParkBackdropStore.mode, epochDay) ?: return
    val base = Palette.surfaceBase
    val light = Palette.isLight
    Box(modifier = modifier.fillMaxSize().clearAndSetSemantics {}) { // decorative — hidden from TalkBack
        Image(
            painter = painterResource(scene.res),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to base.copy(alpha = if (light) 0.45f else 0.05f),
                    0.55f to base.copy(alpha = if (light) 0.75f else 0.25f),
                    1f to base,
                ),
            ),
        )
    }
}

/** The `topBackground` slot for the ring screens: custom image > park scene > none. */
fun ouraBackdropSlot(): (@Composable () -> Unit)? = when {
    BackgroundImageStore.isActive -> { { BackgroundImageBackdrop() } }
    ParkBackdropStore.mode != ParkMode.OFF -> { { ParkBackdrop() } }
    else -> null
}

/** `fullBleedBackground` for the same precedence: either backdrop fills the whole scroll area. */
fun ouraBackdropFullBleed(): Boolean = BackgroundImageStore.isActive || ParkBackdropStore.mode != ParkMode.OFF
