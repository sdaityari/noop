package com.noop.ouraviews.trends

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ui.NoopTheme

/* @Previews for the loading, error, empty, gappy, full and SpO2-on Trends states. Sample values are made up. */

private const val DAY = 86_400L

private fun sample(gappy: Boolean): OuraTrendSeries = OuraTrendSeries(
    List(TrendRange.QUARTER.days) { i ->
        val hole = gappy && i % 4 == 1
        TrendDay(
            key = "day-$i",
            startTs = 1_760_000_000L + i * DAY,
            sleepScore = if (hole) null else 70.0 + (i % 9),
            readiness = if (hole) null else 65.0 + (i % 11),
            restingHr = if (hole) null else 52.0 + (i % 5),
            tempDevC = if (hole) null else ((i % 7) - 3) / 10.0,
            timeAsleepMin = if (hole) null else 400.0 + (i % 6) * 10,
            spo2Pct = if (hole) null else 95.0 + (i % 4),
        )
    },
)

private fun built(metric: TrendMetric, range: TrendRange, gappy: Boolean = false, spo2On: Boolean = false) =
    OuraTrendsMapper.build(sample(gappy), metric, range, spo2On) { "Day ${(it - 1_760_000_000L) / DAY}" }

@Composable
private fun Show(state: OuraTrendsUiState) = NoopTheme {
    OuraTrendsContent(state, onSelectMetric = {}, onSelectRange = {})
}

@Preview(showBackground = true, heightDp = 400, name = "Trends loading")
@Composable
private fun PreviewLoading() = Show(OuraTrendsUiState.Loading)

@Preview(showBackground = true, heightDp = 400, name = "Trends error")
@Composable
private fun PreviewError() = Show(OuraTrendsUiState.Error)

@Preview(showBackground = true, heightDp = 900, name = "Trends no data")
@Composable
private fun PreviewEmpty() = Show(
    OuraTrendsMapper.build(OuraTrendSeries(sample(false).days.map { TrendDay(it.key, it.startTs) }), TrendMetric.SLEEP_SCORE, TrendRange.MONTH, false) { "" }
        .copy(status = OuraScreenStatus.NO_DATA),
)

@Preview(showBackground = true, heightDp = 1400, name = "Trends 7 days sleep")
@Composable
private fun PreviewWeek() = Show(built(TrendMetric.SLEEP_SCORE, TrendRange.WEEK))

@Preview(showBackground = true, heightDp = 1400, name = "Trends 30 days gaps")
@Composable
private fun PreviewMonthGaps() = Show(built(TrendMetric.READINESS, TrendRange.MONTH, gappy = true))

@Preview(showBackground = true, heightDp = 1400, name = "Trends 90 days temperature")
@Composable
private fun PreviewQuarterTemp() = Show(built(TrendMetric.TEMP_DEVIATION, TrendRange.QUARTER))

@Preview(showBackground = true, heightDp = 1400, name = "Trends SpO2 candidate on")
@Composable
private fun PreviewSpo2() = Show(built(TrendMetric.SPO2_CANDIDATE, TrendRange.MONTH, spo2On = true))
