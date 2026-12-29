package com.noop.ouraviews.readiness

import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.ReadinessConfidence
import com.noop.analytics.oura.ReadinessResult
import com.noop.analytics.oura.ScoringConfig
import com.noop.ouraviews.common.DayNavUi
import com.noop.ouraviews.common.OuraScreenStatus
import com.noop.ouraviews.common.SeriesChartModel
import com.noop.ouraviews.common.SeriesPoint
import com.noop.ouraviews.sleep.OuraSleepInputs
import com.noop.ouraviews.sleep.OuraSleepMapper
import com.noop.ouraviews.sleep.OuraSleepStatus
import com.noop.ouraviews.today.OuraTodayInputs
import com.noop.ouraviews.today.OuraTodayMapper
import kotlin.math.roundToInt

/*
 * OuraReadinessMapper.kt — scores a day with the SAME functions Today uses (sleep mapper, temperature,
 * HrvFreeReadiness input assembly), so the two screens cannot disagree. History is recomputed, not stored.
 */

/** One day of the history; [result] is null when the day has no night to judge. */
data class ReadinessDay(val label: String, val result: ReadinessResult?)

object OuraReadinessMapper {

    const val TREND_DAYS = 14

    /** The day's readiness, exactly as Today computes it from the same inputs. Null with no night at all. */
    fun score(i: OuraTodayInputs): ReadinessResult? {
        val latest = i.nights.firstOrNull() ?: return null
        val fresh = i.nowSec - latest.endTs <= OuraTodayMapper.STALE_NIGHT_SEC
        val sleep = OuraSleepMapper.build(
            OuraSleepInputs(
                nights = i.nights,
                selectedOffset = 0,
                hr = i.latestNightHr,
                motion = i.latestNightMotion,
                acm = i.latestNightAcm,
                skinTempByDay = i.skinTempByDay,
                utcOffsetSec = i.utcOffsetSec,
                dayKeyOf = i.dayKeyOf,
                dateLabelOf = { "" },
                estimateStages = i.estimateStages,
            ),
        ).takeIf { it.status == OuraSleepStatus.READY }
        val previousNight = sleep?.score?.value.takeIf { fresh }
        val result = OuraTodayMapper.readinessFor(i, latest, previousNight, OuraTodayMapper.tempFor(i, latest))
        return with(OuraTodayMapper) { result.cappedIfEstimated(sleep?.stagesEstimated == true) }
    }

    /** [history] is oldest first and ends on the selected day. */
    fun build(nav: DayNavUi, history: List<ReadinessDay>): OuraReadinessUiState {
        val selected = history.lastOrNull()?.result
        val labels = history.map { it.label }
        val trend = chart(history.map { it.result?.score?.toDouble() })
        if (selected == null) {
            return OuraReadinessUiState(
                status = OuraScreenStatus.NO_DATA, nav = nav,
                trend = trend.takeIf { it.hasValues }, dayLabels = labels,
            )
        }
        return OuraReadinessUiState(
            status = OuraScreenStatus.READY,
            nav = nav,
            score = ReadinessScoreUi(
                value = selected.score,
                band = selected.band,
                state = selected.state,
                confidence = selected.confidence,
                availableInputs = selected.availableContributors,
                requiredInputs = selected.requiredContributors,
                note = selected.statusNote,
                nightsToMedium = nightsToMedium(selected),
            ),
            contributors = selected.contributors.map { c ->
                ReadinessContributorUi(
                    key = c.key,
                    score = c.score?.roundToInt(),
                    state = c.state,
                    reason = c.reason,
                    weightPercent = (c.weight * 100.0).roundToInt(),
                    trend = chart(history.map { d -> d.result?.contributors?.firstOrNull { it.key == c.key }?.score }),
                )
            },
            trend = trend,
            dayLabels = labels,
        )
    }

    private fun nightsToMedium(r: ReadinessResult): Int? {
        if (r.confidence != ReadinessConfidence.LOW) return null
        val remaining = (ScoringConfig.Baseline.confidenceMediumFromNights - r.baselineDays).coerceAtLeast(0)
        // The scorer reports Low whenever it shows no number, however long the baseline is.
        return if (remaining == 0 && r.state == OuraScoreState.ESTIMATE) null else remaining
    }

    private fun chart(values: List<Double?>) = SeriesChartModel(
        points = values.mapIndexed { index, v -> SeriesPoint(index.toLong(), v) },
        xStart = 0L,
        xEnd = (values.size - 1).coerceAtLeast(1).toLong(),
    )
}
