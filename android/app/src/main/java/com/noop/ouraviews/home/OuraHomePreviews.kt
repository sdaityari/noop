package com.noop.ouraviews.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.analytics.oura.OuraScoreState
import com.noop.ouraviews.sleep.ContributorUi
import com.noop.ouraviews.today.ActivityFactKey
import com.noop.ouraviews.today.ActivityFactUi
import com.noop.ouraviews.today.OuraTodayContent
import com.noop.ouraviews.today.OuraTodayStatus
import com.noop.ouraviews.today.OuraTodayUiState
import com.noop.ouraviews.today.RingLinkUi
import com.noop.ouraviews.today.RingStatusUi
import com.noop.ouraviews.today.RingWearUi
import com.noop.ouraviews.today.TodayRingKind
import com.noop.ouraviews.today.TodayRingUi
import com.noop.ouraviews.today.TodayStatsUi
import com.noop.ouraviews.trends.OuraTrendLoad
import com.noop.ouraviews.trends.OuraTrendSeries
import com.noop.ouraviews.trends.TrendDay
import com.noop.ui.NoopTheme

/*
 * OuraHomePreviews.kt — @Previews for the redesigned Today: no ring paired, no data yet, collapsed, each ring
 * expanded, building baseline, syncing, no sleep data, and the 24h range. Sample values are made up and exist
 * only to exercise the layout; nothing here is read by the app.
 */

private const val NOW_MS = 1_800_000_000_000L
private const val NOW_SEC = NOW_MS / 1000L

private val Connected = RingStatusUi(
    link = RingLinkUi.CONNECTED, batteryPct = 74, batteryIsLive = true,
    wear = RingWearUi.WORN, lastDataTs = NOW_SEC - 12 * 60,
)

private fun row(key: String, score: Int?, state: OuraScoreState = OuraScoreState.ESTIMATE, weight: Int = 20) =
    ContributorUi(key, score, null, state, key, "", weight)

private val Ready = OuraTodayUiState(
    status = OuraTodayStatus.READY,
    dateLabel = "Monday 7 December",
    rings = listOf(
        TodayRingUi(TodayRingKind.SLEEP, 82, OuraScoreState.ESTIMATE, "Good", 7, 4, ""),
        TodayRingUi(TodayRingKind.READINESS, 74, OuraScoreState.ESTIMATE, "Moderate", 5, 4, ""),
        TodayRingUi(TodayRingKind.ACTIVITY, 38, OuraScoreState.ESTIMATE, null, 0, 0, ""),
    ),
    sleepContributors = listOf(row("total_sleep", 88), row("efficiency", 91), row("restfulness", 70), row("rem", 76)),
    readinessContributors = listOf(
        row("previous_night", 82, weight = 25), row("sleep_balance", 69, weight = 15), row("resting_hr", 90),
    ),
    activityFacts = listOf(
        ActivityFactUi(ActivityFactKey.MOTION_MINUTES, 96.0, OuraScoreState.ESTIMATE),
        ActivityFactUi(ActivityFactKey.ACTIVE_MINUTES, 41.0, OuraScoreState.ESTIMATE),
    ),
    stats = TodayStatsUi(51, OuraScoreState.ESTIMATE, 0.3, OuraScoreState.ESTIMATE, 14, 5, 432),
    readinessConfidence = "Medium",
    ring = Connected,
    configVersion = "preview",
)

private fun series(nights: Int, withSleep: Boolean = true) = OuraTrendLoad.Ready(
    OuraTrendSeries(
        List(90) { i ->
            val has = i >= 90 - nights
            TrendDay(
                key = "d$i", startTs = NOW_SEC - (89 - i) * 86_400L,
                sleepScore = if (has && withSleep && i % 5 != 0) 70.0 + i % 20 else null,
                readiness = if (has) 65.0 + i % 25 else null,
                restingHr = if (has && withSleep) 54.0 + i % 4 else null,
                tempDevC = if (has && withSleep) (i % 7 - 3) / 10.0 else null,
                timeAsleepMin = if (has && withSleep) 400.0 + i % 40 else null,
                spo2Pct = if (has && withSleep) 95.0 + i % 3 else null,
            )
        },
    ),
)

private fun extras(withSleep: Boolean = true) = HomeExtrasLoad.Ready(
    HomeExtras(
        nowSec = NOW_SEC,
        todayKey = "d89",
        // A two-hour hole in the heart-rate day shows that gaps are drawn as gaps.
        hr24 = (0 until 96).filter { it !in 40..47 }.map { NOW_SEC - 86_400L + it * 900L to 58 + it % 17 },
        battery = (0 until 600).map { NOW_SEC - 30 * 86_400L + it * 4_000L to 100 - (it % 150) / 2 },
        kcalByDay = if (withSleep) (60..89).associate { "d$it" to 1_900.0 + it % 9 * 40 } else emptyMap(),
        skinTempByDay = mapOf("d89" to 34.4),
        lastHr = NOW_SEC - 300 to 63,
    ),
)

