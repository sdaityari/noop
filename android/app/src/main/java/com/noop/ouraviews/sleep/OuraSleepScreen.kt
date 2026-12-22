package com.noop.ouraviews.sleep

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.noop.R
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.SleepStage
import com.noop.analytics.ClockFormat
import com.noop.ui.ClockLabelRow
import com.noop.ui.ClockPrefs
import com.noop.ui.DataPendingNote
import com.noop.ui.FilledHypnogram
import com.noop.ui.GlowRing
import com.noop.ui.Metrics
import com.noop.ui.NoopCard
import com.noop.ui.NoopType
import com.noop.ui.Overline
import com.noop.ui.Palette
import com.noop.ui.PersistedSegment
import com.noop.ui.ScreenScaffold
import com.noop.ui.SleepStagePalette
import com.noop.ui.ouraBackdropFullBleed
import com.noop.ui.ouraBackdropSlot
import com.noop.ui.StageBreakdownRows
import com.noop.ui.Stages
import com.noop.ui.TemperatureUnit
import com.noop.ui.UnitFormatter
import com.noop.ui.UnitPrefs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/*
 * OuraSleepScreen.kt — the Oura-style Sleep view: score ring, contributors, summary, the ring's own
 * hypnogram, overnight HR and a skin-temperature chip.
 *
 * [OuraSleepRoute] is the only part that touches a ViewModel; [OuraSleepContent] is stateless and takes
 * an immutable [OuraSleepUiState]. Every number shown is an estimate computed on this phone from the
 * ring's data and is labelled so. Nightly HRV and respiratory rate are not available from the ring and
 * are shown as permanent "Not available from ring" rows rather than hidden or invented.
 */

/** Route entry: owns the ViewModel, resolves the user's unit/clock settings, refreshes on resume. */
@Composable
fun OuraSleepRoute(vm: OuraSleepViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(vm) {
        vm.refresh()
        onPauseOrDispose { }
    }
    OuraSleepContent(
        state = state,
        tempUnit = UnitPrefs.temperature(context),
        use24Hour = ClockPrefs.uses24Hour(context),
        onOlderNight = vm::olderNight,
        onNewerNight = vm::newerNight,
    )
}

/** Stateless screen. Swipe right / left or use the arrows to move through past nights. */
@Composable
fun OuraSleepContent(
    state: OuraSleepUiState,
    onOlderNight: () -> Unit,
    onNewerNight: () -> Unit,
    modifier: Modifier = Modifier,
    tempUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    use24Hour: Boolean = false,
) {
    val swipeThresholdPx = with(LocalDensity.current) { SWIPE_THRESHOLD.toPx() }
    val sel = state.selector
    ScreenScaffold(
        title = stringResource(R.string.nav_sleep),
        topBackground = ouraBackdropSlot(),
        fullBleedBackground = ouraBackdropFullBleed(),
        modifier = modifier.pointerInput(sel.canGoOlder, sel.canGoNewer) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onDragCancel = { total = 0f },
                onDragEnd = {
                    when {
                        total > swipeThresholdPx && sel.canGoOlder -> onOlderNight()
                        total < -swipeThresholdPx && sel.canGoNewer -> onNewerNight()
                    }
                    total = 0f
                },
                onHorizontalDrag = { _, dx -> total += dx },
            )
        },
    ) {
        com.noop.ouraviews.common.OuraEstimateBadge()
        when (state.status) {
            OuraSleepStatus.LOADING -> Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Palette.accent)
            }

            OuraSleepStatus.NO_RING_DATA -> {
                if (sel.nightCount > 0) NightSelector(sel, onOlderNight, onNewerNight)
                val win = state.window
                if (state.emptyReason == OuraSleepEmptyReason.WINDOW_ONLY && win != null) {
                    DataPendingNote(
                        title = stringResource(R.string.oura_sleep_window_only_title),
                        body = stringResource(
                            R.string.oura_sleep_window_only_body,
                            clockText(win.startTs, use24Hour),
                            clockText(win.endTs, use24Hour),
                            durationText(win.timeInBedMin),
                        ),
                    )
                } else {
                    val (emptyTitle, emptyBody) = when (state.emptyReason) {
                        OuraSleepEmptyReason.WINDOW_ONLY,
                        OuraSleepEmptyReason.NO_SESSION ->
                            R.string.oura_sleep_no_data_title to R.string.oura_sleep_no_data_body
                        OuraSleepEmptyReason.READ_FAILED ->
                            R.string.oura_sleep_read_failed_title to R.string.oura_sleep_read_failed_body
                        OuraSleepEmptyReason.NO_USABLE_STAGES ->
                            R.string.oura_sleep_no_stages_title to R.string.oura_sleep_no_stages_body
                    }
                    DataPendingNote(
                        title = stringResource(emptyTitle),
                        body = stringResource(emptyBody),
                    )
                }
                OuraHrvCard(state.hrv, use24Hour)
                NotFromRingCard()
                EstimateFooter(state.configVersion)
            }

            OuraSleepStatus.READY -> ReadyContent(state, onOlderNight, onNewerNight, tempUnit, use24Hour)
        }
    }
}

