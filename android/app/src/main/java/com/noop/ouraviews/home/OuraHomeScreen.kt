package com.noop.ouraviews.home

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.BluetoothSearching
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.vector.ImageVector
import com.noop.ouraviews.common.OuraEstimateBadge
import com.noop.ouraviews.common.OuraTile
import com.noop.ouraviews.trends.TrendMetric
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.analytics.oura.OuraScoreState
import com.noop.ouraviews.common.OuraSeriesChart
import com.noop.ouraviews.stress.StressFactorRows
import com.noop.ouraviews.stress.stressLevelRes
import com.noop.ouraviews.today.ActivityFactKey
import com.noop.ouraviews.today.ActivityRows
import com.noop.ouraviews.today.ContributorRows
import com.noop.ouraviews.today.OuraTodayUiState
import com.noop.ouraviews.today.NotFromRingCard
import com.noop.ouraviews.today.TodayFooter
import com.noop.ouraviews.today.TodayRingKind
import com.noop.ouraviews.today.TodayRingUi
import com.noop.ouraviews.today.batteryText
import com.noop.ouraviews.today.durationText
import com.noop.ouraviews.today.linkText
import com.noop.ouraviews.today.ringColor
import com.noop.ouraviews.today.ringNameRes
import com.noop.ouraviews.today.signed
import com.noop.ouraviews.today.wearText
import com.noop.ouraviews.trends.OuraPillRow
import com.noop.ui.GlowRing
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette
import com.noop.ui.StatTile
import com.noop.ui.TemperatureUnit
import com.noop.ui.UnitFormatter
import com.noop.ui.rememberReduceMotion
import kotlin.math.abs

/*
 * OuraHomeScreen.kt — the body of the redesigned Today screen: three rings that expand inline, the Find my
 * ring card and Sync button, the "Right now" tiles and the stacked trends with one shared range row.
 *
 * Stateless apart from two pieces of UI-only state kept here: which ring section is open (saved as an Int,
 * so it survives rotation and returning from the background) and the estimate-info dialog. Tokens only.
 * Every score is an on-device estimate; HRV, respiratory rate and step totals are never shown as numbers.
 */

private const val NO_VALUE = "—"

@Composable
private fun bpm(v: Int): String = stringResource(R.string.oura_today_bpm, v)

