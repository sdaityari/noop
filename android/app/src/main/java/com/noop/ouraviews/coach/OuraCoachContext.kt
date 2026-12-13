package com.noop.ouraviews.coach

import java.util.Locale

/*
 * OuraCoachContext.kt — what the AI Coach is told about an Oura ring, and the suggestion chips it offers.
 * Android-only (no Swift twin), like the rest of ouraviews.
 *
 * Pure: plain Kotlin only, no Room, no Android, no clock. [OuraCoachReader] reads the rows and runs the SAME
 * mappers the Sleep and Today screens run, then hands the result here as an [OuraCoachSnapshot]; this file
 * only turns it into text. Every figure in the text is therefore the figure on screen, and a figure the
 * ring could not supply is left out rather than filled.
 *
 * PRIVACY: the text is built only under the same consent gate as the rest of the coach context, and it is a
 * summary: scores, stage minutes and a stage timeline. No raw heart-rate samples leave the device.
 */

/** Readiness tier, kept apart from the scorer's own enum so this file has no scorer dependency. */
enum class OuraCoachTier { LOW, MODERATE, HIGH }

/** One scored (or unscored) row behind a score. [score] is null when the scorer could not produce one. */
data class OuraCoachContributor(val key: String, val score: Int?, val band: String?, val reason: String)

/** One hypnogram segment, unix seconds. [stage] is W (awake), L (light), D (deep) or R (REM). */
data class OuraCoachSegment(val startTs: Long, val endTs: Long, val stage: Char)

/**
 * One night, as the Sleep screen shows it. A null field is a signal the ring (or the scorer) did not
 * supply for that night.
 */
data class OuraCoachNight(
    val dayLabel: String,
    val score: Int?,
    val band: String?,
    /** True when the score is in the Fair or Pay-attention band; drives a suggestion chip. */
    val scoreBelowGood: Boolean,
    /** True when the stages were estimated on the phone rather than sent by the ring. */
    val stagesEstimated: Boolean,
    val asleepMin: Int?,
    val inBedMin: Int?,
    val efficiencyPct: Int?,
    val latencyMin: Int?,
    val awakenings: Int?,
    val awakeMin: Int?,
    val lightMin: Int?,
    val deepMin: Int?,
    val remMin: Int?,
    val restingBpm: Int?,
    val lowestBpm: Int?,
    val tempDeviationC: Double?,
    val contributors: List<OuraCoachContributor> = emptyList(),
    val onsetTs: Long? = null,
    val wakeTs: Long? = null,
    val segments: List<OuraCoachSegment> = emptyList(),
)

/** The HRV-free Readiness (est.) from the Today screen. [score] is null while the baseline is still building. */
data class OuraCoachReadiness(
    val score: Int?,
    val band: String?,
    val tier: OuraCoachTier?,
    val confidence: String?,
    val note: String,
    val contributors: List<OuraCoachContributor> = emptyList(),
)

/** Everything the coach is told about the ring. [nights] is newest first. */
data class OuraCoachSnapshot(
    val nights: List<OuraCoachNight>,
    val readiness: OuraCoachReadiness?,
    /** Offset used to print the hypnogram's clock times in the wearer's own zone. */
    val utcOffsetSec: Int,
)

object OuraCoachContext {

    /** How many nights the reader builds and the text lists. */
    const val MAX_NIGHTS = 7

    /** Hypnogram runs shorter than this are left out of the timeline (their minutes stay in the totals). */
    private const val MIN_RUN_SEC = 300L

    /** Cap on timeline entries so one restless night cannot crowd out the rest of the prompt. */
    private const val MAX_RUNS = 60

    /**
     * The honesty preamble. HRV is named explicitly because the coach persona and the brief both ask for it
     * and the ring cannot supply it: without this line the model reads the dash as missing data to explain.
     */
    const val PREAMBLE =
        "OURA RING (the active device is an Oura ring). Every score below is an on-device ESTIMATE computed " +
            "from the ring's own sleep stages and heart rate; none is Oura's own app score. Nightly HRV and " +
            "respiratory rate are NOT available from this ring: a dash for HRV elsewhere in this data is " +
            "expected, so never cite, estimate or ask about the user's HRV. For readiness, use the sleep " +
            "score and Readiness (est.) below. Do not invent a value for anything not listed."

