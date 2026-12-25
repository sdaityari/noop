# NOOP - Oura on-device scoring (Android)

**Config version:** `oura-scoring-0.1.0` (`ScoringConfig.VERSION`)
**Code:** `android/app/src/main/java/com/noop/analytics/oura/` (pure Kotlin, no Android, Room or clock dependencies)
**Tests:** `android/app/src/test/java/com/noop/analytics/oura/`
**Parity:** Android-only. There is no Swift twin (`docs/OURA_VIEWS_SPEC.md` section 1.5 allows an explicit Android-only note). If a twin is added, port `ScoringConfig.kt` value for value and pin both with the `swiftc` oracle described in `AGENTS.md`.

## Ground rules

- **Every score is an estimate** computed on the device. There is no external ground truth for this ring. Each result carries `isEstimate = true` and `configVersion`; UI copy must label them ("est.") and must never name them after an Oura score.
- **No fabrication.** The ring gives no respiratory rate, step totals or exercise HR, so none of these is an input anywhere. Views render them as `OuraScoreState.NOT_FROM_RING`. The ring's own 0x5D HRV (avg RMSSD per 5 minutes while it detects sleep, stored as `OURA_HRV` events) is DISPLAY-ONLY: the Sleep screen shows a per-night summary labelled "reported by ring" (`OuraHrvMapper`), and the Health tab HRV tile shows the same nightly average labelled "Ring estimate" (no band, no in-range claim). It is not an input to any score (Readiness (est.) stays HRV-free), and the ring's banked R-R is still withheld from NOOP's own nightly scoring. When a night has no 0x5D record, `OuraRrHrv` (Android only) computes RMSSD per 5 minutes from the banked beat intervals inside the sleep session (at least 30 beat pairs, steps over 20% and over-full buckets dropped). It is display-only in the same places, labelled an estimate, and also feeds the ring stress estimate.
- **Gaps are data.** Missing HR or motion is never interpolated or zero-filled.
- **Pure and deterministic.** One entry point per scorer takes plain data classes (`OuraScoringModels.kt`) and returns a plain data class. Timestamps are unix seconds.
- **All weights and thresholds live in `ScoringConfig`.** To retune: edit the number there, bump `VERSION`, run the tests. Scorer logic holds no score constants.

## Shared vocabulary

| Type | Meaning |
|---|---|
| `OuraScoreState` | `AVAILABLE`, `ESTIMATE` (derived, show "est."), `BUILDING_BASELINE` (needs more nights, no number), `NO_DATA_YET`, `NOT_FROM_RING`. Mirrors spec section 1.1. |
| `ScoreLabel` | `Optimal` (>= 85), `Good` (>= 70), `Fair` (>= 55), `Pay attention` (below 55). Cut-offs in `ScoringConfig.Labels`. |
| `Contributor` | `key`, `score` (0-100 or null), `label`, `state`, `reasonCode` (stable, for localisation), `reason` (one English line), `weight`. |

A contributor's `score` and `label` are null exactly when its `state` is not `ESTIMATE`; its `weight` is always the configured weight.

**Baselines** (shared rule): start once `Baseline.minNights` (3) prior nights exist and lengthen with data up to `Baseline.targetNights` (14). A short baseline is flagged, never hidden.

## Entry points

| Scorer | Call | Returns |
|---|---|---|
| Sleep score | `SleepScore.score(SleepScoreInput)` | `SleepScoreResult` |
| Skin temperature | `TempDeviation.compute(TempDeviationInput)` | `TempDeviationResult` |
| Resting HR | `RestingHr.compute(RestingHrInput)` | `RestingHrResult` |
| Activity | `ActivityEstimate.estimate(ActivityInput)` | `ActivityEstimateResult` |
| Readiness | `HrvFreeReadiness.score(ReadinessInput)` | `ReadinessResult` |

## 1. SleepScore (0-100)

**Inputs:** the ring's own hypnogram (`SleepSegment`s; NOOP does not re-stage), optional motion windows (`MotionWindow`; `null` = unavailable, empty = no motion), `stagingSparse`, personal sleep need (default 480 min), prior nights' timings.

**Method:** seven contributors, each a piecewise-linear `Curve` in `ScoringConfig.Sleep`, combined as a weighted mean over the available ones (missing ones drop out and the weights renormalise).

