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
import com.noop.findring.FindRingHomeCard
import com.noop.ouraviews.common.OuraSeriesChart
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
) {
    var openCode by rememberSaveable { mutableStateOf(RingAccordionState(initialOpen).code) }
    var showEstimateInfo by rememberSaveable { mutableStateOf(false) }
    val accordion = RingAccordionState.fromCode(openCode)
    val rings = TodayRingKind.entries.map { kind ->
        state.ring(kind) ?: TodayRingUi(kind, null, OuraScoreState.NO_DATA_YET, null, 0, 0, "")
    }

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
        rings.forEach { ring ->
            HomeRing(
                ring = ring,
                expanded = accordion.isOpen(ring.kind),
                onClick = { openCode = accordion.onTap(ring.kind).code },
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

    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8), verticalAlignment = Alignment.CenterVertically) {
        FindRingHomeCard(onClick = onOpenFindRing, modifier = Modifier.weight(1f))
        SyncButton(syncing = state.ring.syncing, onClick = onPullToSync)
    }

    Overline(stringResource(R.string.oura_home_right_now))
    RightNowGrid(state, home, tempUnit, nowMs, onOpenHeartRate, onOpenTemperature)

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

// MARK: - Rings and the inline section

@Composable
private fun HomeRing(ring: TodayRingUi, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val name = stringResource(ringNameRes(ring.kind))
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
        ring.kind == TodayRingKind.ACTIVITY -> stringResource(R.string.oura_today_ring_effort)
        else -> ""
    }
    NoopCard(
        modifier = modifier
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
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = Palette.textTertiary,
                modifier = Modifier.size(Metrics.iconSmall),
            )
        }
    }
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

// MARK: - Right now

@Composable
private fun RightNowGrid(
    state: OuraTodayUiState,
    home: OuraHomeUiState,
    tempUnit: TemperatureUnit,
    nowMs: Long,
    onOpenHeartRate: () -> Unit,
    onOpenTemperature: () -> Unit,
) {
    val ring = state.ring
    val stats = state.stats
    val context = LocalContext.current
    fun dayText(ts: Long): String =
        DateUtils.formatDateTime(context, ts * 1000L, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL)
    fun ago(ts: Long): String =
        DateUtils.getRelativeTimeSpanString(ts * 1000L, nowMs, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

    val notAvailable = stringResource(R.string.oura_home_not_available)

    // Heart rate: live while the ring streams, otherwise the newest banked reading with its age.
    val hrValue = home.liveBpm ?: home.lastBpm
    val hrCaption = when {
        home.liveBpm != null -> stringResource(R.string.oura_home_live)
        home.lastBpm != null && home.lastBpmTs != null -> ago(home.lastBpmTs)
        else -> notAvailable
    }

    val spo2 = home.spo2
    val spo2Value = when (spo2.availability) {
        HomeSpo2Availability.AVAILABLE -> stringResource(R.string.oura_d_percent, spo2.percent ?: 0)
        HomeSpo2Availability.LOADING -> NO_VALUE
        else -> notAvailable
    }
    val spo2Caption = when (spo2.availability) {
        HomeSpo2Availability.AVAILABLE -> spo2.dayStartTs?.let { dayText(it) }
        HomeSpo2Availability.OFF -> stringResource(R.string.oura_home_spo2_off)
        HomeSpo2Availability.NO_DATA -> stringResource(R.string.oura_d_no_data)
        HomeSpo2Availability.LOADING -> null
    }

    val tempCaption = when {
        stats != null && stats.tempState == OuraScoreState.BUILDING_BASELINE ->
            stringResource(R.string.oura_today_temp_building, stats.tempBaselineNights, stats.tempNightsNeeded)
        home.skinTempAbsC != null -> stringResource(R.string.oura_home_skin_abs, UnitFormatter.temperatureFromCelsius(home.skinTempAbsC, tempUnit))
        else -> null
    }

    val wearCaption = if (ring.charging) stringResource(R.string.oura_today_charging) else wearText(ring.wear)
    val activeMin = state.activityFacts.firstOrNull { it.key == ActivityFactKey.ACTIVE_MINUTES }?.value

    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { m ->
            StatTile(
                stringResource(R.string.oura_d_hr_title),
                hrValue?.let { bpm(it) } ?: notAvailable,
                m.tap(onOpenHeartRate),
                caption = hrCaption,
            )
        },
        { m -> StatTile(stringResource(R.string.oura_tr_m_spo2), spo2Value, m, caption = spo2Caption) },
        { m ->
            StatTile(
                stringResource(R.string.oura_home_t_kcal),
                home.kcalToday?.let { stringResource(R.string.oura_d_kcal, it) } ?: stringResource(R.string.oura_home_kcal_unavailable),
                m,
                caption = stringResource(R.string.oura_home_kcal_caption),
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_today_stat_temp),
                tempDeviationText(stats?.tempDeviationC, tempUnit),
                m.tap(onOpenTemperature),
                caption = tempCaption,
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_d_hr_resting_est),
                home.restingHr?.let { bpm(it.bpm) } ?: notAvailable,
                m.tap(onOpenHeartRate),
                caption = home.restingHr?.let { dayText(it.dayStartTs) },
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_home_t_ring),
                ring.batteryPct?.let { stringResource(R.string.oura_d_percent, it) } ?: NO_VALUE,
                m,
                caption = if (ring.batteryPct != null && !ring.batteryIsLive) batteryText(ring) else wearCaption,
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_home_t_sync),
                if (ring.syncing) stringResource(R.string.oura_home_syncing) else ring.lastDataTs?.let { ago(it) } ?: NO_VALUE,
                m,
                caption = linkText(ring.link),
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_today_stat_lowest),
                stats?.lowestBpm?.let { bpm(it) } ?: notAvailable,
                m.tap(onOpenHeartRate),
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_today_stat_asleep),
                stats?.timeAsleepMin?.let { durationText(it) } ?: notAvailable,
                m,
            )
        },
        { m ->
            StatTile(
                stringResource(R.string.oura_today_a_active),
                activeMin?.let { stringResource(R.string.oura_today_minutes, it.toInt()) } ?: notAvailable,
                m,
            )
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                pair.forEach { tile -> tile(Modifier.weight(1f)) }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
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
