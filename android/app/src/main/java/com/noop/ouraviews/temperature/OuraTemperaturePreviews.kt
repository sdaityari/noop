package com.noop.ouraviews.temperature

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.TempStatus
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.common.SeriesStyle
import com.noop.ui.NoopTheme

/* @Previews for the empty, building / gappy and normal temperature states. Sample values are made up. */

private val Nav = DayNavUi("Mon 7 Dec", 0, canGoOlder = true, canGoNewer = false)

private fun series(values: List<Double?>, style: SeriesStyle) = TempSeriesUi(
    SeriesChartModel(
        values.mapIndexed { i, v -> SeriesPoint(i.toLong(), v) },
        0L,
        if (style == SeriesStyle.BARS) values.size.toLong() else values.size - 1L,
        style = style,
        includeZero = true,
        flagAbsAbove = 0.8,
    ),
    List(values.size) { "Night ${it + 1}" },
    values.count { it != null },
)

private fun sample(values: List<Double?>, tonight: TonightTempUi) = OuraTemperatureUiState(
    status = OuraScreenStatus.READY,
    nav = Nav,
    tonight = tonight,
    bars = series(values, SeriesStyle.BARS),
    trend = series(values, SeriesStyle.LINE),
)

@Composable
private fun Show(state: OuraTemperatureUiState) = NoopTheme {
    OuraTemperatureContent(state, onOlderDay = {}, onNewerDay = {}, onSelectRange = {})
}

@Preview(showBackground = true, heightDp = 800, name = "Temperature empty")
@Composable
private fun PreviewEmpty() = Show(OuraTemperatureUiState(OuraScreenStatus.NO_DATA, Nav))

@Preview(showBackground = true, heightDp = 1500, name = "Temperature building")
@Composable
private fun PreviewBuilding() = Show(
    sample(
        List(14) { null },
        TonightTempUi(OuraScoreState.BUILDING_BASELINE, TempStatus.BUILDING_BASELINE, null, 34.1, 2, 3, 14),
    ),
)

@Preview(showBackground = true, heightDp = 1500, name = "Temperature gaps")
@Composable
private fun PreviewGaps() = Show(
    sample(
        listOf(null, null, null, 0.1, -0.2, null, null, 0.4, 1.0, null, 0.2, null, -0.1, 0.3),
        TonightTempUi(OuraScoreState.ESTIMATE, TempStatus.NEAR_BASELINE, 0.3, 34.4, 8, 3, 14),
    ),
)

@Preview(showBackground = true, heightDp = 1500, name = "Temperature normal")
@Composable
private fun PreviewNormal() = Show(
    sample(
        listOf(0.1, -0.2, 0.0, 0.3, -0.4, 0.2, 0.5, 0.9, 0.4, 0.1, -0.1, -0.3, 0.0, 0.2),
        TonightTempUi(OuraScoreState.ESTIMATE, TempStatus.NEAR_BASELINE, 0.2, 34.3, 14, 3, 14),
    ),
)
