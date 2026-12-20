package com.noop.ouraviews.sleep

import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.OuraScoreState
import com.noop.analytics.oura.SleepStage

/*
 * OuraSleepUiState.kt — the immutable state the Oura Sleep screen renders.
 *
 * Everything here is plain data built by [OuraSleepMapper] from repository rows and the on-device
 * scorers in com.noop.analytics.oura. Every score is an ESTIMATE computed on the phone; there is no
 * external ground truth for this ring, so the UI labels it as one (see [SleepScoreUi.isEstimate]).
 * Respiratory rate is not obtainable from the ring and is never carried here; the screen renders it as a
 * permanent "Not available from ring" row. HRV is carried only as the ring's own reported value
 * ([OuraSleepUiState.hrv], from its 0x5D buckets), never computed from R-R.
 */

/** What the screen is showing as a whole. */
enum class OuraSleepStatus {
    /** First load, before the repository has answered. */
    LOADING,

    /** No usable ring night for this selection (nothing banked, or no hypnogram). */
    NO_RING_DATA,

    /** A night exists; [OuraSleepUiState.partialReasons] says whether it is a partial one. */
    READY,
}

/**
 * Why the Sleep screen has nothing to show, so each cause reads differently instead of one generic line.
 * Only meaningful while [OuraSleepStatus.NO_RING_DATA].
 */
enum class OuraSleepEmptyReason {
    /** No sleep session at all is stored for this ring in the lookback window. */
    NO_SESSION,

    /** Reading the stored sessions failed; the data may well be there. */
    READ_FAILED,

    /** Sessions are stored but none is long enough to show as a night. */
    NO_USABLE_STAGES,

    /** The ring recorded a sleep window (bedtime and wake time) but sent no stages, so there is no score. */
    WINDOW_ONLY,
}

/** Why a night is flagged "partial". A night can carry several. */
enum class PartialReason {
    /** Time in bed is short (the ring was removed or the session was cut). */
    SHORT_SESSION,

    /** The ring's staging was too sparse to score REM / deep. */
    SPARSE_STAGING,

    /** Overnight heart-rate coverage was too thin for a lowest-HR reading. */
    LOW_HR_COVERAGE,
}

/** The date selector. [dateLabel] is already formatted for the user's locale by the mapper's caller. */
@Immutable
data class NightSelectorUi(
    val dateLabel: String,
    /** 0 = the newest night; larger = further back. */
    val offset: Int,
    val canGoOlder: Boolean,
    val canGoNewer: Boolean,
    val nightCount: Int,
)

/**
 * The score ring. [value] is null unless [state] is [OuraScoreState.ESTIMATE]. While
 * [OuraScoreState.BUILDING_BASELINE], [availableContributors] of [requiredContributors] is the progress.
 */
@Immutable
data class SleepScoreUi(
    val value: Int?,
    val bandLabel: String?,
    val state: OuraScoreState,
    val note: String,
    val availableContributors: Int,
    val requiredContributors: Int,
    val isEstimate: Boolean = true,
)

/** One contributor row. [key] is the scorer's stable key, used by the screen to pick the localised name. */
@Immutable
data class ContributorUi(
    val key: String,
    val score: Int?,
    val bandLabel: String?,
    val state: OuraScoreState,
    val reasonCode: String,
    val reason: String,
    val weightPercent: Int,
)

/** Time asleep / time in bed / efficiency / latency. Null fields are shown as "not available". */
@Immutable
data class SleepSummaryUi(
    val totalSleepMin: Int,
    val timeInBedMin: Int,
    /** Asleep / (asleep + awake) inside the ring's session, 0-100. NOT asleep / time in bed. */
    val efficiencyPercent: Int?,
    /** Null when the ring's session starts after sleep onset, so latency is unobservable. */
    val latencyMin: Int?,
    val awakenings: Int,
)

/** One hypnogram segment, unix seconds. */
@Immutable
data class StageSegmentUi(val startTs: Long, val endTs: Long, val stage: SleepStage)

/** The ring's own hypnogram plus minutes per stage. NOOP never re-stages the night. */
@Immutable
data class StagesUi(
    val onsetTs: Long,
    val wakeTs: Long,
    val segments: List<StageSegmentUi>,
    val awakeMin: Double,
    val lightMin: Double,
    val deepMin: Double,
    val remMin: Double,
)

/** The ring's own sleep window for a night that has no stages. Unix seconds. */
@Immutable
data class SleepWindowUi(val startTs: Long, val endTs: Long, val timeInBedMin: Int)

/** One 5-minute median heart-rate bucket. */
@Immutable
data class HrBucketUi(val ts: Long, val bpm: Double)

/**
 * Overnight HR. [buckets] are the 5-minute medians (gaps are simply missing buckets, never filled).
 * [lowestBpm] / [lowestTs] come from the scorer and mark the lowest bucket on the curve.
 */
@Immutable
data class OvernightHrUi(
    val state: OuraScoreState,
    val buckets: List<HrBucketUi>,
    val windowStartTs: Long,
    val windowEndTs: Long,
    val lowestBpm: Int?,
    val lowestTs: Long?,
    val restingBpm: Int?,
    val coveragePercent: Int,
    val note: String,
)

/** Skin-temperature deviation chip. Deviations are null while [state] is BUILDING_BASELINE. */
@Immutable
data class SkinTempUi(
    val state: OuraScoreState,
    val statusText: String,
    val deviationC: Double?,
    val tonightC: Double?,
    val baselineNights: Int,
    val nightsNeeded: Int,
    val baselineIsShort: Boolean,
)

/** The whole screen. */
@Immutable
data class OuraSleepUiState(
    val status: OuraSleepStatus,
    val selector: NightSelectorUi,
    val score: SleepScoreUi?,
    val partialReasons: List<PartialReason> = emptyList(),
    val contributors: List<ContributorUi> = emptyList(),
    val summary: SleepSummaryUi? = null,
    val stages: StagesUi? = null,
    val hr: OvernightHrUi? = null,
    val skinTemp: SkinTempUi? = null,
    val configVersion: String = "",
    /** Why [status] is [OuraSleepStatus.NO_RING_DATA]; ignored otherwise. */
    val emptyReason: OuraSleepEmptyReason = OuraSleepEmptyReason.NO_SESSION,
    /** Set with [OuraSleepEmptyReason.WINDOW_ONLY]: the ring's bedtime and wake time. */
    val window: SleepWindowUi? = null,
    /**
     * True when [stages] were estimated on this phone (experimental switch), not supplied by the ring. An
     * estimated night carries no score and no contributors.
     */
    val stagesEstimated: Boolean = false,
    /** The user's own recent-night stage averages, or null when fewer than 3 earlier nights have stages. */
    val stageAverages: StageAveragesUi? = null,
    /**
     * The ring-reported HRV for the shown night (or, with no sleep session, the newest night that has any).
     * Null when the ring sent no 0x5D buckets for it.
     */
    val hrv: OuraHrvNight? = null,
) {
    companion object {
        /** The state before the first read lands. */
        val Loading = OuraSleepUiState(
            status = OuraSleepStatus.LOADING,
            selector = NightSelectorUi("", 0, canGoOlder = false, canGoNewer = false, nightCount = 0),
            score = null,
        )
    }
}