@Composable
private fun ReadyContent(
    state: OuraSleepUiState,
    onOlderNight: () -> Unit,
    onNewerNight: () -> Unit,
    tempUnit: TemperatureUnit,
    use24Hour: Boolean,
) {
    NightSelector(state.selector, onOlderNight, onNewerNight)
    state.score?.let { ScoreHero(it) }
    if (state.partialReasons.isNotEmpty()) PartialNightNote(state.partialReasons)
    ContributorsCard(state.contributors)
    state.summary?.let { SummaryCard(it) }
    state.stages?.let { StagesCard(it, state.stagesEstimated, state.stageAverages) }
    state.hr?.let { OvernightHrCard(it, use24Hour) }
    state.skinTemp?.let { SkinTempChip(it, tempUnit) }
    OuraHrvCard(state.hrv, use24Hour)
    NotFromRingCard()
    EstimateFooter(state.configVersion)
}

// MARK: - Date selector

@Composable
private fun NightSelector(sel: NightSelectorUi, onOlder: () -> Unit, onNewer: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = onOlder, enabled = sel.canGoOlder) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.oura_sleep_prev_night),
                tint = if (sel.canGoOlder) Palette.accent else Palette.textTertiary,
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Overline(stringResource(R.string.oura_sleep_night_of), color = Palette.textTertiary)
            Text(sel.dateLabel, style = NoopType.headline, color = Palette.textPrimary)
        }
        IconButton(onClick = onNewer, enabled = sel.canGoNewer) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = stringResource(R.string.oura_sleep_next_night),
                tint = if (sel.canGoNewer) Palette.accent else Palette.textTertiary,
            )
        }
    }
}

// MARK: - Score ring

@Composable
private fun ScoreHero(score: SleepScoreUi) {
    val value = score.value
    val ringDescription = if (value != null) {
        stringResource(R.string.oura_sleep_ring_desc, value)
    } else {
        stringResource(R.string.oura_sleep_ring_desc_none)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Metrics.space8),
    ) {
        Overline(stringResource(R.string.oura_sleep_score_title))
        Box(
            modifier = Modifier.semantics { contentDescription = ringDescription },
            contentAlignment = Alignment.Center,
        ) {
            GlowRing(
                fraction = (value ?: 0) / 100f,
                value = (value ?: 0).toDouble(),
                color = Palette.restColor,
                diameter = 200.dp,
                lineWidth = 14.dp,
                showsLabel = value != null,
            )
            if (value == null) {
                Text("—", style = NoopType.number(48f), color = Palette.textTertiary)
            }
        }
        score.bandLabel?.let { Text(it, style = NoopType.headline, color = Palette.textPrimary) }
        if (score.state == OuraScoreState.BUILDING_BASELINE) {
            Text(
                stringResource(R.string.oura_sleep_score_building, score.availableContributors, score.requiredContributors),
                style = NoopType.subhead,
                color = Palette.textSecondary,
            )
        }
        Text(
            stringResource(R.string.oura_sleep_score_estimate),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
    }
}

@Composable
private fun PartialNightNote(reasons: List<PartialReason>) {
    // joinToString's transform is not inline, so resolve the strings here, in composable scope.
    val shortSession = stringResource(R.string.oura_sleep_partial_short)
    val sparseStaging = stringResource(R.string.oura_sleep_partial_sparse)
    val lowHrCoverage = stringResource(R.string.oura_sleep_partial_hr)
    val body = reasons.joinToString(" ") {
        when (it) {
            PartialReason.SHORT_SESSION -> shortSession
            PartialReason.SPARSE_STAGING -> sparseStaging
            PartialReason.LOW_HR_COVERAGE -> lowHrCoverage
        }
    }
    DataPendingNote(title = stringResource(R.string.oura_sleep_partial_title), body = body)
}

