package com.noop.ble

import android.content.Context
import com.noop.oura.OuraRawDumpLine
import java.io.File
import java.time.Instant

/**
 * Opt-in append-only JSONL capture of the undecoded Oura history records, the Android counterpart of Swift
 * `OuraRawDump`'s file. Off unless the Diagnostics switch is on. Diagnostic only: nothing reads it back and
 * it never feeds scoring. Location: `<filesDir>/diagnostics/oura-raw-<deviceId>.jsonl` (app-private); the
 * Diagnostics "Share raw capture" button copies it to the shared cache and opens the Android share sheet.
 *
 * Bounded: past [MAX_BYTES] the file rolls to a single `.1` (the previous one is dropped). Best-effort: any
 * file error is logged once and never disturbs the BLE path.
 */
class OuraRawCapture(
    context: Context,
    private val deviceId: String,
    private val log: (String) -> Unit,
) {
    private val appContext = context.applicationContext
    private var file: File? = null
    private var resolveFailed = false
    private var announced = false

    /** Append the raw frames of one notification. [bytes] must already exclude redacted ops. */
    fun record(bytes: IntArray) {
        if (bytes.isEmpty()) return
        var f = resolveFile() ?: return
        if (f.length() > MAX_BYTES) {
            runCatching {
                val old = File(f.parentFile, "${f.name}.1")
                old.delete()
                f.renameTo(old)
            }
            file = null
            f = resolveFile() ?: return
        }
        val now = System.currentTimeMillis() / 1000
        val line = OuraRawDumpLine.encode(deviceId, now, Instant.ofEpochSecond(now).toString(), bytes)
        try {
            f.appendText(line + "\n")
        } catch (e: Exception) {
            log("Oura: raw capture write failed - ${e.message}")
            return
        }
        if (!announced) {
            announced = true
            log("Oura: raw capture ON -> ${f.name} (undecoded history records, hex; share it from Settings > Diagnostics)")
        }
    }

    private fun resolveFile(): File? {
        file?.let { return it }
        if (resolveFailed) return null
        return try {
            fileFor(appContext, deviceId).also {
                it.parentFile?.mkdirs()
                if (!it.exists()) it.createNewFile()
                file = it
            }
        } catch (e: Exception) {
            resolveFailed = true
            log("Oura: raw capture unavailable - ${e.message}")
            null
        }
    }

    companion object {
        const val MAX_BYTES = 40L * 1024 * 1024

        fun fileFor(context: Context, deviceId: String): File =
            File(File(context.applicationContext.filesDir, "diagnostics"), "oura-raw-${deviceId.replace("/", "_")}.jsonl")

        /** Every raw capture file on disk (live + rolled), newest first, for the share button. */
        fun existingFiles(context: Context): List<File> =
            File(context.applicationContext.filesDir, "diagnostics")
                .listFiles { f -> f.name.startsWith("oura-raw-") && f.length() > 0 }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
    }
}
