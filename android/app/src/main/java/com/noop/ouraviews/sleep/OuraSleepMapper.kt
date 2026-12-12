package com.noop.ouraviews.sleep

import com.noop.analytics.oura.Contributor
import com.noop.analytics.oura.EstimatedHypnogram
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionWindow
import com.noop.analytics.oura.NightTiming
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.OuraScoringMath
import com.noop.analytics.oura.RestingHr
import com.noop.analytics.oura.RestingHrInput
import com.noop.analytics.oura.ScoringConfig
import com.noop.analytics.oura.SleepScore
import com.noop.analytics.oura.SleepScoreInput
import com.noop.analytics.oura.SleepSegment
import com.noop.analytics.oura.SleepStage
import com.noop.analytics.oura.TempDeviation
import com.noop.analytics.oura.TempDeviationInput
import com.noop.analytics.oura.TempNight
import com.noop.data.SleepSession
import com.noop.ui.canonicalStage
import com.noop.ui.parsePersistedSegments
import kotlin.math.roundToInt

/*
 * OuraSleepMapper.kt — turns already-read rows into an [OuraSleepUiState].
 *
 * Pure and deterministic: no Room, no Android, no clock. The ViewModel does the reads and hands the
 * rows in; this file runs the on-device scorers (SleepScore, RestingHr, TempDeviation) and shapes the
 * result. Nothing is invented here: a signal the ring did not supply stays null / absent, and gaps in
 * heart rate are left as gaps. Every score is an estimate.
 */

/** Rows for one render. [nights] is newest first, one per night (see [OuraSleepMapper.selectNights]). */
data class OuraSleepInputs(
    val nights: List<SleepSession>,
    val selectedOffset: Int,
    /** Overnight HR for the SELECTED night's window. Empty = none banked. */
    val hr: List<HrPoint>,
    /** Motion windows for the selected night; null = motion unavailable (distinct from empty = no motion). */
    val motion: List<MotionWindow>?,
    /** Wear-gated nightly mean skin temperature (degC) keyed by the night's wake-day key. */
    val skinTempByDay: Map<String, Double>,
    val utcOffsetSec: Int,
    /** Wake-day key for a unix-second timestamp (the same keyer the daily metrics use). */
    val dayKeyOf: (Long) -> String,
    /** Display label for a night's date, given its wake timestamp. */
    val dateLabelOf: (Long) -> String,
    /** Sessions stored in the window BEFORE the minimum-length filter; null when the caller did not count. */
    val rawSessionCount: Int? = null,
    /** Experimental switch: estimate stages for a night the ring sent without any. Default off. */
    val estimateStages: Boolean = false,
)

object OuraSleepMapper {

    /** Sessions shorter than this are blips, not a night to browse. */
    const val MIN_SESSION_SEC: Long = 30L * 60L

    /**
     * Time in bed under this is flagged as a partial night. Display-only: it never changes a score, it
     * only adds a caption so a short, cut-off recording is not read as a full night.
     */
    const val PARTIAL_TIME_IN_BED_SEC: Long = 4L * 3600L

    /** How many older nights feed the temperature baseline lookup (the scorer keeps its own last 14 usable). */
    private const val TEMP_LOOKBACK_NIGHTS = 30

    /** One night per wake-day (the longest session wins, so a nap never replaces the main night), newest first. */
    fun selectNights(sessions: List<SleepSession>, dayKeyOf: (Long) -> String): List<SleepSession> =
        sessions
            .filter { it.endTs - it.effectiveStartTs >= MIN_SESSION_SEC }
            .groupBy { dayKeyOf(it.endTs) }
            .map { (_, group) -> group.maxBy { it.endTs - it.effectiveStartTs } }
            .sortedByDescending { it.endTs }