// MARK: - Contributors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContributorsCard(contributors: List<ContributorUi>) {
    if (contributors.isEmpty()) return
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Overline(stringResource(R.string.oura_sleep_contributors))
            contributors.forEach { c -> ContributorRow(c, onClick = { selectedKey = c.key }) }
        }
    }
    val selected = contributors.firstOrNull { it.key == selectedKey }
    if (selected != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedKey = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Palette.surfaceRaised,
        ) {
            ContributorDetail(selected)
        }
    }
}

@Composable
private fun ContributorRow(c: ContributorUi, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(Metrics.space6),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                contributorName(c.key),
                style = NoopType.body,
                color = Palette.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(contributorValue(c), style = NoopType.subhead, color = Palette.textSecondary)
        }
        ContributorBar(c.score)
    }
}

@Composable
private fun ContributorBar(score: Int?) {
    val shape = RoundedCornerShape(Metrics.cornerXs)
    Box(modifier = Modifier.fillMaxWidth().height(4.dp).clip(shape).background(Palette.surfaceInset)) {
        if (score != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((score / 100f).coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(shape)
                    .background(Palette.restColor),
            )
        }
    }
}

@Composable
private fun ContributorDetail(c: ContributorUi) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Metrics.screenPadding).padding(bottom = Metrics.sectionGap),
        verticalArrangement = Arrangement.spacedBy(Metrics.space12),
    ) {
        Text(contributorName(c.key), style = NoopType.title2, color = Palette.textPrimary)
        Text(contributorValue(c), style = NoopType.number(34f), color = Palette.textPrimary)
        ContributorBar(c.score)
        Text(c.reason, style = NoopType.body, color = Palette.textSecondary)
        Text(
            stringResource(R.string.oura_sleep_contributor_weight, c.weightPercent),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
        Text(
            stringResource(R.string.oura_sleep_contributor_estimate),
            style = NoopType.footnote,
            color = Palette.textTertiary,
        )
    }
}

@Composable
private fun contributorName(key: String): String = stringResource(contributorNameRes(key) ?: R.string.oura_sleep_c_other)

@StringRes
private fun contributorNameRes(key: String): Int? = when (key) {
    "total_sleep" -> R.string.oura_sleep_c_total_sleep
    "efficiency" -> R.string.oura_sleep_c_efficiency
    "restfulness" -> R.string.oura_sleep_c_restfulness
    "rem" -> R.string.oura_sleep_c_rem
    "deep" -> R.string.oura_sleep_c_deep
    "latency" -> R.string.oura_sleep_c_latency
    "timing_regularity" -> R.string.oura_sleep_c_timing
    else -> null
}

@Composable
private fun contributorValue(c: ContributorUi): String = when {
    c.score != null -> c.score.toString()
    c.state == OuraScoreState.BUILDING_BASELINE -> stringResource(R.string.oura_sleep_c_building)
    else -> stringResource(R.string.oura_sleep_c_no_data)
}

// MARK: - Summary

