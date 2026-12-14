package com.noop.ouraviews.trends

/**
 * One-shot hand-off so a Today tile can open the Trends screen already on its own metric (and, for the
 * intraday ones, on the 24-hour range), without changing the Trends route, which the bottom bar and the
 * More list match by string. Set just before navigating; [OuraTrendsRoute] takes it once on arrival.
 * Android-only.
 */
object OuraTrendsLaunch {
    data class Request(val metric: TrendMetric, val range: TrendRange?)

    @Volatile private var pending: Request? = null

    fun request(metric: TrendMetric, range: TrendRange? = null) {
        pending = Request(metric, range)
    }

    /** The pending request, or null. Reading clears it, so a later visit starts from the default. */
    fun consume(): Request? = pending.also { pending = null }
}
