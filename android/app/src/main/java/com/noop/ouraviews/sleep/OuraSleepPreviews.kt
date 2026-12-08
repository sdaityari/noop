package com.noop.ouraviews.sleep

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.SleepStage
import com.noop.ui.NoopTheme
import kotlin.math.cos

/*
 * OuraSleepPreviews.kt — @Previews for every state the screen can be in, built from hand-written
 * sample data (no repository, no scorer). The numbers are illustrative only.
 */

private const val ONSET = 1_765_000_000L          // an arbitrary night; only the spacing matters
private const val MIN = 60L

private fun seg(fromMin: Int, toMin: Int, stage: SleepStage) =
    StageSegmentUi(ONSET + fromMin * MIN, ONSET + toMin * MIN, stage)

/** Roughly 8 h 10 min in bed: awake, then cycles of light / deep / REM with one mid-night waking. */
private val fullNightSegments = listOf(
    seg(0, 12, SleepStage.WAKE), seg(12, 50, SleepStage.LIGHT), seg(50, 110, SleepStage.DEEP),
    seg(110, 150, SleepStage.LIGHT), seg(150, 175, SleepStage.REM), seg(175, 182, SleepStage.WAKE),
    seg(182, 230, SleepStage.LIGHT), seg(230, 270, SleepStage.DEEP), seg(270, 330, SleepStage.LIGHT),
    seg(330, 375, SleepStage.REM), seg(375, 420, SleepStage.LIGHT), seg(420, 450, SleepStage.REM),
    seg(450, 490, SleepStage.LIGHT),
)

private fun stagesFor(segments: List<StageSegmentUi>): StagesUi {
    fun minutes(stage: SleepStage) = segments.filter { it.stage == stage }.sumOf { it.endTs - it.startTs } / 60.0
    return StagesUi(
        onsetTs = segments.first().startTs,
        wakeTs = segments.last().endTs,
        segments = segments,
        awakeMin = minutes(SleepStage.WAKE),
        lightMin = minutes(SleepStage.LIGHT),
        deepMin = minutes(SleepStage.DEEP),
        remMin = minutes(SleepStage.REM),
    )
}

private fun hrCurve(untilMin: Int, skipFromMin: Int = -1, skipToMin: Int = -1): OvernightHrUi {
    val buckets = (0 until untilMin step 5)
        .filterNot { it in skipFromMin until skipToMin }
        .map { m -> HrBucketUi(ONSET + m * MIN, 60.0 + 6.0 * cos(m / 70.0) + (if (m % 35 == 0) 1.0 else 0.0)) }
    val lowest = buckets.minBy { it.bpm }
    return OvernightHrUi(
        state = OuraScoreState.ESTIMATE,
        buckets = buckets,
        windowStartTs = ONSET,
        windowEndTs = ONSET + untilMin * MIN,
        lowestBpm = lowest.bpm.toInt(),
        lowestTs = lowest.ts,
        restingBpm = lowest.bpm.toInt() + 1,
        coveragePercent = 88,
        note = "",
    )
}

private fun contributor(key: String, score: Int?, reason: String, weight: Int, state: OuraScoreState = OuraScoreState.ESTIMATE) =
    ContributorUi(
        key = key,
        score = score,
        bandLabel = score?.let { if (it >= 85) "Optimal" else if (it >= 70) "Good" else "Fair" },
        state = state,
        reasonCode = key,
        reason = reason,
        weightPercent = weight,
    )

private val normalContributors = listOf(
    contributor("total_sleep", 92, "7h 40m asleep against a 8h 00m need.", 35),
    contributor("efficiency", 88, "94% of the recorded session was spent asleep.", 10),
    contributor("restfulness", 76, "1 awakening and 14m of motion while asleep.", 10),
    contributor("rem", 84, "21% of sleep was REM.", 10),
    contributor("deep", 90, "16% of sleep was DEEP.", 10),
    contributor("latency", 95, "About 12 min to fall asleep.", 10),
    contributor("timing_regularity", 81, "Sleep midpoint was 18 min later than your recent usual.", 15),
)

private val selector = NightSelectorUi(dateLabel = "Mon 7 Dec", offset = 0, canGoOlder = true, canGoNewer = false, nightCount = 30)

private val normalNight = OuraSleepUiState(
    status = OuraSleepStatus.READY,
    selector = selector,
    score = SleepScoreUi(86, "Optimal", OuraScoreState.ESTIMATE, "", 7, ScoringConfig.Sleep.minContributors),
    contributors = normalContributors,
    summary = SleepSummaryUi(totalSleepMin = 460, timeInBedMin = 490, efficiencyPercent = 94, latencyMin = 12, awakenings = 1),
    stages = stagesFor(fullNightSegments),
    hr = hrCurve(490),
    skinTemp = SkinTempUi(OuraScoreState.ESTIMATE, "Near your baseline", 0.2, 34.2, 14, 3, false),
    configVersion = ScoringConfig.VERSION,
)