@Composable
private fun SummaryCard(s: SleepSummaryUi) {
    var showEfficiencyInfo by rememberSaveable { mutableStateOf(false) }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space16)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                SourceChip(estimated = false)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                SummaryTile(Icons.Outlined.Bedtime, stringResource(R.string.oura_sleep_time_asleep), durationText(s.totalSleepMin), Modifier.weight(1f))
                SummaryTile(Icons.Outlined.Hotel, stringResource(R.string.oura_sleep_time_in_bed), durationText(s.timeInBedMin), Modifier.weight(1f))
            }
            // Asleep as a share of the time in bed, so the two durations read as one relationship.
            if (s.timeInBedMin > 0) {
                val frac = (s.totalSleepMin.toFloat() / s.timeInBedMin).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space6)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(Metrics.cornerPill))
                            .background(Palette.surfaceInset),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(frac)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(Metrics.cornerPill))
                                .background(Palette.restColor),
                        )
                    }
                    Text(
                        stringResource(R.string.oura_vr_asleep_of_bed, durationText(s.totalSleepMin), durationText(s.timeInBedMin)),
                        style = NoopType.footnote,
                        color = Palette.textTertiary,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                SummaryTile(
                    Icons.Outlined.Speed,
                    stringResource(R.string.oura_sleep_efficiency),
                    s.efficiencyPercent?.let { "$it%" } ?: "—",
                    Modifier.weight(1f),
                    onInfo = { showEfficiencyInfo = true },
                )
                SummaryTile(
                    Icons.Outlined.Timer,
                    stringResource(R.string.oura_sleep_latency),
                    s.latencyMin?.let { stringResource(R.string.oura_sleep_minutes, it) } ?: "—",
                    Modifier.weight(1f),
                )
            }
            if (s.latencyMin == null) {
                Text(
                    stringResource(R.string.oura_sleep_latency_unknown),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
        }
    }
    if (showEfficiencyInfo) {
        InfoDialog(
            title = stringResource(R.string.oura_vr_eff_info_title),
            body = stringResource(R.string.oura_sleep_efficiency_note),
            onDismiss = { showEfficiencyInfo = false },
        )
    }
}

@Composable
private fun SummaryTile(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onInfo: (() -> Unit)? = null,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Metrics.space2)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space6)) {
            Icon(icon, contentDescription = null, tint = Palette.textTertiary, modifier = Modifier.size(16.dp))
            Overline(label, color = Palette.textTertiary)
            if (onInfo != null) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.oura_vr_more_info),
                    tint = Palette.textTertiary,
                    modifier = Modifier.size(16.dp).clickable(onClick = onInfo),
                )
            }
        }
        Text(value, style = NoopType.number(24f), color = Palette.textPrimary, maxLines = 1)
    }
}

/** Where a card's numbers come from: the ring itself, or an estimate made on this phone. */
@Composable
private fun SourceChip(estimated: Boolean) {
    Row(
        modifier = Modifier
            .background(Palette.surfaceInset, RoundedCornerShape(Metrics.cornerPill))
            .padding(horizontal = Metrics.space10, vertical = Metrics.space4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Metrics.space6),
    ) {
        Icon(
            if (estimated) Icons.Outlined.PhoneAndroid else Icons.Outlined.Watch,
            contentDescription = null,
            tint = Palette.textSecondary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            stringResource(if (estimated) R.string.oura_vr_src_phone else R.string.oura_vr_src_ring),
            style = NoopType.footnote,
            color = Palette.textSecondary,
        )
    }
}

@Composable
private fun InfoDialog(title: String, body: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.oura_vr_ok)) } },
    )
}

@Composable
private fun durationText(min: Int): String =
    if (min >= 60) stringResource(R.string.oura_sleep_duration_hm, min / 60, min % 60)
    else stringResource(R.string.oura_sleep_minutes, min)

// MARK: - Hypnogram

@Composable
private fun StagesCard(st: StagesUi, estimated: Boolean = false, averages: StageAveragesUi? = null) {
    val persisted = st.segments.map { PersistedSegment(it.startTs, it.endTs, it.stage.token()) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    val tonight = Stages(awake = st.awakeMin, light = st.lightMin, deep = st.deepMin, rem = st.remMin)
    val context = LocalContext.current
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space16)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Overline(stringResource(R.string.oura_sleep_stages_title), modifier = Modifier.weight(1f))
                SourceChip(estimated = estimated)
            }
            // Ribbon (not filled): REM, Light and Deep were hard to tell apart as three blues filled to the
            // baseline. A band at each stage's own height, in the Oura ramp, with the lane named on the left.
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.width(48.dp).height(Metrics.compactChartHeight)) {
                    listOf(
                        R.string.oura_vr_stage_awake,
                        R.string.oura_vr_stage_rem,
                        R.string.oura_vr_stage_light,
                        R.string.oura_vr_stage_deep,
                    ).forEach { res ->
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            Text(stringResource(res), style = NoopType.footnote, color = Palette.textTertiary, maxLines = 1)
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    FilledHypnogram(
                        segments = persisted,
                        onsetTs = st.onsetTs,
                        wakeTs = st.wakeTs,
                        filled = false,
                        palette = SleepStagePalette.OURA,
                        ribbonThickness = 14.dp,
                    )
                }
            }
            // Swatch, name, share and duration per stage; the bar is replaced by the delta against the
            // user's own recent average when there are enough earlier nights, otherwise the bar stays.
            StageBreakdownRows(
                tonight,
                palette = SleepStagePalette.OURA,
                trailingNote = if (averages == null) null else { stage ->
                    val (nowMin, avgMin) = when (stage) {
                        "Awake" -> st.awakeMin to averages.awakeMin
                        "REM" -> st.remMin to averages.remMin
                        "Light" -> st.lightMin to averages.lightMin
                        else -> st.deepMin to averages.deepMin
                    }
                    StageAverages.deltaMin(nowMin, avgMin)?.let { context.getString(R.string.oura_vr_delta_min, it) }
                },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space6)) {
                Text(
                    stringResource(if (estimated) R.string.oura_vr_stages_line_phone else R.string.oura_vr_stages_line_ring),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.oura_vr_more_info),
                    tint = Palette.textTertiary,
                    modifier = Modifier.size(18.dp).clickable { showInfo = true },
                )
            }
            if (averages != null) {
                Text(
                    stringResource(R.string.oura_vr_avg_caption, averages.nights),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
        }
    }
    if (showInfo) {
        InfoDialog(
            title = stringResource(R.string.oura_vr_stages_info_title),
            body = stringResource(if (estimated) R.string.oura_sleep_stages_estimated else R.string.oura_sleep_stages_source),
            onDismiss = { showInfo = false },
        )
    }
}

