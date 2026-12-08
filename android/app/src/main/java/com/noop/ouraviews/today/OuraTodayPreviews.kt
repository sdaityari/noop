package com.noop.ouraviews.today

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.analytics.oura.OuraScoreState
import com.noop.ouraviews.sleep.ContributorUi
import com.noop.ui.NoopTheme

/*
 * OuraTodayPreviews.kt — @Previews for the four states the Today screen has to get right: no data yet, ring
 * not paired, syncing, and building baseline, plus a fully populated day. Sample values are made up and only
 * exist to exercise the layout; nothing here is read by the app.
 */

private const val NOW_MS = 1_800_000_000_000L
private const val NOW_SEC = NOW_MS / 1000L

private val ConnectedRing = RingStatusUi(
    link = RingLinkUi.CONNECTED,
    batteryPct = 74,
    batteryIsLive = true,
    wear = RingWearUi.WORN,
    lastDataTs = NOW_SEC - 12 * 60,
)

private fun row(key: String, score: Int?, state: OuraScoreState = OuraScoreState.ESTIMATE, weight: Int = 20) =
    ContributorUi(key, score, null, state, key, "", weight)

private val ReadyState = OuraTodayUiState(
    status = OuraTodayStatus.READY,
    dateLabel = "Monday 7 December",
    rings = listOf(
        TodayRingUi(TodayRingKind.SLEEP, 82, OuraScoreState.ESTIMATE, "Good", 7, 4, ""),
        TodayRingUi(TodayRingKind.READINESS, 74, OuraScoreState.ESTIMATE, "Moderate", 5, 4, ""),
        TodayRingUi(TodayRingKind.ACTIVITY, 38, OuraScoreState.ESTIMATE, null, 0, 0, ""),
    ),
    sleepContributors = listOf(
        row("total_sleep", 88), row("efficiency", 91), row("restfulness", 70),
        row("rem", 76), row("deep", 64), row("latency", null, OuraScoreState.NO_DATA_YET),
    ),
    readinessContributors = listOf(
        row("previous_night", 82, weight = 25), row("sleep_balance", 69, weight = 15),
        row("resting_hr", 90, weight = 20), row("temperature", 100, weight = 10),
        row("activity_load", null, OuraScoreState.BUILDING_BASELINE, 20), row("regularity", 58, weight = 10),
    ),
    activityFacts = listOf(
        ActivityFactUi(ActivityFactKey.MOTION_MINUTES, 96.0, OuraScoreState.ESTIMATE),
        ActivityFactUi(ActivityFactKey.ACTIVE_MINUTES, 41.0, OuraScoreState.ESTIMATE),
        ActivityFactUi(ActivityFactKey.LONGEST_STILL_MINUTES, 128.0, OuraScoreState.ESTIMATE),
        ActivityFactUi(ActivityFactKey.HR_COVERAGE_PERCENT, 37.0, OuraScoreState.ESTIMATE),
    ),
    stats = TodayStatsUi(
        lowestBpm = 51, lowestState = OuraScoreState.ESTIMATE,
        tempDeviationC = 0.3, tempState = OuraScoreState.ESTIMATE, tempBaselineNights = 14, tempNightsNeeded = 5,
        timeAsleepMin = 432,
    ),
    readinessConfidence = "Medium",
    ring = ConnectedRing,
    configVersion = "preview",
)

@Composable
private fun Show(state: OuraTodayUiState) = NoopTheme {
    OuraTodayContent(
        state = state,
        onOpenFindRing = {},
        onOpenSleep = {},
        onPullToSync = {},
        nowMs = NOW_MS,
    )
}

@Preview(showBackground = true, heightDp = 1500, name = "Ready")
@Composable
private fun PreviewReady() = Show(ReadyState)

@Preview(showBackground = true, heightDp = 900, name = "No data yet")
@Composable
private fun PreviewNoData() = Show(
    OuraTodayUiState(
        status = OuraTodayStatus.NO_DATA,
        dateLabel = "Monday 7 December",
        ring = ConnectedRing.copy(lastDataTs = null),
        configVersion = "preview",
    ),
)

@Preview(showBackground = true, heightDp = 700, name = "Ring not paired")
@Composable
private fun PreviewNotPaired() = Show(
    OuraTodayUiState(
        status = OuraTodayStatus.NOT_PAIRED,
        dateLabel = "Monday 7 December",
        ring = RingStatusUi(),
        configVersion = "preview",
    ),
)

@Preview(showBackground = true, heightDp = 1500, name = "Syncing")
@Composable
private fun PreviewSyncing() = Show(
    ReadyState.copy(ring = ConnectedRing.copy(link = RingLinkUi.CONNECTING, wear = RingWearUi.UNKNOWN, syncing = true)),
)

@Preview(showBackground = true, heightDp = 1500, name = "Building baseline")
@Composable
private fun PreviewBuildingBaseline() = Show(
    ReadyState.copy(
        rings = listOf(
            TodayRingUi(TodayRingKind.SLEEP, 79, OuraScoreState.ESTIMATE, "Good", 7, 4, ""),
            TodayRingUi(TodayRingKind.READINESS, null, OuraScoreState.BUILDING_BASELINE, null, 2, 4, "2 of 4 inputs available."),
            TodayRingUi(TodayRingKind.ACTIVITY, null, OuraScoreState.NO_DATA_YET, null, 0, 0, ""),
        ),
        readinessContributors = emptyList(),
        readinessConfidence = null,
        stats = ReadyState.stats?.copy(
            tempDeviationC = null, tempState = OuraScoreState.BUILDING_BASELINE, tempBaselineNights = 2,
        ),
    ),
)
