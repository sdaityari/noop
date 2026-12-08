package com.noop.neonsync

/** Postgres column types used by the Neon backup. [pg] is the type written in `CREATE TABLE`. */
enum class ColType(val pg: String) {
    TEXT("text"),
    BIGINT("bigint"),
    INT("integer"),
    DOUBLE("double precision"),
    BOOL("boolean"),

    /** Binary payload: base64 text on the wire, `bytea` in Postgres. */
    BYTES("bytea"),
}

/**
 * One mirrored column. [local] is the SQLite column, [remote] the Postgres column.
 *
 * [remoteOnly] columns exist only in Neon (nothing local to read or write) and must come LAST in a
 * table's value list, so a row read from SQLite is a strict prefix of the remote row.
 * [locationSensitive] columns are sent as NULL unless the user turned on "Include location history".
 */
data class SyncColumn(
    val local: String,
    val remote: String,
    val type: ColType,
    val remoteOnly: Boolean = false,
    val locationSensitive: Boolean = false,
)

/** How a table is read locally and uploaded. See docs/NEON_BACKUP.md for the reasoning. */
enum class SyncKind {
    /** Small table, always sent whole. */
    WHOLE,

    /** hrSample, averaged to one row per minute, read by insertion order (rowid). */
    MINUTE_AVG,

    /** Measurement stream read by insertion order (rowid), so a late offload of old timestamps is not missed. */
    APPEND_ROWID,

    /** Mutable table, re-sent for the last 14 local days; keyed by a `day` string. */
    WINDOW_DAY,

    /** Mutable table, re-sent for the last 14 days; keyed by a unix-seconds timestamp. */
    WINDOW_TS,

    /** The whitelisted profile/unit settings JSON; not a Room table. */
    SETTINGS,

    /** Find my ring history, from its own database; opt-in. */
    LOCATION,

    /** Compressed per-night raw data; opt-in. */
    RAW,
}

/** Which separate toggle gates a table. */
enum class OptIn { NONE, LOCATION, RAW }

/**
 * One mirrored table. [keys] form the Postgres primary key (and the upsert conflict target).
 * [localConstants] are NOT NULL local columns that are not mirrored and get a fixed value on restore
 * (the vestigial `synced` flag).
 */
data class SyncTable(
    val remote: String,
    val local: String,
    val kind: SyncKind,
    val keys: List<SyncColumn>,
    val values: List<SyncColumn>,
    val windowColumn: String? = null,
    val localConstants: List<Pair<String, Long>> = emptyList(),
    val optIn: OptIn = OptIn.NONE,
) {
    val columns: List<SyncColumn> get() = keys + values
    val localColumns: List<SyncColumn> get() = columns.filter { !it.remoteOnly }
}

/**
 * The finite list of mirrored tables. A Room table is NOT backed up unless it is listed here, and every
 * column is listed explicitly (no reflection, no `SELECT *`), so a new Room column never leaves the
 * device by accident. Column names and meanings come from `com.noop.data.Entities`.
 *
 * Deliberately not mirrored: the device MAC address, the ring auth key and every other secret, raw
 * waveforms, `ppgHrSample`, `stepSample`, `appleDaily`, coach chat messages, lab markers, lifting data.
 */
object SyncRegistry {
    const val SETTINGS_SCOPE = "profile"
    const val SCORING_VERSION_COLUMN = "scoring_version"

    private fun c(local: String, remote: String, type: ColType, locationSensitive: Boolean = false) =
        SyncColumn(local, remote, type, remoteOnly = false, locationSensitive = locationSensitive)

    private val deviceKey = c("deviceId", "device_id", ColType.TEXT)
    private val synced = listOf("synced" to 0L)

    val DEVICE = SyncTable(
        remote = "device", local = "device", kind = SyncKind.WHOLE,
        keys = listOf(c("id", "device_id", ColType.TEXT)),
        values = listOf(
            c("name", "name", ColType.TEXT),
            c("firstSeen", "first_seen", ColType.BIGINT),
            c("lastSeen", "last_seen", ColType.BIGINT),
        ),
    )

    val HR_SAMPLE = SyncTable(
        remote = "hr_sample", local = "hrSample", kind = SyncKind.MINUTE_AVG,
        keys = listOf(deviceKey, c("ts", "ts", ColType.BIGINT)),
        values = listOf(c("bpm", "bpm", ColType.INT)),
        localConstants = synced,
    )

