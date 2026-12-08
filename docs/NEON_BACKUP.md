# Neon backup and restore (experimental, fork only)

An opt-in module that backs NOOP's data up to a Neon Postgres database **you own**, and restores it on a
fresh install. The phone talks straight to Neon over HTTPS. There is no server in between, and no Python.

> **Scope note.** `docs/SCOPE.md` and `AGENTS.md` describe the self-hosted push as one-way, with no restore
> and no receiver. This module deliberately goes past that (it reads data back). It is a fork-only
> addition, lives entirely in `com.noop.neonsync`, and must not be sent upstream without an issue first.

Everything it stores is an **estimate computed on this phone** from what the ring reports. The ring does not
report HRV, respiratory rate, step totals or exercise heart rate, so none of those are fabricated here:
columns for them exist only because NOOP's own tables have them, and stay NULL when the ring gave nothing.

## What leaves the phone

Only when you turn it on, only to the Neon host in your connection string, over TLS.

| Neon table | Source (SQLite) | Notes |
|---|---|---|
| `device` | `device` | id, name, first/last seen. **MAC address is not sent.** |
| `hr_sample` | `hrSample` | **one rounded average per minute** |
| `skin_temp_sample` | `skinTempSample` | raw + aux channels |
| `spo2_sample` | `spo2Sample` | the candidate SpO2 red/IR samples |
| `sleep_session` | `sleepSession` | hypnogram (`stages_json`), motion, state JSON |
| `daily_metric` | `dailyMetric` | computed scores; `scoring_version` = ScoringConfig at upload time |
| `metric_series` | `metricSeries` | Rest / Readiness estimates, mood check-ins |
| `workout` | `workout` | `route_polyline` only with "Include location history" |
| `journal` | `journal` | journal and notes |
| `app_setting` | profile + unit prefs | the same whitelist the file backup uses |
| `find_ring_location` | Find my ring DB | **only** with "Include location history" |
| `raw_blob` | `rrInterval`, `event` | **only** with "Include raw nightly data"; gzip per device/day/stream |

Never sent: the ring auth key or any credential, the Neon connection string itself, raw waveforms, PPG,
step samples, Apple Health data, coach chat, lab markers, lifting data. The list of mirrored columns is
explicit in `SyncRegistry.kt`; a new Room column is **not** sent until someone adds it there.

Not encrypted by NOOP. Neon encrypts at rest and the connection is TLS, but anyone with access to your Neon
project or the database role can read the rows. (Client-side AES-GCM was not built; it would stop you
querying the data in SQL and makes a lost passphrase unrecoverable.)

## One-time Neon setup

1. Create a free project at <https://console.neon.tech>. The free tier is about 0.5 GB and scales to zero.
2. **Roles → New role**, name `noop_backup`. Copy the password shown once.
3. In the **SQL editor**, as the project owner:

   ```sql
   CREATE SCHEMA noop AUTHORIZATION noop_backup;
   ```

   The role then owns only that schema, so it can create its tables there and nothing else.
4. **Connection details**: pick role `noop_backup` and copy the connection string
   (`postgresql://noop_backup:...@ep-....neon.tech/neondb?sslmode=require`).
5. Check the HTTP endpoint with curl before touching the phone (this is the part I could not run from the
   build sandbox):

   ```bash
   HOST=ep-xxxx-pooler.us-east-2.aws.neon.tech
   CONN='postgresql://noop_backup:PASSWORD@ep-xxxx-pooler.us-east-2.aws.neon.tech/neondb?sslmode=require'
   curl -sS "https://$HOST/sql" \
     -H "Neon-Connection-String: $CONN" -H "Content-Type: application/json" \
     -d '{"query":"select current_user as who","params":[]}'
   ```

   You should get JSON with a `rows` array containing `noop_backup`. A sleeping database can take a few
   seconds the first time. If this does not work, the app will not either, so stop here and tell me the output.

## On the phone

Settings → **Neon backup**.

1. Paste the connection string and **Save connection**. It is stored encrypted (same mechanism as the AI
   key). The host must end in `.neon.tech`.
2. **Back up now** runs immediately on any connection. First run uploads everything and creates the tables.
3. **Back up daily** (default OFF) schedules a job that runs about once a day, only while charging and on
   unmetered Wi-Fi. It retries with exponential backoff (up to 5 attempts per run).
4. **Include location history** and **Include raw nightly data** are separate, default OFF.
5. **Restore from Neon** (on a fresh install: paste the string, then restore). Then pair your ring again.

## How it behaves

- **Idempotent.** Every upload is one `INSERT ... ON CONFLICT DO UPDATE` keyed on the composite primary key,
  one statement per batch, so a batch is stored whole or not at all. A cursor moves only after its batch was
  stored, so an interruption repeats at most one batch.
- **Cursors are not in SQLite.** They live in app SharedPreferences, scoped to the Neon host/database/role,
  so there is **no Room migration** (Room stays at 42). Pointing the app at another database starts from zero.
  A cursor is checked against the row it points at and discarded if that row is gone.
- **Windowed tables** (sleep, scores, workouts, journal) are sent in full once, then the last 14 days each run.
  A scoring-version change re-sends the score tables.
- **Backup, not mirror.** Deleting something on the phone never deletes it in Neon.
- **Restore** pulls every table in key order, writes each page in one SQLite transaction with
  `INSERT OR IGNORE` (data already on the phone is never overwritten), applies the settings, then recomputes
  scores for the last 120 days with the current ScoringConfig. Older restored scores stay as backed up.
- **Failures** shown in plain words, never server text: no network (retried), Neon busy (retried), password
  rejected / 401 (not retried: save the string again), permission denied, backup written by a newer NOOP
  (schema mismatch: update the app), no backup found.

## Known limits

- Heart rate comes back as one sample per minute, not the original density.
- Restored data is filed under the old device id; the ring is paired again as before.
- The pairing registry, ring auth key, and other secrets are never restored (they are never stored).
- Postgres schema version is 1 (`noop.sync_meta`). A future layout change bumps it and older apps refuse to
  touch a newer schema.

## Storage estimate for 2+ years (my arithmetic, not measured)

Postgres costs roughly 100 bytes per small row once the heap tuple and its primary-key index entry are counted.

| Data | Rows over 2 years | Estimate |
|---|---|---|
| `hr_sample` at 1/min | 1.05 M | ~105 MB |
| `skin_temp_sample`, if 1 per 5 min | 210 k | ~25 MB (up to ~130 MB at 1/min) |
| `spo2_sample`, if 1 per 5 min while asleep | ~35 k | ~4 MB (up to ~40 MB at 1/min) |
| daily / sleep / series / workouts / journal | thousands | under ~15 MB |
| **Total, default settings** | | **~150 MB typical, ~300 MB worst case** |
| `raw_blob` (opt-in), about 250 KB per night gzipped | 730 nights | **+~180 MB** |

So two years fits under 0.5 GB with defaults. Turning on raw nightly data on top of a worst case would not.
The sample rates are assumptions; measure yours after a week:

```sql
SELECT relname, pg_size_pretty(pg_total_relation_size(c.oid))
FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'noop' AND c.relkind = 'r' ORDER BY pg_total_relation_size(c.oid) DESC;
```
