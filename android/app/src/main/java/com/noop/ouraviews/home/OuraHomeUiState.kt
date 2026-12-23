package com.noop.ouraviews.home

import androidx.compose.runtime.Immutable
import com.noop.analytics.oura.RingStress
import com.noop.ouraviews.common.SeriesChartModel

/*
 * OuraHomeUiState.kt — the immutable state behind the "Right now" tiles and the trend stack on Today. The
 * rings, contributors and ring status stay in OuraTodayUiState; this adds what the redesign needs beyond
 * them. Plain data only: the composables format numbers and dates, so nothing here is locale-bound.
 * Every figure that is derived on the phone is an estimate, and one the ring cannot supply is null.
 */

/** The six trend charts, in display order. */
enum class HomeTrendMetric { HEART_RATE, SPO2, CALORIES, TEMP_DEVIATION, SLEEP, BATTERY }

/** Why a trend chart does or does not have a line to draw. */
enum class HomeTrendStatus {
    LOADING,
    FAILED,
    READY,

    /** Loaded, but nothing in the selected range. */
    NO_DATA,

    /** A nightly value has no 24-hour trend; a 7 or 30 day range shows it. */
    NEEDS_LONGER_RANGE,

    /** The Blood Oxygen candidate toggle in Settings is off. */
    OFF_IN_SETTINGS,
}

/**
 * One trend chart. For [HomeTrendMetric.HEART_RATE], [showsResting] says the line is the nightly resting
 * rate (7 and 30 day ranges) rather than the 24-hour heart-rate curve. [dayStartTs] is one entry per slot
 * for a per-day chart and empty for a time-stamped one, whose x values are unix seconds.
 */
@Immutable
data class HomeTrendUi(
    val metric: HomeTrendMetric,
    val status: HomeTrendStatus,
    val chart: SeriesChartModel? = null,
    val showsResting: Boolean = false,
    val latest: Double? = null,
    val average: Double? = null,
    val daysWithValue: Int = 0,
    val requestedDays: Int = 0,
    val dayStartTs: List<Long> = emptyList(),
)

/** Blood Oxygen candidate tile. [percent] is non-null only when [availability] is AVAILABLE. */
enum class HomeSpo2Availability { LOADING, OFF, NO_DATA, AVAILABLE }

@Immutable
data class HomeSpo2Ui(
    val availability: HomeSpo2Availability = HomeSpo2Availability.LOADING,
    val percent: Int? = null,
    val dayStartTs: Long? = null,
)

/** The newest nightly resting heart rate and the local day it belongs to. */
@Immutable
data class HomeRestingUi(val bpm: Int, val dayStartTs: Long)

/** Last night's average HRV in ms; [computed] when worked out on the phone rather than sent by the ring. */
@Immutable
data class HomeHrvUi(val avgMs: Int, val computed: Boolean)

@Immutable
data class OuraHomeUiState(
    val range: HomeRange = HomeRange.D7,
    /** Heart rate from the connected ring right now; null when no live stream is running. */
    val liveBpm: Int? = null,
    /** The newest banked reading and when it was taken, for when there is no live one. */
    val lastBpm: Int? = null,
    val lastBpmTs: Long? = null,
    val spo2: HomeSpo2Ui = HomeSpo2Ui(),
    /** NOOP's stored HR-based estimate for today so far; null when none is stored. */
    val kcalToday: Int? = null,
    /** Absolute skin temperature of the newest stored night, degrees C. */
    val skinTempAbsC: Double? = null,
    val restingHr: HomeRestingUi? = null,
    val hrv: HomeHrvUi? = null,
    /** The stress estimate for right now; null while loading or when there is too little data. */
    val stress: RingStress.Result? = null,
    val stressLoading: Boolean = true,
    val trends: List<HomeTrendUi> = HomeTrendMetric.entries.map { HomeTrendUi(it, HomeTrendStatus.LOADING) },
) {
    fun trend(metric: HomeTrendMetric): HomeTrendUi? = trends.firstOrNull { it.metric == metric }

    companion object {
        val Loading = OuraHomeUiState()
    }
}
