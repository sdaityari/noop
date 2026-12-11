package com.noop.ble

/**
 * Process-wide hook so Settings > Diagnostics can ask the live Oura source for a history pass without holding
 * a reference to it. The source registers while it is connected and unregisters in `stop()`. The callback
 * runs the source's own idle-only guard, so a request during a pass in flight is ignored, never stacked.
 */
object OuraSyncNow {
    @Volatile
    private var request: (() -> Unit)? = null

    fun register(onRequest: () -> Unit) {
        request = onRequest
    }

    fun unregister() {
        request = null
    }

    /** True when a connected source accepted the request (it may still decline if a pass is running). */
    fun requestSync(): Boolean {
        val r = request ?: return false
        r()
        return true
    }
}