/** The token the existing stage helpers expect (see canonicalStage). */
private fun SleepStage.token(): String = when (this) {
    SleepStage.WAKE -> "wake"
    SleepStage.LIGHT -> "light"
    SleepStage.DEEP -> "deep"
    SleepStage.REM -> "rem"
}

// MARK: - Overnight HR

@Composable
private fun OvernightHrCard(hr: OvernightHrUi, use24Hour: Boolean) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            val lowest = hr.lowestBpm
            val lowestTs = hr.lowestTs
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                Overline(stringResource(R.string.oura_sleep_hr_title), modifier = Modifier.weight(1f))
                if (hr.buckets.isNotEmpty() && lowest != null && lowestTs != null) {
                    Icon(Icons.Filled.Favorite, contentDescription = null, tint = Palette.restColor, modifier = Modifier.size(14.dp))
                    Text(
                        stringResource(R.string.oura_vr_hr_lowest_header, lowest, clockText(lowestTs, use24Hour)),
                        style = NoopType.subhead,
                        color = Palette.textPrimary,
                        maxLines = 1,
                    )
                }
            }
            if (hr.buckets.isEmpty()) {
                Text(stringResource(R.string.oura_sleep_hr_empty), style = NoopType.body, color = Palette.textSecondary)
            } else {
                OvernightHrCurve(hr)
                ClockLabelRow(hr.windowStartTs, hr.windowEndTs)
                hr.restingBpm?.let {
                    Text(
                        stringResource(R.string.oura_vr_hr_resting, it),
                        style = NoopType.subhead,
                        color = Palette.textSecondary,
                    )
                }
                Text(
                    stringResource(R.string.oura_sleep_hr_coverage, hr.coveragePercent),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
                if (hr.note.isNotBlank()) Text(hr.note, style = NoopType.footnote, color = Palette.textTertiary)
                Text(stringResource(R.string.oura_sleep_hr_gaps), style = NoopType.footnote, color = Palette.textTertiary)
            }
        }
    }
}

/**
 * The overnight HR line with the lowest bucket marked. New because the shared LineChart cannot mark a
 * point. Buckets more than two bucket-widths apart are NOT joined: a gap is drawn as a gap.
 */
