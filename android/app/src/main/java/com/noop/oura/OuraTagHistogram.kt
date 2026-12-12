package com.noop.oura

/**
 * Per-pass census of every record the ring sent during a history drain: how many of each tag, how long their
 * payloads were, and whether NOOP turned them into anything. Pure and Android-free, so it is unit-testable.
 *
 * WHY: the decoded log lines can only show what NOOP understood. A night with no sleep rows is ambiguous: the
 * ring may have sent no sleep record at all, or it may have sent one under a tag NOOP does not decode (Ring 5
 * is not fully documented). This census removes the ambiguity. It records only tags, counts and lengths,
 * never payload contents beyond a short capped hex sample of tags that produced nothing.
 *
 * Bounded by construction: at most [MAX_TAGS] distinct tags, [MAX_LENGTHS] distinct lengths per tag and
 * [MAX_SAMPLES] hex samples per tag, so a malformed stream cannot grow it.
 */
class OuraTagHistogram {
    /** What was seen for one tag. */
    class Entry internal constructor(val tag: Int) {
        var count: Int = 0
            internal set

        /** Records of this tag that produced at least one decoded event. */
        var decoded: Int = 0
            internal set
        var minLen: Int = Int.MAX_VALUE
            internal set
        var maxLen: Int = 0
            internal set
        var firstRingTs: Long = -1L
            internal set
        var lastRingTs: Long = -1L
            internal set
        internal val lengths = LinkedHashSet<Int>()
        internal val samples = ArrayList<String>()

        /** True when no record of this tag decoded to anything. */
        val undecoded: Boolean get() = decoded == 0
        val distinctLengths: List<Int> get() = lengths.toList()
        val hexSamples: List<String> get() = samples.toList()
    }

    private val entries = LinkedHashMap<Int, Entry>()
    private var overflow = 0

    /** Records seen since the last [reset]. */
    var total: Int = 0
        private set

    /** Records whose tag arrived after [MAX_TAGS] distinct tags were already tracked. */
    val untrackedRecords: Int get() = overflow
    var minRingTs: Long = -1L
        private set
    var maxRingTs: Long = -1L
        private set

    /**
     * Note one record. [eventCount] is how many events the decoder produced for it (0 = ignored or unknown).
     * [payload] is only sampled (as hex, capped) when the record produced nothing.
     */
    fun observe(tag: Int, ringTs: Long, payload: IntArray, eventCount: Int) {
        // The GetProductInfo reply (op 0x18/0x19) carries the ring's serial / hardware string and is not a
        // history record at all: never count it, and never sample its bytes into a log line.
        if (tag in OuraRawDumpLine.REDACTED_OPS) return
        total++
        if (minRingTs < 0 || ringTs < minRingTs) minRingTs = ringTs
        if (ringTs > maxRingTs) maxRingTs = ringTs
        val e = entries[tag] ?: run {
            if (entries.size >= MAX_TAGS) {
                overflow++
                return
            }
            Entry(tag).also { entries[tag] = it }
        }
        e.count++
        if (eventCount > 0) e.decoded++
        val len = payload.size
        if (len < e.minLen) e.minLen = len
        if (len > e.maxLen) e.maxLen = len
        if (e.lengths.size < MAX_LENGTHS) e.lengths.add(len)
        if (e.firstRingTs < 0) e.firstRingTs = ringTs
        e.lastRingTs = ringTs
        if (eventCount == 0 && e.samples.size < MAX_SAMPLES) {
            e.samples.add(hex(payload, SAMPLE_BYTES))
        }
    }

    fun entry(tag: Int): Entry? = entries[tag]
    fun tags(): List<Entry> = entries.values.sortedBy { it.tag }

    /** Tags that arrived but never decoded to anything. */
    fun undecodedTags(): List<Entry> = tags().filter { it.undecoded }

    fun reset() {
        entries.clear()
        overflow = 0
        total = 0
        minRingTs = -1L
        maxRingTs = -1L
    }

    /** One compact line: `0x50 x412 len14-14 ok | 0x6A x3 len20-20 UNDECODED | ...`. Empty census = "no records". */
    fun summaryLine(): String {
        if (total == 0) return "no records"
        val parts = tags().map { e ->
            val len = if (e.minLen == e.maxLen) "len${e.minLen}" else "len${e.minLen}-${e.maxLen}"
            "0x%02X x%d %s %s".format(e.tag, e.count, len, if (e.undecoded) "UNDECODED" else "ok")
        }
        val tail = if (overflow > 0) " | +$overflow records in untracked tags" else ""
        return parts.joinToString(" | ") + tail
    }

    /** Extra lines for tags NOOP produced nothing for: the distinct lengths and a few hex samples. */
    fun undecodedDetailLines(): List<String> = undecodedTags().map { e ->
        "tag 0x%02X x%d lengths=%s ringTs=%d..%d sample=%s".format(
            e.tag, e.count, e.distinctLengths, e.firstRingTs, e.lastRingTs, e.hexSamples.joinToString(","),
        )
    }

    companion object {
        const val MAX_TAGS = 64
        const val MAX_LENGTHS = 8
        const val MAX_SAMPLES = 3
        const val SAMPLE_BYTES = 24

        internal fun hex(bytes: IntArray, limit: Int): String {
            val n = minOf(bytes.size, limit)
            val sb = StringBuilder(n * 2 + 1)
            for (i in 0 until n) sb.append("%02x".format(bytes[i] and 0xFF))
            if (bytes.size > limit) sb.append('+')
            return sb.toString()
        }
    }
}

/**
 * The facts for ONE history pass, so a single log line can say what was asked, what came back and where the
 * cursor ended. Pure; [OuraLiveSource] fills it in and logs [line].
 */
class OuraPassStats {
    var startCursor: Long = 0L
    var summaries: Int = 0
    var eventsReceived: Int = 0
    var firstBytesLeft: Long = -1L
    var lastBytesLeft: Long = -1L
    var flushSent: Boolean = false
    var storedHighRingTs: Long = -1L

    fun onSummary(eventsInBatch: Int, bytesLeft: Long) {
        summaries++
        eventsReceived += eventsInBatch
        if (firstBytesLeft < 0) firstBytesLeft = bytesLeft
        lastBytesLeft = bytesLeft
    }

    fun onStored(ringTs: Long) {
        if (ringTs > storedHighRingTs) storedHighRingTs = ringTs
    }

    fun line(hist: OuraTagHistogram): String =
        "Oura: pass detail - cursor $startCursor, batches $summaries, events_received $eventsReceived, " +
            "bytes_left $firstBytesLeft -> $lastBytesLeft, flush=${if (flushSent) "sent" else "skipped"}, " +
            "records ${hist.total}, seen ring-time ${hist.minRingTs}..${hist.maxRingTs}, stored up to $storedHighRingTs"
}