@Composable
fun OuraHomeBlock(
    state: OuraTodayUiState,
    home: OuraHomeUiState,
    tempUnit: TemperatureUnit,
    nowMs: Long,
    onSelectRange: (HomeRange) -> Unit,
    onPullToSync: () -> Unit,
    onOpenFindRing: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenReadiness: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenHeartRate: () -> Unit,
    onOpenTemperature: () -> Unit,
    moreContent: @Composable () -> Unit = {},
    /** Collapsed on launch; only previews and tests pass a ring here. */
    initialOpen: TodayRingKind? = null,
    /** Opens the Trends screen on this metric. Tiles with a trend (resting HR, temperature, sleep) use it. */
    onOpenTrend: (TrendMetric) -> Unit = {},
    onOpenStress: () -> Unit = {},
) {
    var stressOpen by rememberSaveable { mutableStateOf(false) }
    var openCode by rememberSaveable { mutableStateOf(RingAccordionState(initialOpen).code) }
    val accordion = RingAccordionState.fromCode(openCode)
    val rings = TodayRingKind.entries.map { kind ->
        state.ring(kind) ?: TodayRingUi(kind, null, OuraScoreState.NO_DATA_YET, null, 0, 0, "")
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Overline(stringResource(R.string.oura_vr_scores_title), modifier = Modifier.weight(1f))
        // One badge says every score and derived tile here is computed on this device; it opens Methods.
        OuraEstimateBadge()
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        rings.forEach { ring ->
            HomeRing(
                ring = ring,
                expanded = accordion.isOpen(ring.kind),
                onClick = {
                    openCode = accordion.onTap(ring.kind).code
                    stressOpen = false
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
    RingSection(
        open = accordion.open,
        state = state,
        home = home,
        tempUnit = tempUnit,
        onOpenDetails = { kind ->
            when (kind) {
                TodayRingKind.SLEEP -> onOpenSleep()
                TodayRingKind.READINESS -> onOpenReadiness()
                TodayRingKind.ACTIVITY -> onOpenActivity()
            }
        },
    )

    // One section open at a time, shared with the rings.
    StressCard(
        home = home,
        expanded = stressOpen,
        onClick = {
            stressOpen = !stressOpen
            openCode = RingAccordionState.NONE
        },
        onOpenDetails = onOpenStress,
    )

    HomeGroups(state, home, tempUnit, nowMs, onOpenSleep, onOpenHeartRate, onOpenTemperature, onOpenTrend)

    Overline(stringResource(R.string.oura_home_trends))
    OuraPillRow(
        items = HomeRange.entries,
        selection = home.range,
        label = { rangeLabel(it) },
        onSelect = onSelectRange,
    )
    home.trends.forEach { TrendCard(it, tempUnit) }

    moreContent()
    NotFromRingCard()
    Text(
        stringResource(R.string.oura_today_pull_hint),
        style = NoopType.footnote,
        color = Palette.textTertiary,
        modifier = Modifier.fillMaxWidth(),
    )
    TodayFooter(state.configVersion)
}

// MARK: - Rings and the inline section

@Composable
private fun HomeRing(ring: TodayRingUi, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val name = stringResource(shortRingNameRes(ring.kind))
    val value = ring.value
    val description = if (value != null) {
        stringResource(R.string.oura_today_ring_desc, name, value)
    } else {
        stringResource(R.string.oura_today_ring_desc_none, name)
    }
    val stateText = stringResource(if (expanded) R.string.oura_home_expanded else R.string.oura_home_collapsed)
    val caption = when {
        ring.state == OuraScoreState.BUILDING_BASELINE ->
            stringResource(R.string.oura_today_ring_building, ring.availableInputs, ring.requiredInputs)
        value == null -> stringResource(R.string.oura_today_ring_no_data)
        ring.bandLabel != null -> ring.bandLabel
        ring.kind == TodayRingKind.ACTIVITY -> stringResource(R.string.oura_vr_ring_effort)
        else -> ""
    }
    NoopCard(
        modifier = modifier
            // Selected state is an outline in the ring's own colour, replacing the old chevron.
            .then(
                if (expanded) Modifier.border(1.5.dp, ringColor(ring.kind), RoundedCornerShape(Metrics.cardRadius))
                else Modifier,
            )
            .clip(RoundedCornerShape(Metrics.cardRadius))
            .semantics {
                contentDescription = description
                stateDescription = stateText
            }
            .clickable(role = Role.Button, onClick = onClick),
        padding = Metrics.space8,
        tint = if (expanded) ringColor(ring.kind) else null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Metrics.space4),
        ) {
            Box(contentAlignment = Alignment.Center) {
                GlowRing(
                    fraction = (value ?: 0) / 100f,
                    value = (value ?: 0).toDouble(),
                    color = ringColor(ring.kind),
                    diameter = 72.dp,
                    lineWidth = 7.dp,
                    showsLabel = value != null,
                )
                if (value == null) Text(NO_VALUE, style = NoopType.number(24f), color = Palette.textTertiary)
            }
            Text(name, style = NoopType.footnote, color = Palette.textPrimary, maxLines = 1)
            if (caption.isNotEmpty()) Text(caption, style = NoopType.footnote, color = Palette.textTertiary, maxLines = 1)
        }
    }
}

internal fun shortRingNameRes(kind: TodayRingKind): Int = when (kind) {
    TodayRingKind.SLEEP -> R.string.oura_vr_ring_sleep
    TodayRingKind.READINESS -> R.string.oura_vr_ring_readiness
    TodayRingKind.ACTIVITY -> R.string.oura_vr_ring_activity
}

/**
 * The open ring's section, directly under the rings. The last open kind is kept so the section can finish
 * its collapse animation after [open] has gone back to null.
 */
@Composable
private fun RingSection(
    open: TodayRingKind?,
    state: OuraTodayUiState,
    home: OuraHomeUiState,
    tempUnit: TemperatureUnit,
    onOpenDetails: (TodayRingKind) -> Unit,
) {
    val reduced = rememberReduceMotion()
    val ms = if (reduced) 0 else 240
    var lastOpen by remember { mutableStateOf(TodayRingKind.SLEEP) }
    if (open != null && open != lastOpen) lastOpen = open
    AnimatedVisibility(
        visible = open != null,
        enter = expandVertically(tween(ms)) + fadeIn(tween(ms)),
        exit = shrinkVertically(tween(ms)) + fadeOut(tween(ms)),
    ) {
        Box(Modifier.animateContentSize(tween(ms))) {
            Crossfade(targetState = lastOpen, animationSpec = tween(ms), label = "ringSection") { kind ->
                NoopCard {
                    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                        SectionBody(kind, state, home, tempUnit)
                        Text(
                            stringResource(R.string.oura_today_details),
                            style = NoopType.subhead,
                            color = Palette.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(Metrics.cornerXs))
                                .clickable(role = Role.Button) { onOpenDetails(kind) }
                                .padding(vertical = Metrics.space6),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionBody(kind: TodayRingKind, state: OuraTodayUiState, home: OuraHomeUiState, tempUnit: TemperatureUnit) {
    val ring = state.ring(kind)
    val stats = state.stats
    when (kind) {
        TodayRingKind.SLEEP -> {
            Overline(stringResource(R.string.oura_today_contrib_sleep))
            if (state.sleepContributors.isEmpty() && ring?.state != OuraScoreState.BUILDING_BASELINE) {
                Text(stringResource(R.string.oura_home_no_sleep), style = NoopType.subhead, color = Palette.textSecondary)
            } else {
                ContributorRows(state.sleepContributors, Palette.restColor, ring)
            }
            KeyRow(stringResource(R.string.oura_today_stat_asleep), stats?.timeAsleepMin?.let { durationText(it) } ?: NO_VALUE)
            KeyRow(
                stringResource(R.string.oura_today_stat_lowest),
                stats?.lowestBpm?.let { stringResource(R.string.oura_today_bpm, it) } ?: NO_VALUE,
            )
        }
        TodayRingKind.READINESS -> {
            Overline(stringResource(R.string.oura_today_contrib_readiness))
            ContributorRows(state.readinessContributors, Palette.accent, ring)
            state.readinessConfidence?.let {
                Text(stringResource(R.string.oura_today_confidence, it), style = NoopType.footnote, color = Palette.textTertiary)
            }
            KeyRow(stringResource(R.string.oura_today_stat_temp), tempDeviationText(stats?.tempDeviationC, tempUnit))
            KeyRow(
                stringResource(R.string.oura_d_hr_resting_est),
                home.restingHr?.let { stringResource(R.string.oura_today_bpm, it.bpm) } ?: NO_VALUE,
            )
        }
        TodayRingKind.ACTIVITY -> {
            Overline(stringResource(R.string.oura_today_contrib_activity))
            ActivityRows(state.activityFacts)
            KeyRow(
                stringResource(R.string.oura_home_t_kcal),
                home.kcalToday?.let { stringResource(R.string.oura_d_kcal, it) } ?: stringResource(R.string.oura_home_kcal_unavailable),
            )
        }
    }
}

@Composable
private fun StressCard(home: OuraHomeUiState, expanded: Boolean, onClick: () -> Unit, onOpenDetails: () -> Unit) {
    val reduced = rememberReduceMotion()
    val ms = if (reduced) 0 else 240
    val result = home.stress
    val stateText = stringResource(if (expanded) R.string.oura_home_expanded else R.string.oura_home_collapsed)
    NoopCard(
        modifier = Modifier
            .then(
                if (expanded) Modifier.border(1.5.dp, Palette.stressColor, RoundedCornerShape(Metrics.cardRadius))
                else Modifier,
            )
            .clip(RoundedCornerShape(Metrics.cardRadius))
            .semantics { stateDescription = stateText }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Box(contentAlignment = Alignment.Center) {
                GlowRing(
                    fraction = (result?.score ?: 0) / 100f,
                    value = (result?.score ?: 0).toDouble(),
                    color = Palette.stressColor,
                    diameter = 56.dp,
                    lineWidth = 6.dp,
                    showsLabel = result != null,
                )
                if (result == null) Text(NO_VALUE, style = NoopType.number(20f), color = Palette.textTertiary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.oura_stress_short), style = NoopType.body, color = Palette.textPrimary)
                val caption = when {
                    result != null -> stringResource(stressLevelRes(result.level))
                    home.stressLoading -> ""
                    else -> stringResource(R.string.oura_today_ring_no_data)
                }
                Text(caption, style = NoopType.footnote, color = Palette.textSecondary)
                Text(stringResource(R.string.oura_stress_higher), style = NoopType.footnote, color = Palette.textTertiary)
            }
        }
    }
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(tween(ms)) + fadeIn(tween(ms)),
        exit = shrinkVertically(tween(ms)) + fadeOut(tween(ms)),
    ) {
        NoopCard {
            Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                Overline(stringResource(R.string.oura_stress_factors))
                StressFactorRows(result)
                if (result == null && !home.stressLoading) {
                    Text(stringResource(R.string.oura_stress_none), style = NoopType.footnote, color = Palette.textSecondary)
                }
                Text(
                    stringResource(R.string.oura_today_details),
                    style = NoopType.subhead,
                    color = Palette.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Metrics.cornerXs))
                        .clickable(role = Role.Button, onClick = onOpenDetails)
                        .padding(vertical = Metrics.space6),
                )
            }
        }
    }
}

@Composable
private fun KeyRow(name: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
        Text(value, style = NoopType.subhead, color = Palette.textSecondary)
    }
}

