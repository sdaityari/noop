package com.noop.ouraviews.sleep

import com.noop.analytics.oura.SleepSegment
import com.noop.analytics.oura.SleepStage

/**
 * Average minutes per stage over the user's own recent nights, used to say "+12 min vs your 14-night
 * average" next to a stage. Computed on-device from nights that already have a hypnogram; a night without
 * stages is skipped, never filled. With fewer than [MIN_NIGHTS] usable nights there is no average at all,
 * so the screen falls back to the share-of-night and never shows a delta built from one or two nights.
 * Android-only (the ring-first screens have no Swift twin).
 */
data class StageAveragesUi(
    val nights: Int,
    val awakeMin: Double,
    val lightMin: Double,
    val deepMin: Double,
    val remMin: Double,
)

object StageAverages {
    const val WINDOW_NIGHTS = 14
    const val MIN_NIGHTS = 3

    /** [olderNights] is the segment list of each earlier night, newest first; only the first [WINDOW_NIGHTS] count. */
    fun compute(olderNights: List<List<SleepSegment>>): StageAveragesUi? {
        val usable = olderNights.take(WINDOW_NIGHTS).filter { it.isNotEmpty() }
        if (usable.size < MIN_NIGHTS) return null
        fun mean(stage: SleepStage): Double = usable.sumOf { night ->
            night.filter { it.stage == stage }.sumOf { (it.endTs - it.startTs).coerceAtLeast(0L) } / 60.0
        } / usable.size
        return StageAveragesUi(
            nights = usable.size,
            awakeMin = mean(SleepStage.WAKE),
            lightMin = mean(SleepStage.LIGHT),
            deepMin = mean(SleepStage.DEEP),
            remMin = mean(SleepStage.REM),
        )
    }

    /** Whole-minute difference, tonight minus the average. Null when there is no average. */
    fun deltaMin(tonightMin: Double, averageMin: Double?): Int? =
        averageMin?.let { Math.round(tonightMin - it).toInt() }
}
