package com.noop.ouraviews.today

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.analytics.oura.OuraScoreState
import com.noop.ouraviews.sleep.ContributorUi
import com.noop.ui.DataPendingNote
import com.noop.ui.GlowRing
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette
import com.noop.ui.ScreenScaffold
import com.noop.ui.StatTile
import com.noop.ui.TemperatureUnit
import com.noop.ui.UnitFormatter
import com.noop.ui.UnitPrefs
import kotlin.math.abs

/*
 * OuraTodayScreen.kt — the ring-first Today screen (the "New home").
 *
 * Every score on it is an on-device ESTIMATE; each ring says so and an info icon explains why. HRV,
 * respiratory rate and step totals are never shown as numbers: they render as "Not available from ring".
 * Tokens only (Palette / Metrics / NoopType). The rings open the Sleep, Readiness and Activity screens; the
 * lowest-HR and temperature tiles open the heart-rate and temperature screens.
 */

/** Route entry: owns the ViewModel, resolves the user's temperature unit, refreshes on resume. */
@Composable
fun OuraTodayRoute(
    onOpenFindRing: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenReadiness: () -> Unit = {},
    onOpenActivity: () -> Unit = {},
    onOpenHeartRate: () -> Unit = {},
    onOpenTemperature: () -> Unit = {},
    moreContent: @Composable () -> Unit = {},
    vm: OuraTodayViewModel = viewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraTodayContent(
        state = state,
        onOpenFindRing = onOpenFindRing,
        onOpenSleep = onOpenSleep,
        onPullToSync = vm::pullToSync,
        onOpenReadiness = onOpenReadiness,
        onOpenActivity = onOpenActivity,
        onOpenHeartRate = onOpenHeartRate,
        onOpenTemperature = onOpenTemperature,
        moreContent = moreContent,
        tempUnit = UnitPrefs.temperature(context),
        nowMs = System.currentTimeMillis(),
    )
}

