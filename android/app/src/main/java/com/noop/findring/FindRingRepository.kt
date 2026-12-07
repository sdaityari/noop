package com.noop.findring

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.noop.ble.OuraLiveSource
import com.noop.ble.SourceCoordinator
import com.noop.data.DeviceRegistry
import com.noop.data.PairedDeviceRow
import com.noop.data.SourceKind
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The paired Oura ring Find my ring is about. [address] is the bonded BLE address, null if never learned. */
data class RingInfo(
    val deviceId: String,
    val name: String,
    val address: String?,
    val isActive: Boolean,
)

/**
 * Data access for Find my ring: the ring's identity, live RSSI, a short nearby scan, the Bluetooth radio
 * state and the last-seen history. It owns no GATT connection: link RSSI is read through [SourceCoordinator]
 * on the connection the Oura source already holds, so no second connection is ever opened.
 */
class FindRingRepository(
    context: Context,
    private val coordinator: SourceCoordinator,
    private val registry: DeviceRegistry,
    private val dao: FindRingDao,
) {
    private val appContext = context.applicationContext
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    // MARK: Ring identity

    /** The Oura ring to find: the active one if a ring is active, else the earliest paired ring. Null if none. */
    suspend fun ring(): RingInfo? {
        val rings = registry.all().filter { it.sourceKind == SourceKind.oura.name && it.status != "archived" }
        val row: PairedDeviceRow = rings.firstOrNull { it.status == "active" } ?: rings.firstOrNull() ?: return null
        return RingInfo(
            deviceId = row.id,
            name = row.nickname?.takeIf { it.isNotBlank() } ?: row.model,
            address = row.peripheralId,
            isActive = row.status == "active",
        )
    }

    // MARK: Live link

    /** The live ring link phase. Only meaningful while the ring is the active device. */
    val linkPhase: StateFlow<OuraLiveSource.LinkPhase> get() = coordinator.ouraLinkPhase

    /**
     * RSSI readings (dBm) from the ring's existing connection, one request every
     * [FindRingConfig.POLL_INTERVAL_MS] for as long as this flow is collected. Cancelling the collector stops
     * the polling, so nothing is requested while the screen is closed.
     */
    fun linkRssi(): Flow<Int> = channelFlow {
        launch {
            while (isActive) {
                if (coordinator.ouraLinkPhase.value == OuraLiveSource.LinkPhase.AUTHENTICATED) {
                    coordinator.requestOuraRssiRead()
                }
                delay(FindRingConfig.POLL_INTERVAL_MS)
            }
        }
        coordinator.ouraRssiReadings.collect { send(it) }
    }

    // MARK: Nearby scan

    /**
     * Scan for [address] for [FindRingConfig.SCAN_DURATION_MS] and emit the RSSI of every advertisement seen,
     * then complete. Completes without emitting when the ring is not advertising: a bonded, out-of-range ring
     * may well not be, and the caller reports that plainly rather than fabricating a reading. Fails with the
     * platform exception if scanning is not permitted or the address is invalid.
     */
    @SuppressLint("MissingPermission")
    fun scanFor(address: String): Flow<Int> = callbackFlow {
        val scanner = bluetoothManager?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
            ?: throw IllegalStateException("Bluetooth scanner unavailable")
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (isUsableRssi(result.rssi)) trySend(result.rssi)
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("Scan failed (code $errorCode)"))
            }
        }
        val filter = ScanFilter.Builder().setDeviceAddress(address).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, callback)
        val stopper = launch {
            delay(FindRingConfig.SCAN_DURATION_MS)
            close()
        }
        awaitClose {
            stopper.cancel()
            runCatching { scanner.stopScan(callback) }
        }
    }

    // MARK: Bluetooth radio

    /** Whether the phone's Bluetooth radio is on, emitting the current value first and then every change. */
    fun bluetoothEnabled(): Flow<Boolean> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                    BluetoothAdapter.STATE_ON -> trySend(true)
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> trySend(false)
                }
            }
        }
        trySend(bluetoothManager?.adapter?.isEnabled == true)
        ContextCompat.registerReceiver(
            appContext, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        awaitClose { runCatching { appContext.unregisterReceiver(receiver) } }
    }

    // MARK: Last-seen history

    fun latestRecord(): Flow<FindRingRecord?> = dao.observeLatest()

    /** Delete every stored last-seen record. */
    suspend fun clearHistory() = dao.clear()
}
