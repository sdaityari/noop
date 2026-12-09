package com.noop.ouraviews.heartrate

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ui.NoopTheme

/* @Previews for the empty, gappy and normal heart-rate states. Sample values are made up. */

private const val START = 1_800_000_000L

private fun curve(indices: List<Int>) = indices.map { SeriesPoint(START + it * 300L, 55.0 + (it * 7) % 23) }

private fun sample(indices: List<Int>, coverage: Int) = OuraHeartRateUiState(
    status = OuraScreenStatus.READY,
    nav = DayNavUi("Mon 7 Dec", 0, canGoOlder = true, canGoNewer = false),
    liveBpm = 64,
    last = LastReadingUi(62, 12, START),
    day = DayHrUi(SeriesChartModel(curve(indices), START, START + 86_400L, maxStep = 300L), 52, 63, 91, coverage),
    night = NightHrUi(
        SeriesChartModel(curve((0..80).toList()), START, START + 28_800L, maxStep = 300L, markerX = START + 12_000L),
        START, START + 28_800L, 49, START + 12_000L, 52, 84,
    ),
    resting = RestingTrendUi(
        RestingRange.WEEK,
        SeriesChartModel(listOf(54.0, 53.0, null, 55.0, 52.0, 53.0, 51.0).mapIndexed { i, v -> SeriesPoint(i.toLong(), v) }, 0, 6),
        List(7) { "${it + 1} Dec" },
        6,
    ),
)

@Composable
private fun Show(state: OuraHeartRateUiState) = NoopTheme {
    OuraHeartRateContent(state, onOlderDay = {}, onNewerDay = {}, onSelectRange = {})
}

@Preview(showBackground = true, heightDp = 800, name = "HR empty")
@Composable
private fun PreviewEmpty() = Show(
    OuraHeartRateUiState(OuraScreenStatus.NO_DATA, DayNavUi("Mon 7 Dec", 0, canGoOlder = true, canGoNewer = false)),
)

@Preview(showBackground = true, heightDp = 1800, name = "HR gaps")
@Composable
private fun PreviewGaps() = Show(sample((0..40).toList() + (90..100).toList() + listOf(160) + (200..230).toList(), 29))

@Preview(showBackground = true, heightDp = 1800, name = "HR normal")
@Composable
private fun PreviewNormal() = Show(sample((0..250).toList(), 96))
