package com.noop.ble

/**
 * Process-wide hook so Settings > Diagnostics can ask the live Oura source for a history pass without holding
 * a reference to it. The source registers while it is connected and unregisters in `stop()`. The callback
 * runs the source's own idle-only guard, so a request during a pass in flight is ignored, never stacked.
 */
object OuraSyncNow {
    @Volatile
    private var request: (() -> Unit)? = null

    @Volatile
    private var fullReread: (() -> Boolean)? = null

    fun register(onRequest: () -> Unit) {
        request = onRequest
    }

    /** Registers the full-history re-read; the callback returns true once the request is queued. */
    fun registerFullReread(onRequest: () -> Boolean) {
        fullReread = onRequest
    }

    fun unregister() {
        request = null
        fullReread = null
    }

    /**
     * Ask the connected source to re-read the ring's whole banked history from the start. READ only:
     * GetEvents from cursor 0 is the ordinary "full pull" the app already does on a fresh install, and the
     * rows are idempotent. Returns false when not connected; a pass already running is declined later, in the log.
     */
    fun requestFullReread(): Boolean = fullReread?.invoke() ?: false

    /** True when a connected source accepted the request (it may still decline if a pass is running). */
    fun requestSync(): Boolean {
        val r = request ?: return false
        r()
        return true
    }
}
