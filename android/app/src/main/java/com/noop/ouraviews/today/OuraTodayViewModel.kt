package com.noop.ouraviews.today

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.noop.NoopApplication
import com.noop.ble.OuraLiveSource
import com.noop.data.WhoopRepository
import com.noop.oura.OuraWearState
import com.noop.ui.ProfileStore
import java.util.TimeZone
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The live ring signals the screen shows beside the banked rows. Injected so the source of each is one
 * place (the source coordinator) and nothing here ever opens a connection of its own.
 */
internal class RingSignals(
    val batteryPct: StateFlow<Int?>,
    val wear: StateFlow<OuraWearState?>,
    val link: StateFlow<OuraLiveSource.LinkPhase>,
    val needsPairing: StateFlow<String?>,
    /** Asks the active ring's own source to reconnect. A no-op when no ring is the live source. */
    val reconnect: () -> Unit,
)

/**
 * State holder for the Oura Today screen. Reads through the existing [WhoopRepository] only (no new
 * queries, no new tables, no migration), hands the rows to [OuraTodayMapper], and exposes one immutable
 * [OuraTodayUiState]. The Composable never sees a repository.
 *
 * Reads follow the registry's ACTIVE device id (the ring's own id, `oura-...`) and the NOOP-computed
 * `-noop` sibling for daily metrics, never a raw BLE address. Nothing here touches the network and no BLE
 * command is sent: pulling to sync re-reads the database and, only if the ring's link is down, asks the
 * ring's own source to reconnect (the ring fetches its history by itself on a timer).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OuraTodayViewModel internal constructor(
    app: Application,
    private val repo: WhoopRepository,
    private val activeDeviceId: StateFlow<String?>,
    private val fallbackDeviceId: () -> String,
    private val signals: RingSignals,
    private val maxHrBpm: () -> Int,
    private val zone: TimeZone = TimeZone.getDefault(),
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000L },
) : AndroidViewModel(app) {

    constructor(app: Application) : this(app, app as NoopApplication)

    private constructor(app: Application, noop: NoopApplication) : this(
        app = app,
        repo = noop.repository,
        activeDeviceId = noop.sourceCoordinator.activeDeviceId,
        fallbackDeviceId = { noop.activeDeviceId },
        signals = RingSignals(
            batteryPct = noop.sourceCoordinator.ouraBatteryPct,
            wear = noop.sourceCoordinator.ouraWearState,
            link = noop.sourceCoordinator.ouraLinkPhase,
            needsPairing = noop.sourceCoordinator.ouraNeedsPairing,
            reconnect = { noop.sourceCoordinator.reconnectActiveRing() },
        ),
        maxHrBpm = { ProfileStore.from(app).hrMax },
    )

    private val reload = MutableStateFlow(0)
    private val pulling = MutableStateFlow(false)

    /** The database reads, shared with the AI Coach so both are handed the same numbers. */
    private val reader = OuraTodayRowsReader(repo, zone, maxHrBpm, nowSec)

    private val rows: StateFlow<OuraTodayRows?> = combine(activeDeviceId, reload) { id, _ -> id ?: fallbackDeviceId() }
        .mapLatest { load(it) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private class Live(
        val link: RingLinkUi,
        val batteryPct: Int?,
        val wear: RingWearUi,
        val needsPairing: Boolean,
    )

    private val live: StateFlow<Live> = combine(
        signals.link, signals.batteryPct, signals.wear, signals.needsPairing,
    ) { link, battery, wear, pairing ->
        Live(
            link = when (link) {
                OuraLiveSource.LinkPhase.DISCONNECTED -> RingLinkUi.DISCONNECTED
                OuraLiveSource.LinkPhase.CONNECTING, OuraLiveSource.LinkPhase.AUTHENTICATING -> RingLinkUi.CONNECTING
                OuraLiveSource.LinkPhase.AUTHENTICATED -> RingLinkUi.CONNECTED
            },
            batteryPct = battery,
            wear = when (wear) {
                OuraWearState.WORN -> RingWearUi.WORN
                OuraWearState.CHARGING -> RingWearUi.CHARGING
                OuraWearState.OFF -> RingWearUi.OFF
                OuraWearState.UNKNOWN, null -> RingWearUi.UNKNOWN
            },
            needsPairing = pairing != null,
        )
    }.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000),
        Live(RingLinkUi.DISCONNECTED, null, RingWearUi.UNKNOWN, false),
    )

    /** What the screen renders. */
    val state: StateFlow<OuraTodayUiState> = combine(rows, live, pulling) { r, l, pull ->
        if (r == null) {
            OuraTodayUiState.Loading
        } else {
            OuraTodayMapper.build(inputs(r, l, pull))
        }
    }
        // The rings widget shows what this screen shows.
        .onEach { com.noop.widget.RingsWidgetRefresh.publish(getApplication<Application>(), it) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OuraTodayUiState.Loading)

    /** Re-read from the repository (called on resume). */
    fun refresh() = reload.update { it + 1 }

    /**
     * Pull-to-sync. There is no manual history fetch for the ring (it pulls its own history every few
     * minutes), so this re-reads what has been banked and, only when the link is fully down, asks the
     * ring's own source to reconnect. It never reconnects a live link and never sends a command.
     */
    fun pullToSync() {
        pulling.value = true
        if (signals.link.value == OuraLiveSource.LinkPhase.DISCONNECTED) signals.reconnect()
        reload.update { it + 1 }
        viewModelScope.launch {
            delay(PULL_INDICATOR_MS)
            pulling.value = false
        }
    }

    private fun inputs(r: OuraTodayRows, l: Live, pull: Boolean): OuraTodayInputs {
        val liveBattery = l.batteryPct
        val banked = r.bankedBattery
        val bankedPct = banked?.soc?.toInt()?.coerceIn(0, 100)
        val ring = RingStatusUi(
            link = l.link,
            batteryPct = liveBattery ?: bankedPct,
            batteryIsLive = liveBattery != null,
            batteryTs = if (liveBattery != null) null else banked?.ts,
            charging = l.wear == RingWearUi.CHARGING || (liveBattery == null && banked?.charging == true),
            wear = l.wear,
            lastDataTs = r.lastDataTs,
            syncing = pull || l.link == RingLinkUi.CONNECTING,
        )
        return OuraTodayInputs(
            nights = r.nights,
            latestNightHr = r.latestNightHr,
            latestNightMotion = r.latestNightMotion,
            latestNightAcm = r.latestNightAcm,
            estimatedSleepMin = r.estimatedSleepMin,
            priorResting = r.priorResting,
            skinTempByDay = r.skinTempByDay,
            dailyLoad = r.dailyLoad,
            activityToday = r.activityToday,
            strainToday = r.strainToday,
            utcOffsetSec = r.utcOffsetSec,
            nowSec = r.nowSec,
            dayKeyOf = dayKeyOf,
            dateLabel = r.dateLabel,
            needsPairing = l.needsPairing,
            ring = ring,
            estimateStages = com.noop.ble.OuraCadencePrefs.read(getApplication()).estimatedHypnogram,
        )
    }

    private val dayKeyOf: (Long) -> String = reader.dayKeyOf

    private suspend fun load(deviceId: String): OuraTodayRows? = try {
        reader.load(deviceId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // A failed read must not look like an empty ring. Keep the previous render and leave a log line.
        Log.w(TAG, "Oura today read failed", e)
        rows.value
    }

    private companion object {
        const val TAG = "OuraTodayVM"
        /** How long the syncing indicator stays up after a pull, so the gesture visibly did something. */
        const val PULL_INDICATOR_MS = 1_500L
    }
}
