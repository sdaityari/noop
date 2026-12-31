package com.noop.analytics.oura

/*
 * OuraScoringModels.kt — the plain input/output data classes for the Oura on-device scorers.
 *
 * Every view agent codes against THIS file. Nothing here touches Room, Android or the clock: the
 * caller reads rows, builds these classes, and calls one entry point per scorer
 * ([SleepScore.score], [TempDeviation.compute], [RestingHr.compute], [ActivityEstimate.estimate],
 * [HrvFreeReadiness.score]). All timestamps are unix SECONDS (as in the Room tables).
 *
 * Every score here is an ESTIMATE computed on device with no external ground truth. HRV, respiratory
 * rate, step totals and exercise HR are NOT inputs anywhere and are never fabricated; where a view
 * wants to show them it uses [OuraScoreState.NOT_FROM_RING].
 *
 * Android-only (no Swift twin) — see ScoringConfig.kt.
 */

/**
 * Availability vocabulary, mirroring docs/OURA_VIEWS_SPEC.md §1.1 (CANDIDATE is omitted: nothing
 * here is a candidate score). Kept in this package so it cannot collide with another feature's model;
 * a later shared `RingSignalState` can map onto it one-to-one.
 */
enum class OuraScoreState {
    /** Measured or decoded straight from the ring. */
    AVAILABLE,

    /** Derived on device from ring data; show with an "est." caption. */
    ESTIMATE,

    /** Needs more nights before it can be shown; no number. */
    BUILDING_BASELINE,

    /** Ring paired, but nothing usable for this period. */
    NO_DATA_YET,

    /** Permanently unobtainable over BLE (HRV, respiratory rate, steps, exercise HR). */
    NOT_FROM_RING,
}

/** The four contributor/score bands, in display order. [display] is the exact UI wording. */
enum class ScoreLabel(val display: String) {
    OPTIMAL("Optimal"),
    GOOD("Good"),
    FAIR("Fair"),
    PAY_ATTENTION("Pay attention");

    companion object {
        /** The band for a 0-100 [score], using the cut-offs in [ScoringConfig.Labels]. */
        fun forScore(score: Double): ScoreLabel = when {
            score >= ScoringConfig.Labels.optimalMin -> OPTIMAL
            score >= ScoringConfig.Labels.goodMin -> GOOD
            score >= ScoringConfig.Labels.fairMin -> FAIR
            else -> PAY_ATTENTION
        }
    }
}

/**
 * One scored (or unscored) row behind a score. [score] and [label] are null exactly when [state] is not
 * [OuraScoreState.ESTIMATE]; [reason] is always one human-readable line and [reasonCode] a stable key a
 * UI can localise. [weight] is the configured weight, whether or not the row was available.
 */
data class Contributor(
    val key: String,
    val score: Double?,
    val label: ScoreLabel?,
    val state: OuraScoreState,
    val reasonCode: String,
    val reason: String,
    val weight: Double,
)

/** A closed-open time range [startTs, endTs) in unix seconds. */
data class TsRange(val startTs: Long, val endTs: Long)

/** Sleep stage tokens as the ring's hypnogram supplies them. */
enum class SleepStage { WAKE, LIGHT, DEEP, REM }

/** One hypnogram segment [startTs, endTs). */
data class SleepSegment(val startTs: Long, val endTs: Long, val stage: SleepStage)

/**
 * One ring motion window. [motionSeconds] is the ring's own `motion_seconds`; it is the only duration
 * ever used (never sample count x cadence). Windows are motion-gated: no window means no motion, not
 * missing data.
 */
data class MotionWindow(val ts: Long, val motionSeconds: Int)

/** One 30-second 0x72 accelerometer period: [activity] is the sum of its first three raw statistics. */
data class AcmWindow(val ts: Long, val activity: Int)

/** One minute of the ring's own MET series, stamped at the minute's start. */
data class MetMinute(val ts: Long, val met: Double)

/** One heart-rate sample. */
data class HrPoint(val ts: Long, val bpm: Int)

/** A past (or current) night's span, for timing and regularity. [utcOffsetSec] makes the midpoint local. */
data class NightTiming(val startTs: Long, val endTs: Long, val utcOffsetSec: Int)