    fun build(inputs: OuraSleepInputs): OuraSleepUiState {
        val nights = inputs.nights
        if (nights.isEmpty()) {
            val reason = if ((inputs.rawSessionCount ?: 0) > 0) {
                OuraSleepEmptyReason.NO_USABLE_STAGES
            } else {
                OuraSleepEmptyReason.NO_SESSION
            }
            return noRingData(NightSelectorUi("", 0, canGoOlder = false, canGoNewer = false, nightCount = 0), reason)
        }
        val idx = inputs.selectedOffset.coerceIn(0, nights.lastIndex)
        val night = nights[idx]
        val selector = NightSelectorUi(
            dateLabel = inputs.dateLabelOf(night.endTs),
            offset = idx,
            canGoOlder = idx < nights.lastIndex,
            canGoNewer = idx > 0,
            nightCount = nights.size,
        )

        val start = night.effectiveStartTs
        val end = night.endTs
        val segments = hypnogram(night, start, end)
        if (segments.isEmpty()) return stageless(inputs, night, selector, start, end)

        // Older nights, oldest first, tonight excluded: timing regularity and the temperature baseline.
        val older = nights.drop(idx + 1)
        val priorTimings = older.take(ScoringConfig.Baseline.targetNights).reversed()
            .map { NightTiming(it.effectiveStartTs, it.endTs, inputs.utcOffsetSec) }

        val score = SleepScore.score(
            SleepScoreInput(
                sessionStartTs = start,
                sessionEndTs = end,
                utcOffsetSec = inputs.utcOffsetSec,
                segments = segments,
                motion = inputs.motion,
                stagingSparse = night.stagingSparse == true,
                priorNights = priorTimings,
            ),
        )
        val summary = score.summary
        if (score.state == OuraScoreState.NO_DATA_YET || summary == null) return noRingData(selector)

        val rhr = RestingHr.compute(RestingHrInput(start, end, inputs.hr))
        val temp = tempDeviation(inputs, older, end)

        val reasons = buildList {
            if (night.stagingSparse == true) add(PartialReason.SPARSE_STAGING)
            if (end - start < PARTIAL_TIME_IN_BED_SEC) add(PartialReason.SHORT_SESSION)
            if (rhr.state == OuraScoreState.NO_DATA_YET) add(PartialReason.LOW_HR_COVERAGE)
        }

        return OuraSleepUiState(
            status = OuraSleepStatus.READY,
            selector = selector,
            score = SleepScoreUi(
                value = score.score,
                bandLabel = score.label?.display,
                state = score.state,
                note = score.statusNote,
                availableContributors = score.availableContributors,
                requiredContributors = ScoringConfig.Sleep.minContributors,
            ),
            partialReasons = reasons,
            contributors = score.contributors.map(::contributorUi),
            summary = SleepSummaryUi(
                totalSleepMin = summary.totalSleepMin.roundToInt(),
                timeInBedMin = summary.timeInBedMin.roundToInt(),
                efficiencyPercent = summary.efficiency?.let { (it * 100.0).roundToInt() },
                latencyMin = summary.latencyMin?.roundToInt(),
                awakenings = summary.awakenings,
            ),
            stages = StagesUi(
                onsetTs = start,
                wakeTs = end,
                segments = segments.map { StageSegmentUi(it.startTs, it.endTs, it.stage) },
                awakeMin = summary.awakeMin,
                lightMin = summary.lightMin,
                deepMin = summary.deepMin,
                remMin = summary.remMin,
            ),
            hr = OvernightHrUi(
                state = rhr.state,
                buckets = hrBuckets(inputs.hr, start, end),
                windowStartTs = start,
                windowEndTs = end,
                lowestBpm = rhr.lowestHr?.roundToInt(),
                lowestTs = rhr.lowestHrTs,
                restingBpm = rhr.restingHr?.roundToInt(),
                coveragePercent = (rhr.coverage * 100.0).roundToInt(),
                note = rhr.note,
            ),
            skinTemp = temp,
            configVersion = score.configVersion,
        )
    }

    /**
     * A night with a ring-recorded window and no stages. Default: show the window only. With the experimental
     * switch on and enough heart rate: show an ESTIMATED hypnogram, with no score (nothing is derived from it).
     */
    private fun stageless(
        inputs: OuraSleepInputs,
        night: SleepSession,
        selector: NightSelectorUi,
        start: Long,
        end: Long,
    ): OuraSleepUiState {
        val est = if (inputs.estimateStages) {
            EstimatedHypnogram.estimate(start, end, inputs.hr, inputs.motion)
        } else null
        val window = SleepWindowUi(start, end, ((end - start) / 60L).toInt())
        if (est == null) {
            return noRingData(selector, OuraSleepEmptyReason.WINDOW_ONLY).copy(window = window)
        }
        val older = inputs.nights.drop(inputs.nights.indexOf(night) + 1)
        var awake = 0L; var light = 0L; var deep = 0L; var rem = 0L
        for (s in est.segments) {
            val len = s.endTs - s.startTs
            when (s.stage) {
                SleepStage.WAKE -> awake += len
                SleepStage.LIGHT -> light += len
                SleepStage.DEEP -> deep += len
                SleepStage.REM -> rem += len
            }
        }
        val asleep = light + deep + rem
        val rhr = RestingHr.compute(RestingHrInput(start, end, inputs.hr))
        val reasons = buildList {
            if (end - start < PARTIAL_TIME_IN_BED_SEC) add(PartialReason.SHORT_SESSION)
            if (rhr.state == OuraScoreState.NO_DATA_YET) add(PartialReason.LOW_HR_COVERAGE)
        }
        return OuraSleepUiState(
            status = OuraSleepStatus.READY,
            selector = selector,
            score = null,
            partialReasons = reasons,
            summary = SleepSummaryUi(
                totalSleepMin = (asleep / 60L).toInt(),
                timeInBedMin = window.timeInBedMin,
                efficiencyPercent = if (asleep + awake > 0) (asleep * 100.0 / (asleep + awake)).roundToInt() else null,
                latencyMin = null,
                awakenings = est.segments.count { it.stage == SleepStage.WAKE && it.startTs > start },
            ),
            stages = StagesUi(
                onsetTs = start,
                wakeTs = end,
                segments = est.segments.map { StageSegmentUi(it.startTs, it.endTs, it.stage) },
                awakeMin = awake / 60.0,
                lightMin = light / 60.0,
                deepMin = deep / 60.0,
                remMin = rem / 60.0,
            ),
            hr = OvernightHrUi(
                state = rhr.state,
                buckets = hrBuckets(inputs.hr, start, end),
                windowStartTs = start,
                windowEndTs = end,
                lowestBpm = rhr.lowestHr?.roundToInt(),
                lowestTs = rhr.lowestHrTs,
                restingBpm = rhr.restingHr?.roundToInt(),
                coveragePercent = (rhr.coverage * 100.0).roundToInt(),
                note = rhr.note,
            ),
            skinTemp = tempDeviation(inputs, older, end),
            configVersion = ScoringConfig.VERSION,
            stagesEstimated = true,
        )
    }