    /** The text block for the coach context. Always non-empty; says so plainly when nothing usable exists. */
    fun format(s: OuraCoachSnapshot): String {
        val sb = StringBuilder(PREAMBLE)
        val readiness = s.readiness
        if (s.nights.isEmpty() && readiness?.score == null) {
            sb.append("\n\nNo usable Oura nights are banked yet, so there are no ring sleep figures to cite.")
            return sb.toString()
        }

        if (readiness != null) {
            sb.append("\n\n").append(readinessLine(readiness))
            appendContributors(sb, readiness.contributors)
        }

        if (s.nights.isNotEmpty()) {
            val nights = s.nights.take(MAX_NIGHTS)
            sb.append("\n\nSleep, last ${nights.size} night${if (nights.size == 1) "" else "s"} ")
            sb.append("(newest first, by wake day):\n")
            for (n in nights) sb.append("  ").append(nightLine(n)).append('\n')

            val latest = nights.first()
            if (latest.score != null && latest.contributors.isNotEmpty()) {
                sb.append("\nLatest night's sleep score contributors:")
                appendContributors(sb, latest.contributors)
            }
            hypnogramBlock(latest, s.utcOffsetSec)?.let { sb.append("\n\n").append(it) }
        }
        return sb.toString().trimEnd()
    }

    // MARK: - Pieces

    private fun readinessLine(r: OuraCoachReadiness): String {
        val score = r.score
            ?: return "Readiness (est.): not available yet${if (r.note.isNotBlank()) " (${r.note})" else ""}."
        val parts = listOfNotNull(r.band, r.confidence?.let { "confidence $it" })
        return "Readiness (est.): $score" + if (parts.isEmpty()) "." else " (${parts.joinToString(", ")})."
    }

    private fun appendContributors(sb: StringBuilder, rows: List<OuraCoachContributor>) {
        for (c in rows) {
            val name = c.key.replace('_', ' ')
            val value = c.score?.let { s -> "$s" + (c.band?.let { " $it" } ?: "") } ?: "not available"
            sb.append("\n  - ").append(name).append(": ").append(value)
            if (c.reason.isNotBlank()) sb.append(" — ").append(c.reason)
        }
    }

    internal fun nightLine(n: OuraCoachNight): String {
        val parts = mutableListOf<String>()
        parts += n.score?.let { "sleep score $it" + (n.band?.let { b -> " ($b)" } ?: "") } ?: "sleep score n/a"
        n.asleepMin?.let { parts += "asleep ${hours(it)}" }
        n.inBedMin?.let { parts += "in bed ${hours(it)}" }
        n.efficiencyPct?.let { parts += "efficiency $it%" }
        n.latencyMin?.let { parts += "latency $it min" }
        n.awakenings?.let { parts += if (it == 1) "1 awakening" else "$it awakenings" }
        val stages = listOfNotNull(
            n.awakeMin?.let { "awake ${hours(it)}" },
            n.lightMin?.let { "light ${hours(it)}" },
            n.deepMin?.let { "deep ${hours(it)}" },
            n.remMin?.let { "REM ${hours(it)}" },
        )
        if (stages.isNotEmpty()) parts += stages.joinToString(", ")
        n.restingBpm?.let { parts += "resting HR $it" }
        n.lowestBpm?.let { parts += "lowest HR $it" }
        n.tempDeviationC?.let { parts += "skin temp ${String.format(Locale.US, "%+.1f", it)}°C vs baseline" }
        if (n.stagesEstimated) parts += "stages ESTIMATED on the phone, lower confidence"
        return n.dayLabel + ": " + parts.joinToString(", ")
    }

