package com.noop.neonsync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Why a Neon call or sync run failed. Only these codes are shown or stored, never raw server text. */
enum class NeonFailureKind(val retryable: Boolean) {
    /** No route, DNS, TLS or timeout failure. Includes a cold compute that did not wake in time. */
    NO_NETWORK(true),

    /** HTTP 408, 429 or 5xx. */
    SERVER_BUSY(true),

    /** HTTP 401/403 or a Postgres authentication error. */
    AUTH_REJECTED(false),

    /** Postgres "insufficient privilege". */
    PERMISSION_DENIED(false),

    /** The schema in Neon is newer than this build understands. */
    SCHEMA_MISMATCH(false),

    /** Any other 4xx / SQL error. */
    REJECTED(false),

    /** A 2xx reply that did not parse as expected. */
    BAD_RESPONSE(false),
    BAD_CONFIG(false),

    /** A problem reading or writing the local database. */
    LOCAL_ERROR(false),

    /** Restore found no backup schema in this Neon database. */
    NO_BACKUP(false),
}

data class NeonFailure(
    val kind: NeonFailureKind,
    val httpStatus: Int? = null,
    val pgCode: String? = null,
) {
    val retryable: Boolean get() = kind.retryable

    /** `KIND|status|pgcode`, the only form persisted. */
    fun encode(): String = "${kind.name}|${httpStatus ?: ""}|${pgCode ?: ""}"

    companion object {
        private val PG_CODE = Regex("^[0-9A-Z]{5}$")

        fun decode(text: String?): NeonFailure? {
            if (text.isNullOrBlank()) return null
            val parts = text.split("|")
            val kind = runCatching { NeonFailureKind.valueOf(parts[0]) }.getOrNull() ?: return null
            val status = parts.getOrNull(1)?.toIntOrNull()
            val code = parts.getOrNull(2)?.takeIf { PG_CODE.matches(it) }
            return NeonFailure(kind, status, code)
        }

        /**
         * Classifies an HTTP error. [message] is used only to recognise a password failure and is never
         * stored or displayed.
         */
        fun http(status: Int, pgCode: String?, message: String?): NeonFailure {
            val code = pgCode?.takeIf { PG_CODE.matches(it) }
            val kind = when {
                status == 401 || status == 403 -> NeonFailureKind.AUTH_REJECTED
                code == "28P01" || code == "28000" -> NeonFailureKind.AUTH_REJECTED
                message?.contains("password authentication failed", ignoreCase = true) == true ->
                    NeonFailureKind.AUTH_REJECTED
                code == "42501" -> NeonFailureKind.PERMISSION_DENIED
                status == 408 || status == 429 || status >= 500 -> NeonFailureKind.SERVER_BUSY
                else -> NeonFailureKind.REJECTED
            }
            return NeonFailure(kind, status, code)
        }
    }
}

class NeonException(val failure: NeonFailure) : Exception(failure.kind.name)

/** The one seam to Neon. Production uses [NeonHttpSql]; tests substitute a fake. */
interface NeonSql {
    /**
     * Runs one statement. Rows come back positionally, in [columns] order when the server returns
     * objects. JSON null is Kotlin null; numbers, booleans and strings are passed through unchanged.
     */
    suspend fun query(sql: String, params: List<Any?> = emptyList(), columns: List<String> = emptyList()): List<List<Any?>>
}

/**
 * Neon's SQL-over-HTTP endpoint: `POST https://<host>/sql` with the connection string in the
 * `Neon-Connection-String` header and a JSON body `{"query": "...", "params": [...]}`. This is the
 * protocol Neon's serverless driver speaks. It was written from that protocol and has NOT been run against a
 * live Neon database (the build sandbox has no network), so everything that depends on it is confined to
 * this class; docs/NEON_BACKUP.md has the curl that checks it before you rely on it.
 *
 * No redirects are followed, TLS is required, nothing is logged, and error bodies are reduced to an HTTP
 * status and a five-character Postgres code.
 */
class NeonHttpSql(
    private val connection: NeonConnection,
    private val client: OkHttpClient = defaultClient(),
) : NeonSql {

    override suspend fun query(sql: String, params: List<Any?>, columns: List<String>): List<List<Any?>> =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("query", sql)
                .put("params", toJsonArray(params))
                .toString()
                .toRequestBody(JSON)
            val request = Request.Builder()
                .url(connection.sqlUrl)
                .header("Neon-Connection-String", connection.raw)
                .header("Accept", "application/json")
                .post(body)
                .build()
            val call = client.newCall(request)
            val cancelHandle = coroutineContext.job.invokeOnCompletion { call.cancel() }
            try {
                val response = try {
                    call.execute()
                } catch (e: IOException) {
                    throw NeonException(NeonFailure(NeonFailureKind.NO_NETWORK))
                }
                response.use { handle(it, columns) }
            } finally {
                cancelHandle.dispose()
            }
        }

    private fun handle(response: Response, columns: List<String>): List<List<Any?>> {
        val limit = if (response.isSuccessful) MAX_SUCCESS_BYTES else MAX_ERROR_BYTES
        val text = readBounded(response, limit)
        if (!response.isSuccessful) {
            var pgCode: String? = null
            var message: String? = null
            try {
                val json = JSONObject(text ?: "")
                pgCode = json.optString("code", "").takeIf { it.isNotEmpty() }
                message = json.optString("message", "").takeIf { it.isNotEmpty() }
            } catch (_: JSONException) {
                // A non-JSON error body is classified by status alone.
            }
            throw NeonException(NeonFailure.http(response.code, pgCode, message))
        }
        if (text == null) throw NeonException(NeonFailure(NeonFailureKind.BAD_RESPONSE, response.code))
        return try {
            parseRows(JSONObject(text), columns)
        } catch (_: JSONException) {
            throw NeonException(NeonFailure(NeonFailureKind.BAD_RESPONSE, response.code))
        }
    }

    private fun readBounded(response: Response, max: Long): String? {
        val source = response.body?.source() ?: return ""
        source.request(max + 1)
        if (source.buffer.size > max) return null
        return source.readUtf8()
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val MAX_SUCCESS_BYTES = 32L * 1024 * 1024
        private const val MAX_ERROR_BYTES = 8L * 1024

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            // A scaled-to-zero Neon compute can take several seconds to wake on the first request.
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        internal fun parseRows(json: JSONObject, columns: List<String>): List<List<Any?>> {
            val rows = json.optJSONArray("rows") ?: return emptyList()
            val out = ArrayList<List<Any?>>(rows.length())
            for (i in 0 until rows.length()) {
                when (val row = rows.get(i)) {
                    is JSONArray -> out.add((0 until row.length()).map { unwrap(row.get(it)) })
                    is JSONObject -> {
                        if (columns.isEmpty()) throw JSONException("object row without column names")
                        out.add(columns.map { unwrap(row.opt(it)) })
                    }
                    else -> throw JSONException("unexpected row type")
                }
            }
            return out
        }

        private fun unwrap(value: Any?): Any? = if (value == null || value == JSONObject.NULL) null else value

        internal fun toJsonArray(params: List<Any?>): JSONArray {
            val array = JSONArray()
            for (p in params) array.put(NeonRowCodec.jsonValue(p))
            return array
        }
    }
}