    val SKIN_TEMP_SAMPLE = SyncTable(
        remote = "skin_temp_sample", local = "skinTempSample", kind = SyncKind.APPEND_ROWID,
        keys = listOf(deviceKey, c("ts", "ts", ColType.BIGINT)),
        values = listOf(
            c("raw", "raw", ColType.INT),
            c("aux1Raw", "aux1_raw", ColType.INT),
            c("aux2Raw", "aux2_raw", ColType.INT),
        ),
        localConstants = synced,
    )

    val SPO2_SAMPLE = SyncTable(
        remote = "spo2_sample", local = "spo2Sample", kind = SyncKind.APPEND_ROWID,
        keys = listOf(deviceKey, c("ts", "ts", ColType.BIGINT)),
        values = listOf(c("red", "red", ColType.INT), c("ir", "ir", ColType.INT)),
        localConstants = synced,
    )

    val SLEEP_SESSION = SyncTable(
        remote = "sleep_session", local = "sleepSession", kind = SyncKind.WINDOW_TS, windowColumn = "startTs",
        keys = listOf(deviceKey, c("startTs", "start_ts", ColType.BIGINT)),
        values = listOf(
            c("endTs", "end_ts", ColType.BIGINT),
            c("efficiency", "efficiency", ColType.DOUBLE),
            c("restingHr", "resting_hr", ColType.INT),
            c("avgHrv", "avg_hrv", ColType.DOUBLE),
            c("stagesJSON", "stages_json", ColType.TEXT),
            c("userEdited", "user_edited", ColType.BOOL),
            c("startTsAdjusted", "start_ts_adjusted", ColType.BIGINT),
            c("motionJSON", "motion_json", ColType.TEXT),
            c("sleepStateJSON", "sleep_state_json", ColType.TEXT),
            c("stagingSparse", "staging_sparse", ColType.BOOL),
        ),
    )

    val DAILY_METRIC = SyncTable(
        remote = "daily_metric", local = "dailyMetric", kind = SyncKind.WINDOW_DAY, windowColumn = "day",
        keys = listOf(deviceKey, c("day", "day", ColType.TEXT)),
        values = listOf(
            c("totalSleepMin", "total_sleep_min", ColType.DOUBLE),
            c("efficiency", "efficiency", ColType.DOUBLE),
            c("deepMin", "deep_min", ColType.DOUBLE),
            c("remMin", "rem_min", ColType.DOUBLE),
            c("lightMin", "light_min", ColType.DOUBLE),
            c("disturbances", "disturbances", ColType.INT),
            c("restingHr", "resting_hr", ColType.INT),
            c("avgHrv", "avg_hrv", ColType.DOUBLE),
            c("recovery", "recovery", ColType.DOUBLE),
            c("strain", "strain", ColType.DOUBLE),
            c("exerciseCount", "exercise_count", ColType.INT),
            c("spo2Pct", "spo2_pct", ColType.DOUBLE),
            c("skinTempDevC", "skin_temp_dev_c", ColType.DOUBLE),
            c("respRateBpm", "resp_rate_bpm", ColType.DOUBLE),
            c("steps", "steps", ColType.INT),
            c("activeKcalEst", "active_kcal_est", ColType.DOUBLE),
            c("spo2Red", "spo2_red", ColType.INT),
            c("spo2Ir", "spo2_ir", ColType.INT),
            c("avgSdnn", "avg_sdnn", ColType.DOUBLE),
            c("skinTempC", "skin_temp_c", ColType.DOUBLE),
            c("sleepHrOnly", "sleep_hr_only", ColType.BOOL),
            // The ScoringConfig version at UPLOAD time. The app does not record which version produced a
            // stored row, so this says what was current when the row was last sent, nothing more.
            SyncColumn("", SCORING_VERSION_COLUMN, ColType.TEXT, remoteOnly = true),
        ),
    )

    /** Holds the computed scores (Rest, Readiness estimate, ...) and mood check-ins (device id `noop-mood`). */
    val METRIC_SERIES = SyncTable(
        remote = "metric_series", local = "metricSeries", kind = SyncKind.WINDOW_DAY, windowColumn = "day",
        keys = listOf(deviceKey, c("day", "day", ColType.TEXT), c("key", "series_key", ColType.TEXT)),
        values = listOf(c("value", "value", ColType.DOUBLE)),
    )

