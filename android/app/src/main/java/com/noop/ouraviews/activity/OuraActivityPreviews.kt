package com.noop.ouraviews.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.analytics.oura.InactivityBlock
import com.noop.analytics.oura.InactivityKind
import com.noop.analytics.oura.TsRange
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle
import com.noop.ui.NoopTheme

/* @Previews for no data, a quiet day and an active day. Sample values are made up. */

private const val START = 1_800_000_000L
private val Nav = DayNavUi("Mon 7 Dec", 0, canGoOlder = true, canGoNewer = false)

private fun bars(values: List<Double?>) = SeriesChartModel(
    values.mapIndexed { i, v -> SeriesPoint(i.toLong(), v) },
    0L,
    values.size.toLong(),
    style = SeriesStyle.BARS,
)

private fun sample(day: ActivityDayUi, blocks: List<InactivityBlock>, scale: Double) = OuraActivityUiState(
    status = OuraScreenStatus.READY,
    nav = Nav,
    day = day,
    inactivity = InactivityUi(START, START + 86_400L, blocks, listOf(TsRange(START, START + 25_200L))),
    hourly = HourlyUi(
        bars(List(24) { if (it < 7 || it % 5 == 0) null else scale * (it % 7 + 1) }),
        bars(List(24) { if (it < 7 || it % 6 == 0) null else (30 + (it * 13) % 70).toDouble() }),
    ),
    trend = ActivityTrendUi(
        bars(listOf(20.0, 35.0, null, 50.0, 15.0, 42.0, 30.0).map { v -> v?.let { it * scale } }),
        bars(listOf(10.0, 40.0, null, 55.0, 5.0, 38.0, 22.0).map { v -> v?.let { it * scale } }),
        List(7) { "${it + 1} Dec" },
    ),
)

@Composable
private fun Show(state: OuraActivityUiState) = NoopTheme {
    OuraActivityContent(state, onOlderDay = {}, onNewerDay = {})
}

@Preview(showBackground = true, heightDp = 900, name = "Activity no data")
@Composable
private fun PreviewNoData() = Show(OuraActivityUiState(OuraScreenStatus.NO_DATA, Nav))

@Preview(showBackground = true, heightDp = 2200, name = "Activity quiet day")
@Composable
private fun PreviewQuiet() = Show(
    sample(
        ActivityDayUi(8, true, 9, 22, 146, 3, "", listOf(3, 0, 0, 0, 0), 31, null),
        listOf(
            InactivityBlock(START + 32_400L, START + 41_160L, InactivityKind.STILL_WORN),
            InactivityBlock(START + 50_000L, START + 55_000L, InactivityKind.UNKNOWN),
        ),
        0.5,
    ),
)

@Preview(showBackground = true, heightDp = 2200, name = "Activity active day")
@Composable
private fun PreviewActive() = Show(
    sample(
        ActivityDayUi(61, true, 94, 168, 38, 112, "", listOf(31, 18, 9, 3, 0), 74, 520),
        listOf(InactivityBlock(START + 32_400L, START + 34_680L, InactivityKind.STILL_WORN)),
        2.0,
    ),
)
