package com.noop.ouraviews.common

import androidx.compose.runtime.Immutable
import com.noop.ouraviews.today.RingLinkUi
import com.noop.ouraviews.today.RingWearUi

/*
 * OuraCommonModels.kt — state shared by the Oura detail screens (heart rate, temperature, readiness,
 * activity): the day selector, the ring status chip and the whole-screen status.
 */

/** What a detail screen is showing as a whole. A failed read is [ERROR], never an empty ring. */
enum class OuraScreenStatus { LOADING, ERROR, NO_DATA, READY }

/** The day selector. [offset] 0 is today; larger is further back. */
@Immutable
data class DayNavUi(
    val dateLabel: String = "",
    val offset: Int = 0,
    val canGoOlder: Boolean = false,
    val canGoNewer: Boolean = false,
)

/** Connection, battery and wear for the status chip. Wear is live-only, so UNKNOWN when offline. */
@Immutable
data class RingChipUi(
    val link: RingLinkUi = RingLinkUi.DISCONNECTED,
    val batteryPct: Int? = null,
    val wear: RingWearUi = RingWearUi.UNKNOWN,
)