/** The ring stopped logging after about 3 h 20 min and staging was sparse. */
private val partialNight = run {
    val segs = listOf(seg(0, 20, SleepStage.WAKE), seg(20, 90, SleepStage.LIGHT), seg(90, 140, SleepStage.DEEP), seg(140, 200, SleepStage.LIGHT))
    OuraSleepUiState(
        status = OuraSleepStatus.READY,
        selector = selector.copy(offset = 2, canGoNewer = true),
        score = SleepScoreUi(58, "Fair", OuraScoreState.ESTIMATE, "", 5, ScoringConfig.Sleep.minContributors),
        partialReasons = listOf(PartialReason.SHORT_SESSION, PartialReason.SPARSE_STAGING, PartialReason.LOW_HR_COVERAGE),
        contributors = listOf(
            contributor("total_sleep", 41, "2h 40m asleep against a 8h 00m need.", 35),
            contributor("efficiency", 86, "86% of the recorded session was spent asleep.", 10),
            contributor("restfulness", 70, "0 awakenings and 6m of motion while asleep.", 10),
            contributor("rem", null, "The ring's staging was too sparse to score REM this night.", 10, OuraScoreState.NO_DATA_YET),
            contributor("deep", null, "The ring's staging was too sparse to score DEEP this night.", 10, OuraScoreState.NO_DATA_YET),
            contributor("latency", 90, "About 20 min to fall asleep.", 10),
            contributor("timing_regularity", 64, "Sleep midpoint was 52 min earlier than your recent usual.", 15),
        ),
        summary = SleepSummaryUi(totalSleepMin = 160, timeInBedMin = 200, efficiencyPercent = 86, latencyMin = 20, awakenings = 0),
        stages = stagesFor(segs),
        hr = hrCurve(200, skipFromMin = 60, skipToMin = 110).copy(
            state = OuraScoreState.NO_DATA_YET, lowestBpm = null, lowestTs = null, restingBpm = null,
            coveragePercent = 41, note = "Heart-rate coverage 41% is below the 50% needed.",
        ),
        skinTemp = SkinTempUi(OuraScoreState.ESTIMATE, "Slightly above baseline", 0.5, 34.5, 4, 3, true),
        configVersion = ScoringConfig.VERSION,
    )
}

/** Fewer than four scorable inputs, and a first-week temperature baseline. */
private val buildingBaseline = normalNight.copy(
    selector = selector.copy(offset = 0, canGoOlder = false, nightCount = 1),
    score = SleepScoreUi(null, null, OuraScoreState.BUILDING_BASELINE, "3 of 4 inputs available.", 3, ScoringConfig.Sleep.minContributors),
    partialReasons = listOf(PartialReason.SPARSE_STAGING),
    contributors = listOf(
        contributor("total_sleep", 90, "7h 30m asleep against a 8h 00m need.", 35),
        contributor("efficiency", 87, "93% of the recorded session was spent asleep.", 10),
        contributor("restfulness", 80, "1 awakening and 9m of motion while asleep.", 10),
        contributor("rem", null, "The ring's staging was too sparse to score REM this night.", 10, OuraScoreState.NO_DATA_YET),
        contributor("deep", null, "The ring's staging was too sparse to score DEEP this night.", 10, OuraScoreState.NO_DATA_YET),
        contributor("latency", null, "The ring's session starts after sleep onset, so time to fall asleep is unknown.", 10, OuraScoreState.NO_DATA_YET),
        contributor("timing_regularity", null, "Building your sleep-timing baseline: 0 of 3 nights.", 15, OuraScoreState.BUILDING_BASELINE),
    ),
    summary = SleepSummaryUi(totalSleepMin = 450, timeInBedMin = 485, efficiencyPercent = 93, latencyMin = null, awakenings = 1),
    skinTemp = SkinTempUi(OuraScoreState.BUILDING_BASELINE, "Building baseline", null, null, 1, 3, false),
)

private val noRingData = OuraSleepUiState(
    status = OuraSleepStatus.NO_RING_DATA,
    selector = selector.copy(offset = 1, canGoNewer = true),
    score = null,
    configVersion = ScoringConfig.VERSION,
)

/** Only the score area: the "est." label and the ring itself. */
private val scoreAreaOnly = OuraSleepUiState(
    status = OuraSleepStatus.READY,
    selector = selector,
    score = normalNight.score,
    configVersion = ScoringConfig.VERSION,
)

@Composable
private fun PreviewHost(state: OuraSleepUiState) = NoopTheme {
    OuraSleepContent(state = state, onOlderNight = {}, onNewerNight = {})
}

@Preview(name = "Normal night", showBackground = true, heightDp = 2200)
@Composable
private fun PreviewNormalNight() = PreviewHost(normalNight)

@Preview(name = "No ring data", showBackground = true, heightDp = 700)
@Composable
private fun PreviewNoRingData() = PreviewHost(noRingData)

@Preview(name = "Partial night", showBackground = true, heightDp = 2200)
@Composable
private fun PreviewPartialNight() = PreviewHost(partialNight)

@Preview(name = "Building baseline", showBackground = true, heightDp = 2200)
@Composable
private fun PreviewBuildingBaseline() = PreviewHost(buildingBaseline)

@Preview(name = "Score area with estimate label", showBackground = true, heightDp = 560)
@Composable
private fun PreviewScoreEstimateLabel() = PreviewHost(scoreAreaOnly)

@Preview(name = "Loading", showBackground = true, heightDp = 400)
@Composable
private fun PreviewLoading() = PreviewHost(OuraSleepUiState.Loading)