@Composable
private fun OvernightHrCurve(hr: OvernightHrUi) {
    val lineColor = Palette.accent
    val markerFill = Palette.restColor
    val markerRing = Palette.textPrimary
    val axis = Palette.hairline
    val span = (hr.windowEndTs - hr.windowStartTs).coerceAtLeast(1L).toFloat()
    val lo = hr.buckets.minOf { it.bpm }
    val hi = hr.buckets.maxOf { it.bpm }
    val pad = ((hi - lo) * 0.15).coerceAtLeast(2.0)
    val yMin = lo - pad
    val yMax = hi + pad
    val gapSec = 2L * BUCKET_SEC
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = Palette.textTertiary)
    val restingBpm = hr.restingBpm?.toDouble()
    Canvas(modifier = Modifier.fillMaxWidth().height(Metrics.compactChartHeight)) {
        val w = size.width
        val h = size.height
        fun x(ts: Long) = ((ts - hr.windowStartTs) / span).coerceIn(0f, 1f) * w
        fun y(bpm: Double) = (h - ((bpm - yMin) / (yMax - yMin)).toFloat() * h)
        drawLine(axis, Offset(0f, h), Offset(w, h), strokeWidth = 1.dp.toPx())

        // Faint resting-HR reference, only when it falls inside the drawn range.
        if (restingBpm != null && restingBpm in yMin..yMax) {
            val ry = y(restingBpm)
            drawLine(
                axis,
                Offset(0f, ry),
                Offset(w, ry),
                strokeWidth = 1.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
            )
        }

        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        var path: Path? = null
        var pathPoints = 0
        var prevTs = Long.MIN_VALUE
        var lastX = 0f
        var lastY = 0f
        fun flush() {
            val p = path
            if (p != null && pathPoints >= 2) drawPath(p, lineColor, style = stroke)
            else if (p != null) drawCircle(lineColor, radius = 2.dp.toPx(), center = Offset(lastX, lastY))
            path = null
            pathPoints = 0
        }
        for (b in hr.buckets) {
            val px = x(b.ts)
            val py = y(b.bpm)
            if (path == null || b.ts - prevTs > gapSec) {
                flush()
                path = Path().apply { moveTo(px, py) }
                pathPoints = 1
            } else {
                path?.lineTo(px, py)
                pathPoints++
            }
            prevTs = b.ts
            lastX = px
            lastY = py
        }
        flush()

        // Scale: the plotted min and max, top-left and bottom-left, so the line has units.
        drawText(measurer, "${hi.toInt()}", Offset(2.dp.toPx(), 0f), labelStyle)
        drawText(measurer, "${lo.toInt()}", Offset(2.dp.toPx(), h - 14.dp.toPx()), labelStyle)

        // Lowest-HR marker, on the bucket the scorer named.
        val lowestTs = hr.lowestTs
        if (lowestTs != null) {
            val m = hr.buckets.firstOrNull { it.ts == lowestTs }
            if (m != null) {
                val c = Offset(x(m.ts), y(m.bpm))
                drawCircle(markerRing, radius = 7.dp.toPx(), center = c)
                drawCircle(markerFill, radius = 5.dp.toPx(), center = c)
            }
        }
    }
}

private fun clockText(ts: Long, use24Hour: Boolean): String =
    SimpleDateFormat(ClockFormat.hourMinutePattern(use24Hour), Locale.US).format(Date(ts * 1000L))

// MARK: - Ring-reported HRV

/**
 * Average RMSSD per 5-minute bucket, summarised for the night: the ring's own 0x5D value, or the phone's
 * estimate from beat intervals ([OuraRrHrv]), each labelled as such. Not an input to Readiness (est.).
 */
@Composable
private fun OuraHrvCard(hrv: OuraHrvNight?, use24Hour: Boolean) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                Overline(
                    stringResource(if (hrv?.computed == true) R.string.oura_hrv_title_est else R.string.oura_hrv_title),
                    modifier = Modifier.weight(1f),
                )
                if (hrv != null) {
                    Text(
                        stringResource(R.string.oura_hrv_avg, hrv.avgRmssdMs),
                        style = NoopType.headline,
                        color = Palette.textPrimary,
                        maxLines = 1,
                    )
                }
            }
            if (hrv == null) {
                Text(stringResource(R.string.oura_hrv_empty), style = NoopType.body, color = Palette.textSecondary)
            } else {
                OuraHrvCurve(hrv)
                ClockLabelRow(hrv.startTs, hrv.endTs)
                Text(
                    stringResource(R.string.oura_hrv_range, hrv.minRmssdMs, hrv.maxRmssdMs, hrv.avgHrBpm),
                    style = NoopType.subhead,
                    color = Palette.textSecondary,
                )
                Text(
                    stringResource(R.string.oura_hrv_readings, hrv.count),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
            Text(
                stringResource(if (hrv?.computed == true) R.string.oura_hrv_footnote_est else R.string.oura_hrv_footnote),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }
    }
}