// MARK: - Find my ring row: sync button

/** Re-reads the ring's banked data and, only if the link is down, asks the ring's own source to reconnect. */
@Composable
private fun SyncButton(syncing: Boolean, onClick: () -> Unit) {
    NoopCard(
        modifier = Modifier
            .width(84.dp)
            .clip(RoundedCornerShape(Metrics.cardRadius))
            .clickable(enabled = !syncing, role = Role.Button, onClick = onClick),
        padding = Metrics.space12,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Metrics.space4)) {
            if (syncing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Palette.accent)
            } else {
                Icon(Icons.Filled.Sync, contentDescription = null, tint = Palette.accent, modifier = Modifier.size(20.dp))
            }
            Text(
                stringResource(if (syncing) R.string.oura_home_syncing else R.string.oura_home_sync),
                style = NoopType.footnote,
                color = Palette.textPrimary,
                maxLines = 1,
            )
        }
    }
}

// MARK: - Right now / Last night / Today

@Composable
private fun GroupTitle(text: String) {
    Overline(text, modifier = Modifier.padding(top = Metrics.space8))
}

/** Lays tiles out two per row, the last odd one on its own half-row. */
@Composable
private fun TileGrid(tiles: List<@Composable (Modifier) -> Unit>) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                pair.forEach { tile -> tile(Modifier.weight(1f)) }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HomeGroups(
    state: OuraTodayUiState,
    home: OuraHomeUiState,
    tempUnit: TemperatureUnit,
    nowMs: Long,
    onOpenSleep: () -> Unit,
    onOpenHeartRate: () -> Unit,
    onOpenTemperature: () -> Unit,
    onOpenTrend: (TrendMetric) -> Unit,
) {
    val ring = state.ring
    val stats = state.stats
    val context = LocalContext.current
    fun dayText(ts: Long): String =
        DateUtils.formatDateTime(context, ts * 1000L, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
    fun ago(ts: Long): String =
        DateUtils.getRelativeTimeSpanString(ts * 1000L, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

    val notAvailable = stringResource(R.string.oura_home_not_available)
    val bpmUnit = stringResource(R.string.oura_vr_unit_bpm)
    val lastNight = stringResource(R.string.oura_vr_last_night_caption)

    // ---- Right now: link, wear and battery in one card, then the live numbers.
    GroupTitle(stringResource(R.string.oura_vr_group_right_now))
    RingStatusCard(ring, nowMs) { onOpenTrend(TrendMetric.BATTERY) }
    val hrValue = home.liveBpm ?: home.lastBpm
    val hrCaption = when {
        home.liveBpm != null -> stringResource(R.string.oura_home_live)
        home.lastBpm != null && home.lastBpmTs != null -> ago(home.lastBpmTs)
        else -> notAvailable
    }
    TileGrid(
        listOf(
            { m ->
                OuraTile(
                    Icons.Filled.Favorite, stringResource(R.string.oura_d_hr_title),
                    hrValue?.toString() ?: NO_VALUE, m.tap(onOpenHeartRate),
                    unit = if (hrValue != null) bpmUnit else null, caption = hrCaption,
                    iconTint = Palette.effortColor,
                )
            },
            { m ->
                OuraTile(
                    Icons.Outlined.Thermostat, stringResource(R.string.oura_vr_skin_temp),
                    home.skinTempAbsC?.let { UnitFormatter.temperatureFromCelsius(it, tempUnit) } ?: NO_VALUE,
                    m.tap { onOpenTrend(TrendMetric.TEMP_DEVIATION) },
                )
            },
        ),
    )

    // ---- Last night: everything derived from the night's data.
    GroupTitle(stringResource(R.string.oura_vr_group_last_night))
    val tempCaption = when {
        stats != null && stats.tempState == OuraScoreState.BUILDING_BASELINE ->
            stringResource(R.string.oura_today_temp_building, stats.tempBaselineNights, stats.tempNightsNeeded)
        else -> lastNight
    }
    TileGrid(
        listOf(
            { m ->
                OuraTile(
                    Icons.Outlined.Thermostat, stringResource(R.string.oura_vr_temp_dev),
                    tempDeviationText(stats?.tempDeviationC, tempUnit), m.tap { onOpenTrend(TrendMetric.TEMP_DEVIATION) },
                    caption = tempCaption,
                )
            },
            { m ->
                OuraTile(
                    Icons.Outlined.FavoriteBorder, stringResource(R.string.oura_vr_resting_hr),
                    home.restingHr?.bpm?.toString() ?: NO_VALUE, m.tap { onOpenTrend(TrendMetric.RESTING_HR) },
                    unit = if (home.restingHr != null) bpmUnit else null,
                    caption = home.restingHr?.let { dayText(it.dayStartTs) },
                    estimate = true,
                )
            },
            { m ->
                OuraTile(
                    Icons.Outlined.MonitorHeart, stringResource(R.string.oura_vr_hrv),
                    home.hrv?.avgMs?.toString() ?: NO_VALUE, m.tap(onOpenSleep),
                    unit = if (home.hrv != null) stringResource(R.string.oura_vr_unit_ms) else null,
                    caption = lastNight, estimate = home.hrv?.computed == true,
                )
            },
            { m ->
                OuraTile(
                    Icons.Outlined.Bedtime, stringResource(R.string.oura_vr_time_asleep),
                    stats?.timeAsleepMin?.let { durationText(it) } ?: NO_VALUE, m.tap { onOpenTrend(TrendMetric.TIME_ASLEEP) },
                    caption = lastNight,
                )
            },
        ),
    )

    // ---- Today: running totals for the day so far.
    GroupTitle(stringResource(R.string.oura_vr_group_today))
    val activeMin = state.activityFacts.firstOrNull { it.key == ActivityFactKey.ACTIVE_MINUTES }?.value
    val steps = state.activityFacts.firstOrNull { it.key == ActivityFactKey.STEPS }?.value
    TileGrid(
        listOf(
            { m ->
                OuraTile(
                    Icons.Outlined.DirectionsWalk, stringResource(R.string.oura_today_nfr_steps),
                    steps?.let { "%,d".format(it.toInt()) } ?: NO_VALUE, m,
                    estimate = true,
                )
            },
            { m ->
                OuraTile(
                    Icons.Outlined.LocalFireDepartment, stringResource(R.string.oura_vr_calories),
                    home.kcalToday?.toString() ?: stringResource(R.string.oura_home_kcal_unavailable), m,
                    unit = if (home.kcalToday != null) stringResource(R.string.oura_vr_unit_kcal) else null,
                    caption = stringResource(R.string.oura_home_kcal_caption), estimate = true,
                    iconTint = Palette.effortColor,
                )
            },
            { m ->
                OuraTile(
                    Icons.Outlined.DirectionsRun, stringResource(R.string.oura_vr_active_time),
                    activeMin?.let { it.toInt().toString() } ?: NO_VALUE, m,
                    unit = if (activeMin != null) stringResource(R.string.oura_vr_unit_min) else null,
                    estimate = true,
                )
            },
        ),
    )
}

/** Connection, wear, battery and last sync in one card, each with an icon. */
@Composable
private fun RingStatusCard(ring: com.noop.ouraviews.today.RingStatusUi, nowMs: Long, onOpenBattery: () -> Unit) {
    val connected = ring.link == com.noop.ouraviews.today.RingLinkUi.CONNECTED
    val linkIcon = when (ring.link) {
        com.noop.ouraviews.today.RingLinkUi.CONNECTED -> Icons.Outlined.Bluetooth
        com.noop.ouraviews.today.RingLinkUi.CONNECTING -> Icons.Outlined.BluetoothSearching
        com.noop.ouraviews.today.RingLinkUi.DISCONNECTED -> Icons.Outlined.BluetoothDisabled
    }
    val worn = ring.wear == com.noop.ouraviews.today.RingWearUi.WORN
    val charging = ring.charging || ring.wear == com.noop.ouraviews.today.RingWearUi.CHARGING
    val batteryIcon = when {
        charging -> Icons.Outlined.BatteryChargingFull
        (ring.batteryPct ?: 100) < 20 -> Icons.Outlined.BatteryAlert
        else -> Icons.Outlined.BatteryFull
    }
    val syncText = when {
        ring.syncing -> stringResource(R.string.oura_vr_status_syncing)
        ring.lastDataTs == null -> stringResource(R.string.oura_vr_status_never)
        nowMs - ring.lastDataTs * 1000L < 60_000L -> stringResource(R.string.oura_vr_status_now)
        else -> stringResource(
            R.string.oura_vr_status_synced,
            DateUtils.getRelativeTimeSpanString(
                ring.lastDataTs * 1000L, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
            ).toString(),
        )
    }
    val linkLabel = linkText(ring.link)
    val wearLabel = if (charging) stringResource(R.string.oura_today_charging) else wearText(ring.wear)
    val batteryLabel = batteryText(ring)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                StatusItem(linkIcon, linkLabel, if (connected) Palette.statusPositive else Palette.textTertiary, Modifier.weight(1f))
                StatusItem(Icons.Outlined.Watch, wearLabel, if (worn || charging) Palette.statusPositive else Palette.textTertiary, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                StatusItem(
                    batteryIcon, batteryLabel,
                    if ((ring.batteryPct ?: 100) < 20 && !charging) Palette.statusWarning else Palette.textSecondary,
                    Modifier.weight(1f),
                    onClick = onOpenBattery,
                )
                StatusItem(Icons.Outlined.Sync, syncText, Palette.textSecondary, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatusItem(
    icon: ImageVector,
    text: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = if (onClick != null) modifier.clip(RoundedCornerShape(Metrics.space8)).clickable(role = Role.Button, onClick = onClick) else modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Metrics.space8),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(text, style = NoopType.subhead, color = Palette.textPrimary, maxLines = 1)
    }
}

private fun Modifier.tap(onClick: () -> Unit): Modifier =
    this.clip(RoundedCornerShape(Metrics.cardRadius)).clickable(role = Role.Button, onClick = onClick)

@Composable
private fun tempDeviationText(deviationC: Double?, unit: TemperatureUnit): String =
    if (deviationC == null) stringResource(R.string.oura_home_not_available)
    else signed(UnitFormatter.temperatureDeltaFromCelsius(abs(deviationC), unit), deviationC)

// MARK: - Trends

@Composable
private fun rangeLabel(range: HomeRange): String = stringResource(
    when (range) {
        HomeRange.H24 -> R.string.oura_home_range_24h
        HomeRange.D7 -> R.string.oura_home_range_7d
        HomeRange.D30 -> R.string.oura_home_range_30d
    },
)

@Composable
private fun trendTitle(t: HomeTrendUi): String = stringResource(
    when (t.metric) {
        HomeTrendMetric.HEART_RATE -> if (t.showsResting) R.string.oura_tr_m_rhr else R.string.oura_d_hr_title
        HomeTrendMetric.SPO2 -> R.string.oura_tr_m_spo2
        HomeTrendMetric.CALORIES -> R.string.oura_home_t_kcal
        HomeTrendMetric.TEMP_DEVIATION -> R.string.oura_tr_m_temp
        HomeTrendMetric.SLEEP -> R.string.oura_tr_m_sleep
        HomeTrendMetric.BATTERY -> R.string.oura_home_t_battery
    },
)

private fun trendColor(metric: HomeTrendMetric): Color = when (metric) {
    HomeTrendMetric.SLEEP -> Palette.restColor
    HomeTrendMetric.HEART_RATE, HomeTrendMetric.CALORIES -> Palette.effortColor
    else -> Palette.accent
}

@Composable
private fun trendValue(metric: HomeTrendMetric, v: Double, unit: TemperatureUnit): String = when (metric) {
    HomeTrendMetric.HEART_RATE -> stringResource(R.string.oura_today_bpm, v.toInt())
    HomeTrendMetric.SPO2, HomeTrendMetric.BATTERY -> stringResource(R.string.oura_d_percent, v.toInt())
    HomeTrendMetric.CALORIES -> stringResource(R.string.oura_d_kcal, v.toInt())
    HomeTrendMetric.TEMP_DEVIATION -> signed(UnitFormatter.temperatureDeltaFromCelsius(abs(v), unit), v)
    HomeTrendMetric.SLEEP -> v.toInt().toString()
}

@Composable
private fun TrendCard(t: HomeTrendUi, tempUnit: TemperatureUnit) {
    val title = trendTitle(t)
    val context = LocalContext.current
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = NoopType.body, color = Palette.textPrimary, modifier = Modifier.weight(1f))
                t.latest?.takeIf { t.status != HomeTrendStatus.NO_DATA }?.let {
                    Text(trendValue(t.metric, it, tempUnit), style = NoopType.subhead, color = Palette.textSecondary)
                }
            }
            when (t.status) {
                HomeTrendStatus.LOADING -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.accent,
                )
                HomeTrendStatus.FAILED -> TrendNote(stringResource(R.string.oura_d_error_title))
                HomeTrendStatus.NO_DATA -> TrendNote(stringResource(R.string.oura_home_tr_none))
                HomeTrendStatus.NEEDS_LONGER_RANGE -> TrendNote(stringResource(R.string.oura_home_tr_longer))
                HomeTrendStatus.OFF_IN_SETTINGS -> TrendNote(stringResource(R.string.oura_home_spo2_off))
                HomeTrendStatus.READY -> {
                    val chart = t.chart
                    if (chart != null) {
                        OuraSeriesChart(
                            model = chart,
                            description = title,
                            color = trendColor(t.metric),
                            xLabel = { x ->
                                if (t.dayStartTs.isNotEmpty()) {
                                    val ts = t.dayStartTs[x.toInt().coerceIn(0, t.dayStartTs.lastIndex)]
                                    DateUtils.formatDateTime(context, ts * 1000L, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
                                } else {
                                    DateUtils.formatDateTime(
                                        context, x * 1000L,
                                        DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL,
                                    )
                                }
                            },
                        )
                    }
                    if (t.requestedDays > 0) {
                        Text(
                            stringResource(R.string.oura_d_nights_of, t.daysWithValue, t.requestedDays),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendNote(text: String) {
    Text(text, style = NoopType.subhead, color = Palette.textSecondary)
}
