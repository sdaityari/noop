package com.noop.ouraviews.today

import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.OuraScoreState
import com.noop.ouraviews.sleep.ContributorUi

/*
 * OuraTodayUiState.kt — the immutable state the Oura Today screen renders.
 *
 * Plain data built by [OuraTodayMapper] from repository rows and the on-device scorers in
 * com.noop.analytics.oura. Every score here is an ESTIMATE computed on the phone; there is no external
 * ground truth for this ring, so the UI labels each ring as one. HRV, respiratory rate and step totals
 * are not obtainable from the ring and are never carried here; the screen renders them as permanent
 * "Not available from ring" rows.
 */

/** What the screen is showing as a whole. */
enum class OuraTodayStatus {
    /** First load, before the repository has answered. */
    LOADING,

    /** The active ring needs pairing before it can supply anything. */
    NOT_PAIRED,

    /** Ring paired, but nothing usable is banked yet. */
    NO_DATA,

    /** At least one ring has something to show; each ring carries its own [OuraScoreState]. */
    READY,
}

/** The three rings, in display order. */
enum class TodayRingKind { SLEEP, READINESS, ACTIVITY }

/**
 * One score ring. [value] is null unless [state] is [OuraScoreState.ESTIMATE]. While
 * [OuraScoreState.BUILDING_BASELINE], [availableInputs] of [requiredInputs] is the progress.
 * [isEstimate] is always true: nothing on this screen is a measured score.
 */
@Immutable
data class TodayRingUi(
    val kind: TodayRingKind,
    val value: Int?,
    val state: OuraScoreState,
    val bandLabel: String?,
    val availableInputs: Int,
    val requiredInputs: Int,
    val note: String,
    val isEstimate: Boolean = true,
)

/** Which HR-based activity fact a row carries. */
enum class ActivityFactKey { STEPS, MOTION_MINUTES, ACTIVE_MINUTES, LONGEST_STILL_MINUTES, HR_COVERAGE_PERCENT }

/** One Activity row. [value] is null (and [state] not ESTIMATE) when the input does not exist. */
@Immutable
data class ActivityFactUi(val key: ActivityFactKey, val value: Double?, val state: OuraScoreState)

/**
 * The key stats row. Each value is null when its input is missing; the matching state says why
 * (BUILDING_BASELINE for temperature while the baseline is short, NO_DATA_YET otherwise).
 */
@Immutable
data class TodayStatsUi(
    val lowestBpm: Int?,
    val lowestState: OuraScoreState,
    val tempDeviationC: Double?,
    val tempState: OuraScoreState,
    val tempBaselineNights: Int,
    val tempNightsNeeded: Int,
    val timeAsleepMin: Int?,
)

/** Where the ring's link is. There is no "history draining" signal, so syncing is link plus a pull. */
enum class RingLinkUi { DISCONNECTED, CONNECTING, CONNECTED }

/** Live wear state. Inferred from the live stream only and never stored, so it is UNKNOWN offline. */
enum class RingWearUi { WORN, CHARGING, OFF, UNKNOWN }

/**
 * The ring status line. [batteryIsLive] is false when the percentage is the last banked reading, in
 * which case [batteryTs] says when it was taken. [lastDataTs] is the newest banked ring record, which is
 * what "last sync" means for this ring (it has no manual sync stamp). [syncing] is true while the ring is
 * connecting or a pull is in flight.
 */
@Immutable
data class RingStatusUi(
    val link: RingLinkUi = RingLinkUi.DISCONNECTED,
    val batteryPct: Int? = null,
    val batteryIsLive: Boolean = false,
    val batteryTs: Long? = null,
    val charging: Boolean = false,
    val wear: RingWearUi = RingWearUi.UNKNOWN,
    val lastDataTs: Long? = null,
    val syncing: Boolean = false,
)

/** The whole screen. */
@Immutable
data class OuraTodayUiState(
    val status: OuraTodayStatus,
    val dateLabel: String,
    val rings: List<TodayRingUi> = emptyList(),
    val sleepContributors: List<ContributorUi> = emptyList(),
    val readinessContributors: List<ContributorUi> = emptyList(),
    val activityFacts: List<ActivityFactUi> = emptyList(),
    val stats: TodayStatsUi? = null,
    val readinessConfidence: String? = null,
    val ring: RingStatusUi = RingStatusUi(),
    val configVersion: String = "",
) {
    fun ring(kind: TodayRingKind): TodayRingUi? = rings.firstOrNull { it.kind == kind }

    companion object {
        /** The state before the first read lands. */
        val Loading = OuraTodayUiState(status = OuraTodayStatus.LOADING, dateLabel = "")
    }
}