/** RMSSD per bucket, drawn like the overnight HR curve: a gap above two bucket widths is a gap, not a join. */
@Composable
private fun OuraHrvCurve(hrv: OuraHrvNight) {
    val lineColor = Palette.accent
    val axis = Palette.hairline
    val span = (hrv.endTs - hrv.startTs).coerceAtLeast(1L).toFloat()
    val lo = hrv.minRmssdMs.toDouble()
    val hi = hrv.maxRmssdMs.toDouble()
    val pad = ((hi - lo) * 0.15).coerceAtLeast(2.0)
    val yMin = lo - pad
    val yMax = hi + pad
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = Palette.textTertiary)
    Canvas(modifier = Modifier.fillMaxWidth().height(Metrics.compactChartHeight)) {
        val w = size.width
        val h = size.height
        fun x(ts: Long) = ((ts - hrv.startTs) / span).coerceIn(0f, 1f) * w
        fun y(v: Int) = (h - ((v - yMin) / (yMax - yMin)).toFloat() * h)
        drawLine(axis, Offset(0f, h), Offset(w, h), strokeWidth = 1.dp.toPx())
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        var path: Path? = null
        var points = 0
        var prevTs = Long.MIN_VALUE
        var lastX = 0f
        var lastY = 0f
        fun flush() {
            val p = path
            if (p != null && points >= 2) drawPath(p, lineColor, style = stroke)
            else if (p != null) drawCircle(lineColor, radius = 2.dp.toPx(), center = Offset(lastX, lastY))
            path = null
            points = 0
        }
        for (b in hrv.buckets) {
            val px = x(b.ts)
            val py = y(b.rmssdMs)
            if (path == null || b.ts - prevTs > 2L * OuraHrvMapper.BUCKET_SEC) {
                flush()
                path = Path().apply { moveTo(px, py) }
                points = 1
            } else {
                path?.lineTo(px, py)
                points++
            }
            prevTs = b.ts
            lastX = px
            lastY = py
        }
        flush()
        drawText(measurer, "${hrv.maxRmssdMs}", Offset(2.dp.toPx(), 0f), labelStyle)
        drawText(measurer, "${hrv.minRmssdMs}", Offset(2.dp.toPx(), h - 14.dp.toPx()), labelStyle)
    }
}

// MARK: - Skin temperature

@Composable
private fun SkinTempChip(t: SkinTempUi, unit: TemperatureUnit) {
    val shape = RoundedCornerShape(Metrics.cornerPill)
    val dev = t.deviationC
    val text = when {
        t.state == OuraScoreState.BUILDING_BASELINE ->
            stringResource(R.string.oura_sleep_temp_building, t.baselineNights, t.nightsNeeded)
        dev != null -> stringResource(
            R.string.oura_sleep_temp_value,
            signed(UnitFormatter.temperatureDeltaFromCelsius(abs(dev), unit), dev),
            t.statusText,
        )
        else -> stringResource(R.string.oura_sleep_temp_none)
    }
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Overline(stringResource(R.string.oura_sleep_temp_title))
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(Palette.surfaceInset)
                    .padding(horizontal = Metrics.space14, vertical = Metrics.space8),
            ) {
                Text(text, style = NoopType.subhead, color = Palette.textPrimary)
            }
            if (t.baselineIsShort && dev != null) {
                Text(
                    stringResource(R.string.oura_sleep_temp_short, t.baselineNights),
                    style = NoopType.footnote,
                    color = Palette.textTertiary,
                )
            }
            Text(stringResource(R.string.oura_sleep_temp_caption), style = NoopType.footnote, color = Palette.textTertiary)
        }
    }
}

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
            NotFromRingRow(stringResource(R.string.oura_sleep_nfr_resp), stringResource(R.string.oura_sleep_nfr_resp_reason))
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
private fun EstimateFooter(configVersion: String) {
    val base = stringResource(R.string.oura_sleep_footer)
    Text(
        if (configVersion.isBlank()) base else "$base $configVersion",
        style = NoopType.footnote,
        color = Palette.textTertiary,
        modifier = Modifier.fillMaxWidth().padding(bottom = Metrics.space24),
    )
}

private val SWIPE_THRESHOLD = 72.dp

/** The HR buckets are aligned to the scorer's own bucket width. */
private val BUCKET_SEC = ScoringConfig.RestingHr.bucketSec
