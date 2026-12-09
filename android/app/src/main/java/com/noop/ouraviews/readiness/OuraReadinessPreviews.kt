package com.noop.ouraviews.readiness

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ReadinessBand
import com.noop.analytics.oura.ReadinessConfidence
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ui.NoopTheme

/* @Previews: low / medium / high confidence, a missing contributor and no data. Values are made up. */

private val Nav = DayNavUi("Mon 7 Dec", 0, canGoOlder = true, canGoNewer = false)

private fun trend(base: Int) = SeriesChartModel(
    List(14) { SeriesPoint(it.toLong(), if (it == 5) null else (base + (it * 7) % 11).toDouble()) },
    0L,
    13L,
)

private fun contributor(key: String, score: Int?, weight: Int) = ReadinessContributorUi(
    key = key,
    score = score,
    state = if (score != null) OuraScoreState.ESTIMATE else OuraScoreState.NO_DATA_YET,
    reason = if (score != null) "Sample reason line." else "No reading for last night.",
    weightPercent = weight,
    trend = trend(score ?: 60),
)

private fun sample(confidence: ReadinessConfidence, toMedium: Int?, temperature: Int?) = OuraReadinessUiState(
    status = OuraScreenStatus.READY,
    nav = Nav,
    score = ReadinessScoreUi(76, ReadinessBand.MODERATE, OuraScoreState.ESTIMATE, confidence, 6, 4, "", toMedium),
    contributors = listOf(
        contributor("previous_night", 82, 25),
        contributor("sleep_balance", 70, 15),
        contributor("resting_hr", 88, 20),
        contributor("temperature", temperature, 10),
        contributor("activity_load", 64, 20),
        contributor("regularity", 59, 10),
    ),
    trend = trend(70),
    dayLabels = List(14) { "${it + 1} Dec" },
)

@Composable
private fun Show(state: OuraReadinessUiState) = NoopTheme {
    OuraReadinessContent(state, onOlderDay = {}, onNewerDay = {})
}

@Preview(showBackground = true, heightDp = 1700, name = "Readiness low")
@Composable
private fun PreviewLow() = Show(sample(ReadinessConfidence.LOW, 3, 90))

@Preview(showBackground = true, heightDp = 1700, name = "Readiness medium")
@Composable
private fun PreviewMedium() = Show(sample(ReadinessConfidence.MEDIUM, null, 90))

@Preview(showBackground = true, heightDp = 1700, name = "Readiness high")
@Composable
private fun PreviewHigh() = Show(sample(ReadinessConfidence.HIGH, null, 90))

@Preview(showBackground = true, heightDp = 1700, name = "Readiness missing contributor")
@Composable
private fun PreviewMissing() = Show(sample(ReadinessConfidence.MEDIUM, null, null))

@Preview(showBackground = true, heightDp = 900, name = "Readiness no data")
@Composable
private fun PreviewNoData() = Show(OuraReadinessUiState(OuraScreenStatus.NO_DATA, Nav))