    /** The ring's own segments, clipped to the session. Anything the vocabulary does not know is dropped, not guessed. */
    internal fun hypnogram(night: SleepSession, start: Long, end: Long): List<SleepSegment> =
        parsePersistedSegments(night.stagesJSON).orEmpty().mapNotNull { p ->
            val stage = when (canonicalStage(p.stage)) {
                "awake" -> SleepStage.WAKE
                "light" -> SleepStage.LIGHT
                "deep" -> SleepStage.DEEP
                "rem" -> SleepStage.REM
                else -> return@mapNotNull null
            }
            val s = maxOf(p.start, start)
            val e = minOf(p.end, end)
            if (e <= s) null else SleepSegment(s, e, stage)
        }.sortedBy { it.startTs }

    /**
     * 5-minute median buckets, aligned exactly like [RestingHr] (window start + n * bucketSec, same
     * plausibility gate), so the lowest point the scorer reports sits on a bucket drawn here. Empty
     * buckets are absent: gaps are data.
     */
    internal fun hrBuckets(hr: List<HrPoint>, start: Long, end: Long): List<HrBucketUi> {
        val bucketSec = ScoringConfig.RestingHr.bucketSec.toLong()
        val byIdx = HashMap<Long, MutableList<Double>>()
        for (p in hr) {
            if (p.ts < start || p.ts >= end) continue
            if (p.bpm < ScoringConfig.Hr.plausibleMinBpm || p.bpm > ScoringConfig.Hr.plausibleMaxBpm) continue
            byIdx.getOrPut((p.ts - start) / bucketSec) { mutableListOf() }.add(p.bpm.toDouble())
        }
        return byIdx.entries.sortedBy { it.key }.mapNotNull { (idx, v) ->
            OuraScoringMath.median(v)?.let { HrBucketUi(start + idx * bucketSec, it) }
        }
    }

    private fun tempDeviation(inputs: OuraSleepInputs, older: List<SleepSession>, end: Long): SkinTempUi {
        val day = inputs.dayKeyOf(end)
        val tonight = inputs.skinTempByDay[day]?.let { TempNight(day, it) }
        val prior = older.take(TEMP_LOOKBACK_NIGHTS).reversed().map {
            val d = inputs.dayKeyOf(it.endTs)
            TempNight(d, inputs.skinTempByDay[d])
        }
        val r = TempDeviation.compute(TempDeviationInput(tonight, prior))
        return SkinTempUi(
            state = r.state,
            statusText = r.status.display,
            deviationC = r.deviationC,
            tonightC = r.tonightC,
            baselineNights = r.baselineNights,
            nightsNeeded = r.nightsNeeded,
            baselineIsShort = r.baselineIsShort,
        )
    }

    private fun contributorUi(c: Contributor) = ContributorUi(
        key = c.key,
        score = c.score?.roundToInt(),
        bandLabel = c.label?.display,
        state = c.state,
        reasonCode = c.reasonCode,
        reason = c.reason,
        weightPercent = (c.weight * 100.0).roundToInt(),
    )

    private fun noRingData(
        selector: NightSelectorUi,
        reason: OuraSleepEmptyReason = OuraSleepEmptyReason.NO_SESSION,
    ) = OuraSleepUiState(
        status = OuraSleepStatus.NO_RING_DATA,
        selector = selector,
        score = null,
        emptyReason = reason,
    )
}