/** Stateless screen. Pull down to re-read the ring's banked data. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OuraTodayContent(
    state: OuraTodayUiState,
    onOpenFindRing: () -> Unit,
    onOpenSleep: () -> Unit,
    onPullToSync: () -> Unit,
    modifier: Modifier = Modifier,
    tempUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    nowMs: Long = 0L,
    onOpenReadiness: () -> Unit = {},
    onOpenActivity: () -> Unit = {},
    onOpenHeartRate: () -> Unit = {},
    onOpenTemperature: () -> Unit = {},
    moreContent: @Composable () -> Unit = {},
) {
    val pull = rememberPullToRefreshState()
    LaunchedEffect(pull.isRefreshing) {
        if (pull.isRefreshing) {
            onPullToSync()
            // The ViewModel owns the "syncing" indicator, so the gesture's own spinner can end at once.
            pull.endRefresh()
        }
    }
    Box(modifier = modifier.fillMaxSize().nestedScroll(pull.nestedScrollConnection)) {
        ScreenScaffold(
            title = stringResource(R.string.nav_today),
            trailing = { FindRingTopIconButton(onClick = onOpenFindRing) },
        ) {
            HeaderBlock(state, nowMs)
            // First-run explainer (dismissible): what the ring provides, what it cannot, scores are estimates.
            if (state.status != OuraTodayStatus.LOADING) RingOnboardingCard()
            when (state.status) {
                OuraTodayStatus.LOADING -> Box(
                    Modifier.fillMaxWidth().height(240.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = Palette.accent) }

                OuraTodayStatus.NOT_PAIRED -> {
                    DataPendingNote(
                        title = stringResource(R.string.oura_today_not_paired_title),
                        body = stringResource(R.string.oura_today_not_paired_body),
                    )
                    TodayFooter(state.configVersion)
                }

                OuraTodayStatus.NO_DATA -> {
                    DataPendingNote(
                        title = stringResource(R.string.oura_today_no_data_title),
                        body = stringResource(R.string.oura_today_no_data_body),
                    )
                    NotFromRingCard()
                    TodayFooter(state.configVersion)
                }

                OuraTodayStatus.READY -> ReadyBlock(
                    state = state,
                    onOpenSleep = onOpenSleep,
                    onOpenReadiness = onOpenReadiness,
                    onOpenActivity = onOpenActivity,
                    onOpenHeartRate = onOpenHeartRate,
                    onOpenTemperature = onOpenTemperature,
                    tempUnit = tempUnit,
                    moreContent = moreContent,
                )
            }
        }
        // Compose the indicator only while a pull is in progress, as the original Today does, so an idle
        // screen never shows a resting dot.
        if (pull.progress > 0f || pull.isRefreshing) {
            PullToRefreshContainer(state = pull, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
}

// MARK: - Header: date, ring status, last data

@Composable
private fun HeaderBlock(state: OuraTodayUiState, nowMs: Long) {
    val ring = state.ring
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        if (state.dateLabel.isNotBlank()) {
            Text(state.dateLabel, style = NoopType.headline, color = Palette.textPrimary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(batteryText(ring))
            if (ring.wear == RingWearUi.CHARGING || ring.charging) {
                StatusChip(stringResource(R.string.oura_today_charging))
            } else {
                StatusChip(wearText(ring.wear))
            }
            StatusChip(linkText(ring.link))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            if (ring.syncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = Palette.accent,
                )
                Text(stringResource(R.string.oura_today_syncing), style = NoopType.footnote, color = Palette.textSecondary)
            } else {
                Text(lastDataText(ring.lastDataTs, nowMs), style = NoopType.footnote, color = Palette.textTertiary)
            }
        }
    }
}

@Composable
private fun StatusChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(Metrics.cornerPill))
            .background(Palette.surfaceInset)
            .padding(horizontal = Metrics.space12, vertical = Metrics.space6),
    ) {
        Text(text, style = NoopType.footnote, color = Palette.textPrimary)
    }
}

@Composable
private fun batteryText(ring: RingStatusUi): String {
    val pct = ring.batteryPct ?: return stringResource(R.string.oura_today_battery_unknown)
    return if (ring.batteryIsLive) {
        stringResource(R.string.oura_today_battery, pct)
    } else {
        stringResource(R.string.oura_today_battery_last, pct)
    }
}

@Composable
private fun wearText(wear: RingWearUi): String = when (wear) {
    RingWearUi.WORN -> stringResource(R.string.oura_today_wear_worn)
    RingWearUi.OFF -> stringResource(R.string.oura_today_wear_off)
    RingWearUi.CHARGING -> stringResource(R.string.oura_today_charging)
    RingWearUi.UNKNOWN -> stringResource(R.string.oura_today_wear_unknown)
}

@Composable
private fun linkText(link: RingLinkUi): String = when (link) {
    RingLinkUi.CONNECTED -> stringResource(R.string.oura_today_link_connected)
    RingLinkUi.CONNECTING -> stringResource(R.string.oura_today_link_connecting)
    RingLinkUi.DISCONNECTED -> stringResource(R.string.oura_today_link_disconnected)
}

@Composable
private fun lastDataText(lastDataTs: Long?, nowMs: Long): String {
    if (lastDataTs == null) return stringResource(R.string.oura_today_last_data_none)
    val whenText = DateUtils.getRelativeTimeSpanString(
        lastDataTs * 1000L, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()
    return stringResource(R.string.oura_today_last_data, whenText)
}

// MARK: - Ready: rings, contributors, key stats

@Composable
private fun ReadyBlock(
    state: OuraTodayUiState,
    onOpenSleep: () -> Unit,
    onOpenReadiness: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenHeartRate: () -> Unit,
    onOpenTemperature: () -> Unit,
    tempUnit: TemperatureUnit,
    moreContent: @Composable () -> Unit = {},
) {
    // Readiness is the default selection; the saved value is the ring's position so it survives rotation.
    var selectedIndex by rememberSaveable { mutableStateOf(TodayRingKind.READINESS.ordinal) }
    var showEstimateInfo by rememberSaveable { mutableStateOf(false) }
    val selected = TodayRingKind.entries[selectedIndex.coerceIn(0, TodayRingKind.entries.lastIndex)]

    Row(verticalAlignment = Alignment.CenterVertically) {
        Overline(stringResource(R.string.oura_today_scores_title), modifier = Modifier.weight(1f))
        IconButton(onClick = { showEstimateInfo = true }) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = stringResource(R.string.oura_today_est_info_desc),
                tint = Palette.textSecondary,
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        state.rings.forEach { ring ->
            RingTile(
                ring = ring,
                selected = ring.kind == selected,
                onClick = { selectedIndex = ring.kind.ordinal },
                modifier = Modifier.weight(1f),
            )
        }
    }

    ContributorsCard(
        state = state,
        kind = selected,
        onOpenDetails = {
            when (selected) {
                TodayRingKind.SLEEP -> onOpenSleep()
                TodayRingKind.READINESS -> onOpenReadiness()
                TodayRingKind.ACTIVITY -> onOpenActivity()
            }
        },
    )
    StatsRow(state.stats, tempUnit, onOpenHeartRate, onOpenTemperature)
    moreContent()
    NotFromRingCard()
    Text(
        stringResource(R.string.oura_today_pull_hint),
        style = NoopType.footnote,
        color = Palette.textTertiary,
        modifier = Modifier.fillMaxWidth(),
    )
    TodayFooter(state.configVersion)

    if (showEstimateInfo) {
        AlertDialog(
            onDismissRequest = { showEstimateInfo = false },
            title = { Text(stringResource(R.string.oura_today_est_title)) },
            text = { Text(stringResource(R.string.oura_today_est_body)) },
            confirmButton = {
                TextButton(onClick = { showEstimateInfo = false }) { Text(stringResource(R.string.oura_today_ok)) }
            },
            dismissButton = com.noop.ouraviews.common.LocalOpenOuraMethods.current?.let { openMethods ->
                {
                    TextButton(onClick = { showEstimateInfo = false; openMethods() }) {
                        Text(stringResource(R.string.ring_onb_methods))
                    }
                }
            },
        )
    }
}

@StringRes
private fun ringNameRes(kind: TodayRingKind): Int = when (kind) {
    TodayRingKind.SLEEP -> R.string.oura_today_ring_sleep
    TodayRingKind.READINESS -> R.string.oura_today_ring_readiness
    TodayRingKind.ACTIVITY -> R.string.oura_today_ring_activity
}

private fun ringColor(kind: TodayRingKind): Color = when (kind) {
    TodayRingKind.SLEEP -> Palette.restColor
    TodayRingKind.READINESS -> Palette.accent
    TodayRingKind.ACTIVITY -> Palette.effortColor
}

@Composable
private fun RingTile(ring: TodayRingUi, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val name = stringResource(ringNameRes(ring.kind))
    val value = ring.value
    val description = if (value != null) {
        stringResource(R.string.oura_today_ring_desc, name, value)
    } else {
        stringResource(R.string.oura_today_ring_desc_none, name)
    }
    val caption = when {
        ring.state == OuraScoreState.BUILDING_BASELINE ->
            stringResource(R.string.oura_today_ring_building, ring.availableInputs, ring.requiredInputs)
        value == null -> stringResource(R.string.oura_today_ring_no_data)
        ring.bandLabel != null -> ring.bandLabel
        ring.kind == TodayRingKind.ACTIVITY -> stringResource(R.string.oura_today_ring_effort)
        else -> ""
    }
    NoopCard(
        modifier = modifier
            .clip(RoundedCornerShape(Metrics.cardRadius))
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        padding = Metrics.space8,
        tint = if (selected) ringColor(ring.kind) else null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Metrics.space6),
        ) {
            Box(contentAlignment = Alignment.Center) {
                GlowRing(
                    fraction = (value ?: 0) / 100f,
                    value = (value ?: 0).toDouble(),
                    color = ringColor(ring.kind),
                    diameter = 88.dp,
                    lineWidth = 8.dp,
                    showsLabel = value != null,
                )
                if (value == null) Text("—", style = NoopType.number(28f), color = Palette.textTertiary)
            }
            Text(name, style = NoopType.footnote, color = Palette.textPrimary)
            if (caption.isNotEmpty()) Text(caption, style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

// MARK: - Contributors for the selected ring

@Composable
private fun ContributorsCard(state: OuraTodayUiState, kind: TodayRingKind, onOpenDetails: () -> Unit) {
    val title = when (kind) {
        TodayRingKind.SLEEP -> stringResource(R.string.oura_today_contrib_sleep)
        TodayRingKind.READINESS -> stringResource(R.string.oura_today_contrib_readiness)
        TodayRingKind.ACTIVITY -> stringResource(R.string.oura_today_contrib_activity)
    }
    val ring = state.ring(kind)
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Overline(title)
            when (kind) {
                TodayRingKind.SLEEP -> ContributorRows(state.sleepContributors, Palette.restColor, ring)
                TodayRingKind.READINESS -> {
                    ContributorRows(state.readinessContributors, Palette.accent, ring)
                    state.readinessConfidence?.let {
                        Text(
                            stringResource(R.string.oura_today_confidence, it),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                    }
                }
                TodayRingKind.ACTIVITY -> ActivityRows(state.activityFacts)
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

@Composable
private fun ContributorRows(rows: List<ContributorUi>, barColor: Color, ring: TodayRingUi?) {
    if (rows.isEmpty()) {
        val text = if (ring != null && ring.state == OuraScoreState.BUILDING_BASELINE) {
            stringResource(R.string.oura_today_ring_building, ring.availableInputs, ring.requiredInputs)
        } else {
            stringResource(R.string.oura_today_contrib_empty)
        }
        Text(text, style = NoopType.subhead, color = Palette.textSecondary)
        return
    }
    rows.forEach { c ->
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space6)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(contributorNameRes(c.key)),
                    style = NoopType.body,
                    color = Palette.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(contributorValue(c), style = NoopType.subhead, color = Palette.textSecondary)
            }
            ContributorBar(c.score, barColor)
        }
    }
}

@Composable
private fun ContributorBar(score: Int?, color: Color) {
    val shape = RoundedCornerShape(Metrics.cornerXs)
    Box(modifier = Modifier.fillMaxWidth().height(4.dp).clip(shape).background(Palette.surfaceInset)) {
        if (score != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((score / 100f).coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(shape)
                    .background(color),
            )
        }
    }
}

@StringRes
private fun contributorNameRes(key: String): Int = when (key) {
    "total_sleep" -> R.string.oura_sleep_c_total_sleep
    "efficiency" -> R.string.oura_sleep_c_efficiency
    "restfulness" -> R.string.oura_sleep_c_restfulness
    "rem" -> R.string.oura_sleep_c_rem
    "deep" -> R.string.oura_sleep_c_deep
    "latency" -> R.string.oura_sleep_c_latency
    "timing_regularity" -> R.string.oura_sleep_c_timing
    "previous_night" -> R.string.oura_today_c_previous_night
    "sleep_balance" -> R.string.oura_today_c_sleep_balance
    "resting_hr" -> R.string.oura_today_c_resting_hr
    "temperature" -> R.string.oura_today_c_temperature
    "activity_load" -> R.string.oura_today_c_activity_load
    "regularity" -> R.string.oura_today_c_regularity
    else -> R.string.oura_sleep_c_other
}

@Composable
private fun contributorValue(c: ContributorUi): String = when {
    c.score != null -> c.score.toString()
    c.state == OuraScoreState.BUILDING_BASELINE -> stringResource(R.string.oura_sleep_c_building)
    else -> stringResource(R.string.oura_sleep_c_no_data)
}

@Composable
private fun ActivityRows(facts: List<ActivityFactUi>) {
    facts.forEach { f ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(activityFactNameRes(f.key)),
                style = NoopType.body,
                color = Palette.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(activityFactValue(f), style = NoopType.subhead, color = Palette.textSecondary)
        }
    }
    Text(stringResource(R.string.oura_today_activity_caption), style = NoopType.footnote, color = Palette.textTertiary)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.oura_today_nfr_steps),
            style = NoopType.body,
            color = Palette.textTertiary,
            modifier = Modifier.weight(1f),
        )
        Text(stringResource(R.string.oura_sleep_nfr_value), style = NoopType.subhead, color = Palette.textTertiary)
    }
}

@StringRes
private fun activityFactNameRes(key: ActivityFactKey): Int = when (key) {
    ActivityFactKey.MOTION_MINUTES -> R.string.oura_today_a_motion
    ActivityFactKey.ACTIVE_MINUTES -> R.string.oura_today_a_active
    ActivityFactKey.LONGEST_STILL_MINUTES -> R.string.oura_today_a_still
    ActivityFactKey.HR_COVERAGE_PERCENT -> R.string.oura_today_a_coverage
}

@Composable
private fun activityFactValue(f: ActivityFactUi): String {
    val v = f.value ?: return stringResource(R.string.oura_sleep_c_no_data)
    return when (f.key) {
        ActivityFactKey.HR_COVERAGE_PERCENT -> stringResource(R.string.oura_today_percent, v.toInt())
        else -> stringResource(R.string.oura_today_minutes, v.toInt())
    }
}

// MARK: - Key stats

@Composable
private fun StatsRow(
    stats: TodayStatsUi?,
    tempUnit: TemperatureUnit,
    onOpenHeartRate: () -> Unit,
    onOpenTemperature: () -> Unit,
) {
    if (stats == null) return
    val none = "—"
    val lowest = stats.lowestBpm?.let { stringResource(R.string.oura_today_bpm, it) } ?: none
    val asleep = stats.timeAsleepMin?.let { durationText(it) } ?: none
    val dev = stats.tempDeviationC
    val temp = if (dev != null) signed(UnitFormatter.temperatureDeltaFromCelsius(abs(dev), tempUnit), dev) else none
    val tempCaption = if (stats.tempState == OuraScoreState.BUILDING_BASELINE) {
        stringResource(R.string.oura_today_temp_building, stats.tempBaselineNights, stats.tempNightsNeeded)
    } else {
        null
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        StatTile(
            stringResource(R.string.oura_today_stat_lowest),
            lowest,
            Modifier.weight(1f)
                .clip(RoundedCornerShape(Metrics.cardRadius))
                .clickable(role = Role.Button, onClick = onOpenHeartRate),
        )
        StatTile(
            stringResource(R.string.oura_today_stat_temp),
            temp,
            Modifier.weight(1f)
                .clip(RoundedCornerShape(Metrics.cardRadius))
                .clickable(role = Role.Button, onClick = onOpenTemperature),
            caption = tempCaption,
        )
        StatTile(stringResource(R.string.oura_today_stat_asleep), asleep, Modifier.weight(1f))
    }
}

@Composable
private fun durationText(totalMin: Int): String =
    stringResource(R.string.oura_today_duration, totalMin / 60, totalMin % 60)

/** Prefix the sign of the underlying deviation onto an already-formatted magnitude. */
private fun signed(magnitude: String, deviation: Double): String = when {
    deviation > 0.0 -> "+$magnitude"
    deviation < 0.0 -> "−$magnitude"
    else -> magnitude
}

