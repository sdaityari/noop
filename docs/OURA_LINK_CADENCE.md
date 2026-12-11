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
