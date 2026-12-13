package com.noop.ouraviews.trends

/**
 * One-shot hand-off so a Today tile can open the Trends screen already on its own metric, without
 * changing the Trends route (which the bottom bar and the More list match by string). Set just before
 * navigating; [OuraTrendsRoute] takes it once on arrival. Android-only.
 */
object OuraTrendsLaunch {
    @Volatile private var pending: TrendMetric? = null

    fun request(metric: TrendMetric) {
        pending = metric
    }

    /** The requested metric, or null. Reading clears it, so a later visit starts from the default. */
    fun consume(): TrendMetric? = pending.also { pending = null }
}
