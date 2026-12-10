package com.noop.ouraviews.insights

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.trends.OuraTrendSeries
import com.noop.ouraviews.trends.TrendDay
import com.noop.ui.NoopTheme
import kotlin.math.sin

/* @Previews for the loading, error, empty, still-building, mixed and flat Insights states. Made-up values. */

private fun series(days: Int, flat: Boolean = false) = OuraTrendSeries(
    List(days) { i ->
        TrendDay(
            key = "day-$i",
            startTs = 1_760_000_000L + i * 86_400L,
            sleepScore = if (flat) 75.0 else 72.0 + 10.0 * sin(i / 3.0),
            readiness = if (flat) 70.0 else 68.0 + 8.0 * sin(i / 3.0 + 0.8),
            restingHr = 54.0 - 3.0 * sin(i / 4.0),
            timeAsleepMin = if (flat) 420.0 else 410.0 + 30.0 * sin(i / 3.0),
        )
    },
)

@Composable
private fun Show(state: OuraInsightsUiState) = NoopTheme { OuraInsightsContent(state) }

@Preview(showBackground = true, heightDp = 400, name = "Insights loading")
@Composable
private fun PreviewLoading() = Show(OuraInsightsUiState.Loading)

@Preview(showBackground = true, heightDp = 400, name = "Insights error")
@Composable
private fun PreviewError() = Show(OuraInsightsUiState.Error)

@Preview(showBackground = true, heightDp = 900, name = "Insights no data")
@Composable
private fun PreviewEmpty() = Show(OuraInsightsUiState(OuraScreenStatus.NO_DATA))

@Preview(showBackground = true, heightDp = 1100, name = "Insights building (9 days)")
@Composable
private fun PreviewBuilding() = Show(OuraInsightsMapper.build(series(10)))

@Preview(showBackground = true, heightDp = 1800, name = "Insights shown (60 days)")
@Composable
private fun PreviewShown() = Show(OuraInsightsMapper.build(series(60)))

@Preview(showBackground = true, heightDp = 1400, name = "Insights no variation")
@Composable
private fun PreviewFlat() = Show(OuraInsightsMapper.build(series(30, flat = true)))