/** Totals read off the hypnogram, returned beside the sleep score. */
data class SleepSummary(
    val totalSleepMin: Double,
    val timeInBedMin: Double,
    val efficiency: Double?,
    val latencyMin: Double?,
    val awakenings: Int,
    val deepMin: Double,
    val remMin: Double,
    val lightMin: Double,
    val awakeMin: Double,
)

/**
 * Input for [SleepScore.score]. [segments] is the ring's own hypnogram (NOOP never re-stages);
 * [motion] is null when motion data is unavailable (distinct from an empty list = no motion windows);
 * [stagingSparse] mirrors `sleepSession.stagingSparse`; [priorNights] are earlier nights, oldest first,
 * excluding this one.
 */
data class SleepScoreInput(
    val sessionStartTs: Long,
    val sessionEndTs: Long,
    val utcOffsetSec: Int,
    val segments: List<SleepSegment>,
    val motion: List<MotionWindow>?,
    val stagingSparse: Boolean = false,
    val sleepNeedMin: Double = ScoringConfig.Sleep.defaultNeedMin,
    val priorNights: List<NightTiming> = emptyList(),
)

/**
 * Result of [SleepScore.score]. [score] is null unless [state] is [OuraScoreState.ESTIMATE];
 * [statusNote] explains a null score. [isEstimate] is always true.
 */
data class SleepScoreResult(
    val score: Int?,
    val scoreExact: Double?,
    val label: ScoreLabel?,
    val state: OuraScoreState,
    val statusNote: String,
    val contributors: List<Contributor>,
    val summary: SleepSummary?,
    val availableContributors: Int,
    val configVersion: String,
    val isEstimate: Boolean = true,
)

/** One night's mean finger skin temperature; [meanC] null when the night has no usable reading. */
data class TempNight(val day: String, val meanC: Double?)

/** Input for [TempDeviation.compute]: tonight and prior nights (oldest first, tonight excluded). */
data class TempDeviationInput(val tonight: TempNight?, val priorNights: List<TempNight>)

/** Neutral skin-temperature status; carries no health claim. */
enum class TempStatus(val display: String) {
    BUILDING_BASELINE("Building baseline"),
    NO_DATA("No temperature data"),
    NEAR_BASELINE("Near your baseline"),
    SLIGHTLY_ABOVE("Slightly above baseline"),
    SLIGHTLY_BELOW("Slightly below baseline"),
    ABOVE("Above baseline"),
    BELOW("Below baseline"),
}

/**
 * Result of [TempDeviation.compute]. While [state] is [OuraScoreState.BUILDING_BASELINE] the deviation
 * fields are null and [baselineNights] / [nightsNeeded] give the "n of N nights" progress.
 */
data class TempDeviationResult(
    val state: OuraScoreState,
    val status: TempStatus,
    val tonightC: Double?,
    val tonightF: Double?,
    val baselineC: Double?,
    val baselineF: Double?,
    val deviationC: Double?,
    val deviationF: Double?,
    val baselineNights: Int,
    val nightsNeeded: Int,
    val baselineIsShort: Boolean,
    val configVersion: String,
    val isEstimate: Boolean = true,
)

/** Input for [RestingHr.compute]: HR samples and the sleep window they should be read inside. */
data class RestingHrInput(val windowStartTs: Long, val windowEndTs: Long, val hr: List<HrPoint>)

/**
 * Result of [RestingHr.compute]. [lowestHr] is the lowest 5-minute median bucket; [restingHr] is the
 * lowest SUSTAINED value (lowest median over a 30-minute window of buckets). Both are null when the
 * window's HR coverage is too thin; [note] says why.
 */
data class RestingHrResult(
    val state: OuraScoreState,
    val restingHr: Double?,
    val restingHrStartTs: Long?,
    val lowestHr: Double?,
    val lowestHrTs: Long?,
    val coverage: Double,
    val bucketsWithData: Int,
    val totalBuckets: Int,
    val note: String,
    val configVersion: String,
    val isEstimate: Boolean = true,
)

/**
 * Input for [ActivityEstimate.estimate]. [excludedRanges] are the sleep sessions to leave out;
 * [restingHrBpm] and [maxHrBpm] set the HR reserve — when either is null the HR load is not computed
 * rather than guessed.
 */
