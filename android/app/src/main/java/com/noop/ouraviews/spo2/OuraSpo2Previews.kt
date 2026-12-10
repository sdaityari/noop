package com.noop.ouraviews.spo2

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.ui.NoopTheme

/* @Previews for the loading, error, toggle-off, no-candidate, gappy and full Blood Oxygen states. Made-up values. */

private val Days = List(OuraSpo2Mapper.STRIP_NIGHTS) { Spo2Day("day-$it", 1_760_000_000L + it * 86_400L) }

private fun built(enabled: Boolean, values: Map<Int, Double>) =
    OuraSpo2Mapper.build(enabled, Days, values.mapKeys { "day-${it.key}" }) { "Day ${(it - 1_760_000_000L) / 86_400L}" }

@Composable
private fun Show(state: OuraSpo2UiState) = NoopTheme { OuraSpo2Content(state) }

@Preview(showBackground = true, heightDp = 400, name = "SpO2 loading")
@Composable
private fun PreviewLoading() = Show(OuraSpo2UiState.Loading)

@Preview(showBackground = true, heightDp = 400, name = "SpO2 error")
@Composable
private fun PreviewError() = Show(OuraSpo2UiState.Error)

@Preview(showBackground = true, heightDp = 1500, name = "SpO2 toggle off")
@Composable
private fun PreviewDisabled() = Show(built(false, emptyMap()))

@Preview(showBackground = true, heightDp = 1500, name = "SpO2 no candidate yet")
@Composable
private fun PreviewNoData() = Show(built(true, emptyMap()))

@Preview(showBackground = true, heightDp = 1700, name = "SpO2 gaps")
@Composable
private fun PreviewGaps() = Show(built(true, mapOf(2 to 96.0, 3 to 97.0, 6 to 95.0, 9 to 98.0, 13 to 97.0)))

@Preview(showBackground = true, heightDp = 1700, name = "SpO2 full strip")
@Composable
private fun PreviewFull() = Show(built(true, Days.indices.associateWith { 95.0 + (it % 4) }))
