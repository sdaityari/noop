# Fork notes and upstream sync (Android, Oura ring)

This fork ([sdaityari/noop](https://github.com/sdaityari/noop)) tracks upstream
[ryanbr/noop](https://github.com/ryanbr/noop) and adds a ring-first Android experience for people who
use an Oura ring without the Oura app. License, headers and notices are unchanged
(PolyForm Noncommercial 1.0.0). There is no telemetry, and the only network action added by this fork
is an opt-in link the user taps (the scoring document on GitHub).

## What the fork adds

| Area | Where | Notes |
|---|---|---|
| Strap-only screens hidden for ring users | `ui/RingCapabilityGate.kt` | Live, Intervals, Breathe, Stress, Smart Alarm, Steps calibration, Coupled view, Intelligence. Code is kept; they return when a strap is active. |
| Local ring alerts | `ringalerts/` | Low battery, no sync in 24 h, no overnight data, out of range. All local notifications, user-toggleable. Prefs `noop.ringAlert.*`. |
| First-run ring explainer | `ouraviews/today/RingOnboardingCard.kt` | Pref `noop.ringOnboardingSeen`. |
| Estimate badge and About these scores | `ouraviews/common/OuraEstimateBadge.kt`, `ouraviews/methods/` | Summarises `docs/SCORING.md`. |
| Find my ring as a top-right icon | `ouraviews/today/FindRingTopIconButton.kt` | Classic home still uses `FindRingHomeCard`. |
| Strings | `res/values*/ring_*_strings.xml` | One file per feature, all nine locales. |

All new device-local state lives in SharedPreferences and is deliberately not in the `.noopbak`
whitelist. No Room migration is added by this work (schema version 42 at the time of writing).

Everything here is Android-only. There is no Swift twin; each file says so.

## Estimates

The ring gives overnight heart rate, its own sleep stages, skin temperature, motion, battery and wear
status. It does not give HRV, respiratory rate, step totals or exercise heart rate. Those show as
"Not available from ring" and are never guessed. Every score is an on-device estimate with no outside
reference. See [`SCORING.md`](SCORING.md).

## Sync routine

One time:

```bash
git remote add upstream https://github.com/ryanbr/noop.git   # skip if it already exists
```

Each time:

```bash
git checkout main && git pull origin main          # make sure local main equals the fork
git fetch upstream
git merge upstream/main                            # resolve conflicts, see the list below
cd android && ./gradlew testFullDebugUnitTest assembleFullDebug
git push origin main
```

Then rebase or merge `main` into any open feature branch. After a branch switch run Gradle with
`--no-build-cache --rerun-tasks` (see `AGENTS.md`).

Before pushing, check these on the merged tree:

1. **Database version.** Compare the highest `version` in `android/app/src/test/resources/roomSchemas/com.noop.data.WhoopDatabase/`
   with this fork's expectation (42 when this was written). The fork adds no migration, so a new upstream
   migration needs no renumbering here, but confirm no fork branch added one.
2. **String files.** Upstream adds strings to `strings.xml` in every locale. Fork strings live in separate
   `ring_*_strings.xml` files, so a name clash is the only conflict to look for.
3. **Estimate rule.** New ring screens must use `OuraDetailScaffold`, `OuraPlainScaffold` or show
   `OuraEstimateBadge` themselves.

## Files most likely to conflict

These shared files carry small, additive fork edits. Expect to re-apply a hunk or two after a merge.

| File | Fork edit |
|---|---|
| `android/app/src/main/java/com/noop/ui/AppRoot.kt` | `Destination.OuraMethods`, its `composable`, the `ringActive` gate and redirect, `MoreScreen(ringActive)`, the `CompositionLocalProvider` around `NavHost` (not re-indented on purpose) |
| `.../ui/NotificationsSettingsScreen.kt` | ring-only alerts card at the top |
| `.../NoopApplication.kt` | two lines scheduling the ring alert worker and range watcher |
| `.../notif/StaleBatteryWorker.kt` | skips when the active device is an Oura ring |
| `.../ouraviews/today/OuraTodayScreen.kt` | top-right Find my ring icon, onboarding card, Methods link in the info dialog |
| `.../ouraviews/common/OuraCommonUi.kt`, `.../ouraviews/trends/OuraTrendsUi.kt`, `.../ouraviews/sleep/OuraSleepScreen.kt` | one badge line each |
| `.../ouraviews/common/OuraRingReader.kt`, `.../ouraviews/common/OuraSeriesChart.kt` | performance changes |
| `.../data/WhoopRepository.kt` | one added `eventsByKind` wrapper |
| `.../ui/HealthScreen.kt` | ring mode for the Health tab (`activeIsOura`): ring status card instead of strap Sync, ring vital tiles via `RingHealthVitals` (no SpO2, HRV and resp as "Not from ring"), ring live-HR wording, Vitality without HRV or steps, ring empty state, ring-worded Fitness Age and skin-temp footer, recovery Contributors hidden; `VitalSignsScreen` uses the same filter |
| `.../ui/RingHealthVitals.kt` (new) | pure tile filter for the above |
| `.../analytics/IntelligenceEngine.kt` | `readRrWindow` returns no R-R for an Oura owner (no ring-derived HRV or RSA resp); `rrAwareDayCacheKey` adds `ouraNoRr=1` so cached nights recompute |

Upstream files that change most often and are worth reading first in a merge: `AppRoot.kt`,
`ui/SettingsScreen.kt`, `ui/TodayScreen.kt`, `collect/SourceCoordinator.kt`, `ble/OuraLiveSource.kt`,
`res/values*/strings.xml`, `data/WhoopRepository.kt`, `data/WhoopDao.kt`.