data class ActivityInput(
    val dayStartTs: Long,
    val dayEndTs: Long,
    val excludedRanges: List<TsRange> = emptyList(),
    val motion: List<MotionWindow>,
    val hr: List<HrPoint>,
    val restingHrBpm: Double?,
    val maxHrBpm: Double?,
    val met: List<MetMinute> = emptyList(),
)

/** Whether an inactivity gap is known to be "still while worn" or simply unobserved. */
enum class InactivityKind { STILL_WORN, UNKNOWN }

/** A stretch between motion windows long enough to report. Informational only. */
data class InactivityBlock(val startTs: Long, val endTs: Long, val kind: InactivityKind) {
    /** Length in minutes. */
    val minutes: Double get() = (endTs - startTs) / 60.0
}

/**
 * Result of [ActivityEstimate.estimate]. Always an estimate. There is deliberately no step count:
 * [stepsState] and [exerciseHrState] are [OuraScoreState.NOT_FROM_RING] so a view can render the
 * "Not available from ring" row. [hrLoad] is null when it could not be computed; [loadNote] says why.
 */
data class ActivityEstimateResult(
    val state: OuraScoreState,
    val motionMinutes: Double,
    val activeMinutes: Int,
    val inactivityBlocks: List<InactivityBlock>,
    val longestStillMin: Double?,
    val hrLoad: Double?,
    val loadNote: String,
    val zoneMinutes: List<Double>,
    val hrCoveredMin: Double,
    val hrCoverage: Double,
    val stepsState: OuraScoreState,
    val exerciseHrState: OuraScoreState,
    val configVersion: String,
    val isEstimate: Boolean = true,
    /** Estimated from the MET series; null when the day has none. */
    val steps: Int? = null,
    /** The unrounded per-minute estimates behind [steps], oldest first, as (minute start, steps). */
    val stepMinutes: List<Pair<Long, Double>> = emptyList(),
)

/** One night's total sleep; null when the night has no usable total. */
data class NightSleepTotal(val day: String, val totalSleepMin: Double?)

/** One day's HR-based activity load (from [ActivityEstimateResult.hrLoad]); null when unknown. */
data class DailyLoad(val day: String, val load: Double?)

/**
 * Input for [HrvFreeReadiness.score]. Histories are oldest first. [sleepHistory] and [sleepTimings]
 * INCLUDE last night; [priorRestingHr] and [dailyLoadHistory] EXCLUDE the value being judged
 * ([restingHrLastNight]; today, respectively). [previousNightScore] is the 0-100 [SleepScoreResult]
 * score for last night.
 */
data class ReadinessInput(
    val previousNightScore: Double?,
    val sleepNeedMin: Double = ScoringConfig.Sleep.defaultNeedMin,
    val sleepHistory: List<NightSleepTotal>,
    val restingHrLastNight: Double?,
    val priorRestingHr: List<Double?>,
    val tempDeviation: TempDeviationResult?,
    val dailyLoadHistory: List<DailyLoad>,
    val sleepTimings: List<NightTiming>,
)

/** How much history stands behind a readiness estimate. */
enum class ReadinessConfidence(val display: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High"),
}

/** Readiness bands. */
enum class ReadinessBand(val display: String) {
    HIGH("High"),
    MODERATE("Moderate"),
    LOW("Low"),
}

/**
 * Result of [HrvFreeReadiness.score]. [score] is null unless [state] is [OuraScoreState.ESTIMATE]; while
 * [OuraScoreState.BUILDING_BASELINE], [availableContributors] of [requiredContributors] is the progress.
 * [baselineDays] is the weakest of the history lengths behind the baselines and drives [confidence].
 */
data class ReadinessResult(
    val score: Int?,
    val scoreExact: Double?,
    val band: ReadinessBand?,
    val label: ScoreLabel?,
    val state: OuraScoreState,
    val statusNote: String,
    val contributors: List<Contributor>,
    val confidence: ReadinessConfidence,
    val baselineDays: Int,
    val availableContributors: Int,
    val requiredContributors: Int,
    val configVersion: String,
    val isEstimate: Boolean = true,
)
