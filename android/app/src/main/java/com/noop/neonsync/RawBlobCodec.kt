package com.noop.neonsync

import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The payload of one `raw_blob` row: a gzip of a JSON array of row arrays, in the column order of the
 * matching [RawStream]. Base64 is only the wire form; Postgres stores the gzip bytes as `bytea`.
 */
object RawBlobCodec {
    /** A blob larger than this (after gzip) is skipped and counted rather than uploaded. */
    const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024

    fun encode(rows: List<List<Any?>>): ByteArray {
        val array = JSONArray()
        for (row in rows) {
            val cells = JSONArray()
            for (cell in row) cells.put(NeonRowCodec.jsonValue(cell))
            array.put(cells)
        }
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(array.toString().toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    /** Cells come back as Long, Double, String or null; callers coerce them with the column types. */
    fun decode(bytes: ByteArray): List<List<Any?>> {
        val text = GZIPInputStream(ByteArrayInputStream(bytes)).use { String(it.readBytes(), Charsets.UTF_8) }
        val array = JSONArray(text)
        val rows = ArrayList<List<Any?>>(array.length())
        for (i in 0 until array.length()) {
            val cells = array.getJSONArray(i)
            rows.add((0 until cells.length()).map { j -> if (cells.isNull(j)) null else cells.get(j) })
        }
        return rows
    }

    fun toBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    /** The MIME decoder tolerates the line breaks Postgres base64 may contain. */
    fun fromBase64(text: String): ByteArray = Base64.getMimeDecoder().decode(text)
}