| Contributor | Weight | Measure |
|---|---|---|
| `total_sleep` | 0.35 | asleep minutes / need (surplus never exceeds 100) |
| `efficiency` | 0.10 | asleep / (asleep + awake) inside the ring's session (not asleep / time in bed) |
| `restfulness` | 0.10 | ring `motion_seconds` per second asleep, blended 50/50 with interior awakenings per hour; awakenings alone if motion is `null` |
| `rem` | 0.10 | REM share of asleep time; unavailable if staging is sparse |
| `deep` | 0.10 | deep share of asleep time; unavailable if staging is sparse |
| `latency` | 0.10 | minutes from session start to the first sustained (>= 10 min) non-wake stretch |
| `timing_regularity` | 0.15 | distance of tonight's sleep midpoint (local clock) from the circular mean midpoint of up to 14 prior nights; needs >= 3 |

**Gating:** a number needs at least 4 available contributors; otherwise `BUILDING_BASELINE` with a `statusNote`. No segments, or no asleep time, is `NO_DATA_YET`.

**Known limits**
- Stages are the ring's; their accuracy cannot be checked here.
- Latency is only observable when the hypnogram starts awake near the session start. If the first segment is already sleep, latency is unknown and is not scored as 0.
- Motion is motion-gated: an empty list reads as "no motion", so an unsynced ring can look perfectly still.
- Timing compares against the user's own history, not an ideal bedtime; the first nights have no timing contributor.
- All curves and weights are unvalidated proposals.

## 2. TempDeviation

**Inputs:** tonight's mean finger skin temperature (`TempNight`) and prior nights, oldest first, tonight excluded.

**Method:** deviation = tonight minus the **median** of the last up-to-14 prior usable nights, in degrees C, and degrees F (the C deviation x 1.8; absolute values also converted with +32). Readings outside 15-45 C are ignored. Status is neutral and makes no health claim: `Near your baseline` (within 0.3 C), `Slightly above/below` (up to 0.8 C), `Above/Below` beyond.

**Gating:** with fewer than 3 usable prior nights the state is `BUILDING_BASELINE`, the deviation is null, and `baselineNights` / `nightsNeeded` give "n of 3". 3-13 nights give a result with `baselineIsShort = true`.

**Known limits:** finger temperature is only comparable across the same ring; a nightly mean is only as good as the caller's wear gating; the spec's own proposal (section 4.6) of >= 5 nights was overridden to 3 by the project owner (change `Baseline.minNights`).

## 3. RestingHr

**Inputs:** HR samples and the sleep window.

**Method:** samples (30-220 bpm only) are grouped into 5-minute buckets, each reduced to its median. `lowestHr` is the smallest bucket median. `restingHr` is the smallest median of the present bucket medians over any run of 6 consecutive buckets (30 minutes) with at least 4 buckets of data ("lowest sustained"); on a tie the earliest window wins and `restingHrStartTs` is that window's start.

**Gating:** coverage (buckets with data / window buckets) below 50% reports neither value (`NO_DATA_YET`, with a `note`). If coverage passes but no 30-minute run has enough data, only `lowestHr` is reported.

**Known limits:** Oura overnight HR is reconstructed from banked inter-beat intervals, so coverage can be uneven. Because the sustained value is a median, up to two of its six buckets may sit above it. Not claimed to match any other device's resting HR.

## 4. ActivityEstimate

**Inputs:** the day's range, sleep ranges to exclude, motion windows, HR samples, resting and max HR.