// MARK: - Not from ring + footer

@Composable
private fun NotFromRingCard() {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Overline(stringResource(R.string.oura_sleep_nfr_title))
            NotFromRingRow(stringResource(R.string.oura_sleep_nfr_hrv), stringResource(R.string.oura_sleep_nfr_hrv_reason))
            NotFromRingRow(stringResource(R.string.oura_sleep_nfr_resp), stringResource(R.string.oura_sleep_nfr_resp_reason))
            NotFromRingRow(stringResource(R.string.oura_today_nfr_steps), stringResource(R.string.oura_today_nfr_steps_reason))
        }
    }
}

@Composable
private fun NotFromRingRow(name: String, reason: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
        Row {
            Text(name, style = NoopType.body, color = Palette.textTertiary, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.oura_sleep_nfr_value), style = NoopType.subhead, color = Palette.textTertiary)
        }
        Text(reason, style = NoopType.footnote, color = Palette.textTertiary)
    }
}

@Composable
private fun TodayFooter(configVersion: String) {
    val base = stringResource(R.string.oura_sleep_footer)
    Text(
        if (configVersion.isBlank()) base else "$base $configVersion",
        style = NoopType.footnote,
        color = Palette.textTertiary,
        modifier = Modifier.fillMaxWidth().padding(bottom = Metrics.space24),
    )
}