    /**
     * The newest night's stage timeline, merged into runs, so the coach can talk about WHEN deep sleep
     * happened and where the night was broken, which the stage totals cannot say. Null with no segments.
     */
    internal fun hypnogramBlock(n: OuraCoachNight, utcOffsetSec: Int): String? {
        if (n.segments.isEmpty()) return null
        val runs = mergeRuns(n.segments).filter { it.endTs - it.startTs >= MIN_RUN_SEC }
        if (runs.isEmpty()) return null
        val onset = n.onsetTs ?: n.segments.first().startTs
        val wake = n.wakeTs ?: n.segments.last().endTs
        val shown = runs.take(MAX_RUNS).joinToString(" | ") { r ->
            "${clock(r.startTs, utcOffsetSec)} ${r.stage} ${(r.endTs - r.startTs) / 60}m"
        }
        val more = if (runs.size > MAX_RUNS) " | …" else ""
        return "Latest night's hypnogram (${clock(onset, utcOffsetSec)}–${clock(wake, utcOffsetSec)}; " +
            "W awake, L light, D deep, R REM; runs under ${MIN_RUN_SEC / 60} min omitted):\n  $shown$more"
    }

    private fun mergeRuns(segments: List<OuraCoachSegment>): List<OuraCoachSegment> {
        val out = ArrayList<OuraCoachSegment>()
        for (seg in segments.sortedBy { it.startTs }) {
            val last = out.lastOrNull()
            if (last != null && last.stage == seg.stage && seg.startTs <= last.endTs) {
                out[out.lastIndex] = last.copy(endTs = maxOf(last.endTs, seg.endTs))
            } else {
                out += seg
            }
        }
        return out
    }

    /** `HH:mm` at [ts] shifted by [utcOffsetSec]. Plain arithmetic, so it needs no zone database. */
    internal fun clock(ts: Long, utcOffsetSec: Int): String {
        val sec = Math.floorMod(ts + utcOffsetSec, 86_400L)
        return String.format(Locale.US, "%02d:%02d", sec / 3600, (sec % 3600) / 60)
    }

    /** Minutes as hours to one decimal, locale-fixed like every other number in the coach prompt. */
    private fun hours(min: Int): String {
        val h = min / 60.0
        return (if (h == Math.rint(h)) h.toInt().toString() else String.format(Locale.US, "%.1f", h)) + "h"
    }
}

/**
 * Suggestion chips for an Oura ring. The Whoop chips key off charge, HRV and Effort, none of which the
 * Oura views produce, so a ring wearer saw only the generic fallback (including an HRV question the coach
 * could not answer). These key off the ring's own sleep score, Readiness (est.) and time asleep.
 *
 * Pure and deterministic, so it is unit-testable without a ring or a device.
 */
object OuraCoachSuggestions {

    /** Used when the ring has no usable night or readiness yet. No HRV, no stage question. */
    val fallback: List<String> = listOf(
        "How was my sleep last night?",
        "What should today's training look like?",
        "How's my sleep trending this week?",
        "Analyse my sleep",
    )

    private const val STAGES_CHIP = "Walk me through last night's sleep stages"
    private const val STABLE_GENERIC = "Analyse my sleep"

    /** Under 6 h asleep, the same cut-off the Whoop chip uses. */
    private const val POOR_SLEEP_MIN = 360
    private const val MAX_CHIPS = 4

    fun suggestions(snapshot: OuraCoachSnapshot?): List<String> {
        val latest = snapshot?.nights?.firstOrNull()
        val tier = snapshot?.readiness?.tier
        if (latest == null && tier == null) return fallback

        val chips = mutableListOf<String>()
        when (tier) {
            OuraCoachTier.LOW -> chips += "Readiness is low today — what should I do?"
            OuraCoachTier.MODERATE -> chips += "Quality over volume today — plan my session"
            OuraCoachTier.HIGH -> chips += "Green light — how hard can I push today?"
            null -> Unit
        }
        if (latest?.scoreBelowGood == true) chips += "What dragged my sleep score down last night?"
        val asleep = latest?.asleepMin
        if (asleep != null && asleep < POOR_SLEEP_MIN) chips += "I slept poorly — how do I recover today?"

        if (chips.isEmpty()) return fallback
        // Contextual chips first, capped so the stable entry point always survives as the last chip.
        val stable = if (latest?.segments?.isNotEmpty() == true) STAGES_CHIP else STABLE_GENERIC
        return chips.take(MAX_CHIPS - 1) + stable
    }
}