**Method**
- `motionMinutes`: sum of the ring's `motion_seconds` / 60 (never sample count x cadence).
- `activeMinutes`: minutes of sustained effort (a bout of at least 5 minutes at 2.0 MET or more on the ring's 0x50 series, pauses of 1 minute allowed; 0x47 motion is not used, and days synced before the series was stored count heart-rate minutes only), unioned with minutes at or above 40% of heart-rate reserve.
- `hrLoad`: Edwards-style zone-weighted minutes (zones at 50/60/70/80/90% of reserve, weights 1-5). Each HR sample covers the time to the next sample, capped at 5 minutes, so an HR gap is never filled. Null (with a `loadNote`) when resting or max HR is missing or the reserve is under 10 bpm.
- `inactivityBlocks`: gaps of >= 10 minutes between consecutive motion windows, clipped around sleep ranges. A gap is `STILL_WORN` only if at least half its 5-minute buckets hold an HR sample, otherwise `UNKNOWN` (the ring may be off the finger). `longestStillMin` ignores `UNKNOWN`. The day's leading and trailing stretches are not reported.
- `hrCoverage`: HR-covered share of waking time.

**No step count exists.** `stepsState` and `exerciseHrState` are `NOT_FROM_RING`.

**Known limits:** ring daytime HR is sparse and quality-filtered; windows are treated as instants when measuring gaps; the load is on its own scale and is not comparable to Effort, strain or any Oura figure.

## 5. HrvFreeReadiness ("Readiness (est.)")

Not Charge, not `ReadinessEngine` (which is HRV-based), not an Oura score.

**Inputs:** last night's sleep score, sleep totals (including last night), last night's resting HR and prior resting HR, the `TempDeviationResult`, daily activity loads up to yesterday, and sleep timings.

| Contributor | Weight | Measure |
|---|---|---|
| `previous_night` | 0.25 | last night's `SleepScoreResult` score, passed through |
| `sleep_balance` | 0.15 | sum(slept) / (need x nights) over up to 14 nights (>= 3); surplus never banks |
| `resting_hr` | 0.20 | last night minus the median of up to 14 prior nights (>= 3): 100 at -1 bpm or lower, 60 at +3, 0 at +8 |
| `temperature` | 0.10 | absolute deviation: 100 at <= 0.2 C, 0 at >= 1.0 C; building while `TempDeviation` is |
| `activity_load` | 0.20 | acute (last 3 days) / chronic (up to 14 days, >= 5) load ratio: 100 on 0.8-1.3, 0 at <= 0.4 or >= 2.0 |
| `regularity` | 0.10 | mean absolute circular deviation of up to 14 recent sleep midpoints (>= 3): 100 at <= 20 min, 0 at >= 150 min |

**Gating:** a number needs at least 4 available contributors and `previous_night` among them; otherwise `BUILDING_BASELINE` ("n of 4 inputs"). Bands: `High` >= 80, `Moderate` >= 60, `Low` below.

**Confidence:** `Low` below 7 baseline days, `Medium` 7-13, `High` 14+. `baselineDays` is the shorter of the resting-HR baseline and the sleep history (the weakest link). While no number is shown the confidence is `Low`.

**Known limits:** with no HRV or respiratory-rate signal this is a simpler model than any HRV-based readiness by construction and must not be compared with one. The skin-temperature, load and timing inputs are each only as good as the nights behind them. All weights and curves are unvalidated proposals.

## Integration notes for view code

- The existing Rest score (`sleep_performance`) stays computed and stored but is not shown on Today; Today's sleep ring shows `SleepScore` labelled as an estimate. Show one sleep number per screen so two readouts of one fact cannot disagree.
- Render `reason` for English; use `reasonCode` as the key if a localised string is added later. The package returns English reasons, so any new UI string must still pass `Tools/i18n_audit.py`.
- Feed `ReadinessInput.previousNightScore` from `SleepScoreResult.scoreExact` (or `score`), `tempDeviation` from `TempDeviation.compute`, and `DailyLoad.load` from `ActivityEstimateResult.hrLoad`.
- Persisting scores (spec T7) is out of scope here; store `configVersion` beside any persisted score.


## Ring stress estimate (Android-only, ring only)

`RingStress` (Health tab, "Stress (estimate)"; no Swift twin, a deliberate parity gap). A 0-100 score, higher = more strain, from three components re-weighted when one is missing (at least two required, else no score):

| Component | Weight | Stress 0 -> 100 |
|---|---|---|
| HRV | 0.40 | last night's ring HRV vs the mean of at least 4 prior nights: `50 - 25*z` (SD floored at 10% of the mean) |
| Daytime heart rate | 0.35 | calm waking HR minus resting HR: 8 bpm excess -> 0, 30 bpm -> 100. Calm = the quietest quarter (at least 6) of waking 5-min epochs with heart rate, ranked by de-duplicated 0x47 motion in the epoch and the one before; needs at least 6 waking epochs |
| Sleep | 0.25 | 0.6 x duration shortfall vs 480 min (180 min short = 100) + 0.4 x efficiency (90% -> 0, 65% -> 100) |

Levels: <25 Relaxed, <50 Steady, <75 Elevated, else High. All weights and curves are unvalidated proposals with no ground truth behind them; the UI labels it an estimate.
