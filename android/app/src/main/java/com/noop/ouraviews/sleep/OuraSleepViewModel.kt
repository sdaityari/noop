package com.noop.ouraviews.sleep

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.noop.NoopApplication
import com.noop.analytics.AnalyticsEngine
import com.noop.analytics.oura.EstimatedHypnogram
import com.noop.analytics.oura.EstimatorInputsDump
import com.noop.analytics.oura.AcmWindow
import com.noop.analytics.oura.HrPoint
import com.noop.analytics.oura.MotionDedup
import com.noop.analytics.oura.MotionRow
import com.noop.analytics.oura.MotionWindow
import com.noop.data.OuraStreamMapping
import com.noop.data.SleepSession
import com.noop.data.WhoopRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * State holder for the Oura Sleep screen. Reads through the existing [WhoopRepository] only (no new
 * queries, no new tables), hands the rows to [OuraSleepMapper], and exposes one immutable
 * [OuraSleepUiState]. The Composable never sees a repository.
 *
 * Reads follow the registry's ACTIVE device id (the ring's own id, `oura-...`), never a raw BLE address.
 * Nothing here touches the network. Data is read when the active device, the selected night or [refresh]
 * changes; the screen calls [refresh] on resume, so a sync that finished while the screen was away shows
 * up, but a sync that lands while it is open does not redraw until the next resume or night change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OuraSleepViewModel internal constructor(
    app: Application,
    private val repo: WhoopRepository,
    private val activeDeviceId: StateFlow<String?>,
    private val fallbackDeviceId: () -> String,
    private val zone: TimeZone = TimeZone.getDefault(),
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
) : AndroidViewModel(app) {

    constructor(app: Application) : this(app, app as NoopApplication)

    private constructor(app: Application, noop: NoopApplication) : this(
        app = app,
        repo = noop.repository,
        activeDeviceId = noop.sourceCoordinator.activeDeviceId,
        fallbackDeviceId = { noop.activeDeviceId },
    )

    private val offset = MutableStateFlow(0)
    private val reload = MutableStateFlow(0)

    /** What the screen renders. */
    val state: StateFlow<OuraSleepUiState> = combine(activeDeviceId, offset, reload) { id, off, _ ->
        (id ?: fallbackDeviceId()) to off
    }
        .mapLatest { (id, off) -> load(id, off) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraSleepUiState.Loading)

    /** ◀: one night further back. The mapper clamps at the oldest banked night. */
    fun olderNight() = offset.update { it + 1 }

    /** ▶: one night closer to the newest. */
    fun newerNight() = offset.update { (it - 1).coerceAtLeast(0) }

    /** Jump to the newest night. */
    fun latestNight() = offset.update { 0 }

    /** Re-read from the repository (called on resume). */
    fun refresh() = reload.update { it + 1 }

    private suspend fun load(deviceId: String, off: Int): OuraSleepUiState = try {
        val now = nowSec()
        val from = now - LOOKBACK_DAYS * SEC_PER_DAY
        val dayKeyOf: (Long) -> String = { ts -> AnalyticsEngine.dayString(ts, zone.getOffset(ts * 1000L) / 1000L) }

        val sessions = repo.sleepSessionsForDevice(deviceId, from, now, limit = SESSION_LIMIT)
        val nights = OuraSleepMapper.selectNights(sessions, dayKeyOf)
        val night = nights.getOrNull(off.coerceIn(0, (nights.size - 1).coerceAtLeast(0)))

        val hr = night?.let { readHr(deviceId, it) }.orEmpty()
        val motion = night?.let { readMotion(deviceId, it) }
        val acm = night?.let { readAcm(deviceId, it) }
        val cfg = com.noop.ble.OuraCadencePrefs.read(getApplication())
        if (cfg.estimatedHypnogram && night != null) dumpEstimatorInputs(night, hr, motion, acm)

        val hrvNights = readHrvNights(deviceId, from, now, dayKeyOf)
        OuraSleepMapper.build(
            OuraSleepInputs(
                nights = nights,
                selectedOffset = off,
                hr = hr,
                motion = motion,
                acm = acm,
                skinTempByDay = readSkinTempByDay(deviceId, from, now, dayKeyOf),
                utcOffsetSec = night?.let { zone.getOffset(it.endTs * 1000L) / 1000 } ?: (zone.rawOffset / 1000),
                dayKeyOf = dayKeyOf,
                dateLabelOf = ::dateLabel,
                rawSessionCount = sessions.size,
                estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
            ),
        ).let { ui ->
            // Selected night's wake day when a session exists; otherwise the newest night with ring HRV, so
            // the card still works while the ring is sending no sleep session.
            ui.copy(
                hrv = if (night == null) {
                    hrvNights.firstOrNull()
                } else {
                    OuraHrvMapper.forDay(hrvNights, dayKeyOf(night.endTs))
                        // No 0x5D from the ring for this night: estimate it from the night's beat intervals.
                        ?: OuraHrvMapper.forDay(
                            OuraHrvMapper.nights(OuraRrHrv.read(repo, deviceId, listOf(night)), dayKeyOf),
                            dayKeyOf(night.endTs),
                        )?.copy(computed = true)
                },
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A failed read must not look like a clean night. Surface the empty state and leave a log line.
        Log.w(TAG, "Oura sleep read failed", e)
        OuraSleepUiState(
            status = OuraSleepStatus.NO_RING_DATA,
            selector = NightSelectorUi("", 0, canGoOlder = false, canGoNewer = false, nightCount = 0),
            score = null,
            emptyReason = OuraSleepEmptyReason.READ_FAILED,
        )
    }

    /** The ring's own 0x5D HRV buckets (stored as OURA_HRV events), grouped into nights, newest first. */
    private suspend fun readHrvNights(
        deviceId: String,
        from: Long,
        to: Long,
        dayKeyOf: (Long) -> String,
    ): List<OuraHrvNight> {
        val buckets = repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_HRV, from, to, limit = HRV_LIMIT)
            .mapNotNull { OuraHrvMapper.parse(it.ts, it.payloadJSON) }
        return OuraHrvMapper.nights(buckets, dayKeyOf)
    }

    /** Raw 0x47 rows from the last [readMotion], before de-duplication, for the inputs dump. */
    private var lastMotionRaw: List<MotionRow> = emptyList()

    /**
     * Write what the estimator sees for [night] to `<filesDir>/diagnostics/oura-hypno-inputs.json` (private,
     * leaves the phone only through the user's own "Share raw capture"). Best effort; never throws.
     */
    private fun dumpEstimatorInputs(night: SleepSession, hr: List<HrPoint>, motion: List<MotionWindow>?, acm: List<AcmWindow>?) {
        runCatching {
            val est = EstimatedHypnogram.estimate(night.effectiveStartTs, night.endTs, hr, motion, acm)
            val json = EstimatorInputsDump.json(
                night.effectiveStartTs, night.endTs, hr, lastMotionRaw, motion.orEmpty(),
                est?.let { EstimatorInputsDump.stageLetters(it.segments) },
                acm.orEmpty(),
            )
            val dir = java.io.File(getApplication<android.app.Application>().filesDir, "diagnostics").apply { mkdirs() }
            java.io.File(dir, "oura-hypno-inputs.json").writeText(json)
        }
    }

    private suspend fun readHr(deviceId: String, night: SleepSession): List<HrPoint> =
        repo.hrSamplesForDevice(deviceId, night.effectiveStartTs, night.endTs).map { HrPoint(it.ts, it.bpm) }

    /** The ring's 0x72 accelerometer periods inside the session, oldest first. Null when none are banked. */
    private suspend fun readAcm(deviceId: String, night: SleepSession): List<AcmWindow>? =
        repo.eventsByKind(deviceId, OuraStreamMapping.EVENT_ACM, night.effectiveStartTs, night.endTs, limit = ACM_LIMIT)
            .mapNotNull { row ->
                val o = runCatching { JSONObject(row.payloadJSON) }.getOrNull() ?: return@mapNotNull null
                val a0 = o.optInt("a0", -1); val a1 = o.optInt("a1", -1); val a2 = o.optInt("a2", -1)
                if (a0 < 0 || a1 < 0 || a2 < 0) null else AcmWindow(row.ts, a0 + a1 + a2)
            }
            .sortedBy { it.ts }
            .ifEmpty { null }

    /**
     * The ring's own motion windows inside the session. Null (unavailable) when no window exists at all:
     * the ring logs motion only when it moves, so an empty read cannot be told apart from "never synced",
     * and treating it as a perfectly still night would flatter the restfulness contributor.
     */
    private suspend fun readMotion(deviceId: String, night: SleepSession): List<MotionWindow>? {
        val windows = repo.events(deviceId, night.effectiveStartTs, night.endTs)
            .asSequence()
            .filter { it.kind == OuraStreamMapping.EVENT_MOTION }
            .mapNotNull { row ->
                val seconds = runCatching { JSONObject(row.payloadJSON).optInt("motion_seconds", -1) }.getOrDefault(-1)
                if (seconds < 0) null else MotionRow(row.ts, seconds, row.payloadJSON)
            }
            .toList()
        val collapsed = MotionDedup.collapse(windows)
        if (collapsed.size != windows.size) {
            Log.i(TAG, "Oura motion: collapsed ${windows.size - collapsed.size} duplicate 0x47 rows (${windows.size} -> ${collapsed.size})")
        }
        lastMotionRaw = windows
        return MotionDedup.toWindows(collapsed).ifEmpty { null }
    }

    /**
     * Wear-gated nightly mean skin temperature (degC) by wake-day, from the stored daily metrics. The
     * NOOP-computed sibling id wins where both have a value. A night without one is simply absent; it is
     * never filled from raw samples, so every night in the baseline uses the same definition.
     */
    private suspend fun readSkinTempByDay(
        deviceId: String,
        from: Long,
        to: Long,
        dayKeyOf: (Long) -> String,
    ): Map<String, Double> {
        val fromDay = dayKeyOf(from)
        val toDay = dayKeyOf(to)
        val out = HashMap<String, Double>()
        // Includes my-whoop-noop, where the engine banks scores if the ring was not active at launch.
        for (id in listOf(deviceId) + repo.computedSourceIds(deviceId).asReversed()) {
            for (m in repo.dailyMetrics(id, fromDay, toDay)) m.skinTempC?.let { out[m.day] = it }
        }
        return out
    }

    private fun dateLabel(wakeTs: Long): String =
        SimpleDateFormat("EEE d MMM", Locale.getDefault()).apply { timeZone = zone }.format(Date(wakeTs * 1000L))

    private companion object {
        const val TAG = "OuraSleepVM"
        const val LOOKBACK_DAYS = 120L
        const val SEC_PER_DAY = 86_400L
        const val SESSION_LIMIT = 500
        const val HRV_LIMIT = 60_000
        const val ACM_LIMIT = 20_000
    }
}
