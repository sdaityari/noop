# Oura link cadence (Android)

What NOOP does to keep an Oura ring connected, how often, and how to measure what it costs. The knobs live
in one object, `OuraCadenceConfig` (`android/.../ble/OuraCadenceConfig.kt`); the user-visible ones are in
Settings > Diagnostics > "Oura ring link". Every default below is the value shipped when nothing is changed.

## Defaults

| Knob | Default | Effect |
|---|---|---|
| Live HR mode | `WHEN_NEEDED` | The ring is held in daytime-HR mode only while a NOOP screen is on, plus a 60 s grace, then handed back (`dhr_disable` + `dhr_unsubscribe`). `ALWAYS` restores the old hold-while-connected behaviour. |
| Live-HR grace | 60 s | How long live HR outlasts the app leaving the screen. |
| History sync interval | 3 h | Periodic pass while connected. A pass also runs at every connect and when the app is opened (at most once per 15 min). |
| Backlog retry | 5 min | Used instead of the interval while the last pass stopped early with data left. |
| Reconnect backoff | 3 s, doubling, capped at 5 min | Resets only after the link has stayed streaming for 60 s, not at the bare GATT connect. |
| Resume cursor from stored samples | on | Each pass resumes after the newest stored anchored sample, as the Swift app does. Off restores the old cursor-only-from-sleep-bursts behaviour. |

Nothing here needs a database migration: values live in SharedPreferences (`noop_oura_cadence`), the counters
are in memory, and nothing leaves the device.

## Why live HR is gated

Daytime-HR mode is the only thing that makes the ring emit HR/IBI while worn, and it costs ring battery. The
Swift app already suspends it when the screen is dark (see `liveHRSuspended` in `OuraLiveSource.swift`), citing
a Gen 3 ten-night correlation of r = -0.91 between holding the mode overnight and the ring never running its
own sleep suite (no SpO2, hypnogram or `0x6A` records). Android had no such gate. The trade-off: while NOOP is
not on screen no daytime HR is recorded, because the ring banks none of its own.

## Counters

Settings > Diagnostics shows connect attempts, disconnects, database writes, history sync passes and live-HR
commands, each as "last hour", an hourly rate once there are 5 min of data, and a total. They are in memory
and reset when Android kills the app. Each history pass also prints one `Oura: history pass end ...` line to
the strap log with the cursor before/after and the same counters.

## Measuring

Phone side (package is `com.noop.whoop.debug` for the debug CI build):

```bash
adb shell dumpsys batterystats --reset                    # after unplugging at a known charge level
# ... use the phone normally for several hours, unplugged ...
adb shell dumpsys batterystats --charged com.noop.whoop.debug | grep -i -E 'bluetooth|foreground|wake|uid'
adb shell dumpsys batterystats | grep -A12 -i 'Estimated power use'
```

Or Android Settings > Battery > Battery usage > NOOP. Compare background time and "Bluetooth scan"/"Bluetooth"
figures before and after the change.

Ring side: the strap log prints `Oura: battery N%` on every pass. Take two readings at least 6 h apart on the
same wear pattern (off the charger) and divide the difference by the hours.

Suggested targets after this change, to be confirmed by a log rather than assumed: connect attempts under
2 per hour while the ring is in range; database writes under 150 per hour with NOOP in the background; a
history pass at connect, when the app is opened, and every 3 h, each ending with
`history pass end - completed=true`; ring drain well under the 3.8 %/h seen on 2026-12-10.

## History diagnostics (Settings > Diagnostics)

Added to answer "did the ring send a sleep record that NOOP ignored, or none at all?". Every switch is
reversible without a new build.

| Control | Default | Effect |
|---|---|---|
| Log what the ring sends (tag histogram) | On | One `pass detail` line and one `tag histogram` line per history pass; a `undecoded tag 0x.. xN lengths=[..] sample=..` line for any record type NOOP produced nothing for. Read-only. |
| Send flush_buffer before history reads | On | Current behaviour: flush before each pass, with a no-flush comparison pass at the first pass of a connect. Off: no flush and no comparison pass. Applies at the next pass. |
| Capture raw ring records | Off | Appends the undecoded history frames (hex) to `diagnostics/oura-raw-<id>.jsonl`, same line shape as the Swift capture (`schema,deviceId,utc,iso,hex`). The GetProductInfo reply (ops 0x18/0x19, the ring serial) is never written. Share it with "Share raw capture". |
| Re-read all | n/a | Rewinds the resume cursor to 0 and re-reads the ring's whole banked history (about 15-20 min, a few passes). A plain GetEvents read, no clear/flush of ring data beyond the Flush switch above; rows are idempotent. Use it with raw capture on to capture a night an earlier pass already moved past. |
| Experimental: estimated hypnogram | off | When the ring sends a sleep window (0x76) but no stages, the Oura Sleep screen and the Today sleep ring use stages estimated on the phone from heart rate and motion (`EstimatedHypnogram`, v3). Unvalidated heuristics tuned on one night against a Garmin; a long late wake ends the estimated night; labelled estimated; the estimated sleep score feeds Readiness, which is then capped at Low confidence. Android only. While it is on, the Sleep tab also writes `oura-hypno-inputs.json` (per-epoch heart-rate and motion counts the estimator used; no identifiers) to the private diagnostics folder, and "Share raw capture" includes it. |
| Sync now | n/a | Asks the connected ring for a history pass (ignored if one is running). |

Reading the log: `tag histogram - 0x50 x412 len14 ok | 0x6A x3 len20 UNDECODED` means the ring sent three
`0x6A` records that NOOP decoded to nothing. No sleep-like tags at all means the ring sent no sleep record.
