package com.noop.ouraviews.common

import com.noop.analytics.AnalyticsEngine
import com.noop.data.SleepSession
import com.noop.ouraviews.today.OuraTodayMapper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * OuraDays.kt — local-day arithmetic and "which night belongs to this day", shared by the detail screens
 * so they cannot disagree with each other or with Today.
 */

/** One selected local day. [endTs] is the next local midnight; [asOfTs] never runs past the clock. */
data class OuraDay(val offset: Int, val startTs: Long, val endTs: Long, val nowSec: Long) {
    val isToday: Boolean get() = offset == 0
    val asOfTs: Long get() = if (isToday) nowSec else endTs - 1
}

/** Pure day helpers for one time zone. */
class OuraDays(val zone: TimeZone) {

    fun key(ts: Long): String = AnalyticsEngine.dayString(ts, zone.getOffset(ts * 1000L) / 1000L)

    fun day(offset: Int, nowSec: Long): OuraDay {
        val start = OuraTodayMapper.addDays(OuraTodayMapper.localDayStart(nowSec, zone), -offset, zone)
        return OuraDay(offset, start, OuraTodayMapper.addDays(start, 1, zone), nowSec)
    }

    fun label(ts: Long, pattern: String = "EEE d MMM"): String =
        SimpleDateFormat(pattern, Locale.getDefault()).apply { timeZone = zone }.format(Date(ts * 1000L))

    fun nav(day: OuraDay): DayNavUi = DayNavUi(
        dateLabel = label(day.startTs),
        offset = day.offset,
        canGoOlder = day.offset < MAX_OFFSET,
        canGoNewer = day.offset > 0,
    )

    /**
     * The night that woke on [day]. Today also accepts the newest night while it is still fresh by Today's
     * rule, so these screens and Today name the same night. [nights] is newest first.
     */
    fun nightFor(nights: List<SleepSession>, day: OuraDay): SleepSession? {
        val key = key(day.startTs)
        nights.firstOrNull { key(it.endTs) == key }?.let { return it }
        return nights.firstOrNull()?.takeIf {
            day.isToday && day.nowSec - it.endTs <= OuraTodayMapper.STALE_NIGHT_SEC
        }
    }

    companion object {
        const val MAX_OFFSET = 89
        const val SEC_PER_DAY = 86_400L
    }
}