    val WORKOUT = SyncTable(
        remote = "workout", local = "workout", kind = SyncKind.WINDOW_TS, windowColumn = "startTs",
        keys = listOf(deviceKey, c("startTs", "start_ts", ColType.BIGINT), c("sport", "sport", ColType.TEXT)),
        values = listOf(
            c("endTs", "end_ts", ColType.BIGINT),
            c("source", "source", ColType.TEXT),
            c("durationS", "duration_s", ColType.DOUBLE),
            c("energyKcal", "energy_kcal", ColType.DOUBLE),
            c("avgHr", "avg_hr", ColType.INT),
            c("maxHr", "max_hr", ColType.INT),
            c("strain", "strain", ColType.DOUBLE),
            c("distanceM", "distance_m", ColType.DOUBLE),
            c("zonesJSON", "zones_json", ColType.TEXT),
            c("notes", "notes", ColType.TEXT),
            c("routePolyline", "route_polyline", ColType.TEXT, locationSensitive = true),
            c("steps", "steps", ColType.INT),
        ),
    )

    val JOURNAL = SyncTable(
        remote = "journal", local = "journal", kind = SyncKind.WINDOW_DAY, windowColumn = "day",
        keys = listOf(deviceKey, c("day", "day", ColType.TEXT), c("question", "question", ColType.TEXT)),
        values = listOf(
            c("answeredYes", "answered_yes", ColType.BOOL),
            c("notes", "notes", ColType.TEXT),
            c("numericValue", "numeric_value", ColType.DOUBLE),
        ),
    )

    val APP_SETTING = SyncTable(
        remote = "app_setting", local = "", kind = SyncKind.SETTINGS,
        keys = listOf(c("", "scope", ColType.TEXT)),
        values = listOf(c("", "json", ColType.TEXT)),
    )

    val FIND_RING_LOCATION = SyncTable(
        remote = "find_ring_location", local = "findRingLocation", kind = SyncKind.LOCATION,
        keys = listOf(
            c("timestampMs", "timestamp_ms", ColType.BIGINT),
            c("eventType", "event_type", ColType.TEXT),
        ),
        values = listOf(
            c("latitude", "latitude", ColType.DOUBLE),
            c("longitude", "longitude", ColType.DOUBLE),
            c("accuracyM", "accuracy_m", ColType.DOUBLE),
            c("fixTimeMs", "fix_time_ms", ColType.BIGINT),
        ),
        optIn = OptIn.LOCATION,
    )

    /** One gzip blob per device, UTC day and stream. `payload` is a gzip of a JSON array of row arrays. */
    val RAW_BLOB = SyncTable(
        remote = "raw_blob", local = "", kind = SyncKind.RAW,
        keys = listOf(deviceKey, c("", "day", ColType.TEXT), c("", "stream", ColType.TEXT)),
        values = listOf(c("", "row_count", ColType.INT), c("", "payload", ColType.BYTES)),
        optIn = OptIn.RAW,
    )

    /** Upload and restore order. Devices first. */
    val ALL: List<SyncTable> = listOf(
        DEVICE, HR_SAMPLE, SKIN_TEMP_SAMPLE, SPO2_SAMPLE, SLEEP_SESSION, DAILY_METRIC,
        METRIC_SERIES, WORKOUT, JOURNAL, APP_SETTING, FIND_RING_LOCATION, RAW_BLOB,
    )

    /** Mutable tables that are re-sent for a rolling window. */
    val WINDOWED: List<SyncTable> = listOf(SLEEP_SESSION, DAILY_METRIC, METRIC_SERIES, WORKOUT, JOURNAL)

    /** Measurement streams that are read by insertion order. */
    val APPENDED: List<SyncTable> = listOf(HR_SAMPLE, SKIN_TEMP_SAMPLE, SPO2_SAMPLE)

    /** Plain Room tables restored with `INSERT OR IGNORE`, in order. */
    val RESTORED_ROOM_TABLES: List<SyncTable> =
        listOf(DEVICE, HR_SAMPLE, SKIN_TEMP_SAMPLE, SPO2_SAMPLE) + WINDOWED
}