private fun home(
    range: HomeRange = HomeRange.D7,
    spo2On: Boolean = true,
    live: Int? = null,
    series: OuraTrendLoad = series(60),
    extras: HomeExtrasLoad = extras(),
) = OuraHomeMapper.build(OuraHomeInputs(range, spo2On, live, series, extras))

@Composable
private fun Show(state: OuraTodayUiState, home: OuraHomeUiState, open: TodayRingKind? = null) = NoopTheme {
    OuraTodayContent(
        state = state,
        onOpenFindRing = {},
        onOpenSleep = {},
        onPullToSync = {},
        nowMs = NOW_MS,
        home = home,
        initialOpen = open,
    )
}

@Preview(showBackground = true, heightDp = 2600, name = "Collapsed")
@Composable
private fun PreviewCollapsed() = Show(Ready, home(live = 72))

@Preview(showBackground = true, heightDp = 2800, name = "Sleep expanded")
@Composable
private fun PreviewSleepOpen() = Show(Ready, home(), TodayRingKind.SLEEP)

@Preview(showBackground = true, heightDp = 2800, name = "Readiness expanded")
@Composable
private fun PreviewReadinessOpen() = Show(Ready, home(), TodayRingKind.READINESS)

@Preview(showBackground = true, heightDp = 2800, name = "Activity expanded")
@Composable
private fun PreviewActivityOpen() = Show(Ready, home(), TodayRingKind.ACTIVITY)

@Preview(showBackground = true, heightDp = 2600, name = "24h range, SpO2 off")
@Composable
private fun Preview24h() = Show(Ready, home(range = HomeRange.H24, spo2On = false))

@Preview(showBackground = true, heightDp = 2600, name = "Building baseline (under 14 days)")
@Composable
private fun PreviewBuilding() = Show(
    Ready.copy(
        rings = listOf(
            TodayRingUi(TodayRingKind.SLEEP, 79, OuraScoreState.ESTIMATE, "Good", 7, 4, ""),
            TodayRingUi(TodayRingKind.READINESS, null, OuraScoreState.BUILDING_BASELINE, null, 2, 4, ""),
            TodayRingUi(TodayRingKind.ACTIVITY, null, OuraScoreState.NO_DATA_YET, null, 0, 0, ""),
        ),
        readinessContributors = emptyList(),
        readinessConfidence = null,
        stats = Ready.stats?.copy(tempDeviationC = null, tempState = OuraScoreState.BUILDING_BASELINE, tempBaselineNights = 2),
    ),
    home(series = series(9)),
    TodayRingKind.READINESS,
)

@Preview(showBackground = true, heightDp = 2600, name = "Syncing")
@Composable
private fun PreviewSyncing() = Show(
    Ready.copy(ring = Connected.copy(link = RingLinkUi.CONNECTING, wear = RingWearUi.UNKNOWN, syncing = true)),
    home(),
)

@Preview(showBackground = true, heightDp = 2600, name = "No sleep data")
@Composable
private fun PreviewNoSleep() = Show(
    Ready.copy(
        rings = listOf(
            TodayRingUi(TodayRingKind.SLEEP, null, OuraScoreState.NO_DATA_YET, null, 0, 0, ""),
            TodayRingUi(TodayRingKind.READINESS, null, OuraScoreState.NO_DATA_YET, null, 0, 0, ""),
            TodayRingUi(TodayRingKind.ACTIVITY, 38, OuraScoreState.ESTIMATE, null, 0, 0, ""),
        ),
        sleepContributors = emptyList(),
        readinessContributors = emptyList(),
        stats = Ready.stats?.copy(lowestBpm = null, tempDeviationC = null, timeAsleepMin = null),
    ),
    home(series = series(60, withSleep = false), extras = extras(withSleep = false)),
    TodayRingKind.SLEEP,
)

@Preview(showBackground = true, heightDp = 2400, name = "No data yet")
@Composable
private fun PreviewNoData() = Show(
    OuraTodayUiState(
        status = OuraTodayStatus.NO_DATA,
        dateLabel = "Monday 7 December",
        ring = Connected.copy(lastDataTs = null),
        configVersion = "preview",
    ),
    OuraHomeUiState.Loading,
)

@Preview(showBackground = true, heightDp = 700, name = "No ring paired")
@Composable
private fun PreviewNotPaired() = Show(
    OuraTodayUiState(
        status = OuraTodayStatus.NOT_PAIRED,
        dateLabel = "Monday 7 December",
        ring = RingStatusUi(),
        configVersion = "preview",
    ),
    OuraHomeUiState.Loading,
)
