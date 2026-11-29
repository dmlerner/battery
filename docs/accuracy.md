# Estimate accuracy (BATT-nc0wjx, BATT-ejcvjo)

How good the "time left" number really is, measured by replaying the estimator over real readings.

## How it's measured

`core/.../Replay.kt`, run with
`./gradlew :core:replay -Pcsv=data/<device>-samples-<date>.csv [-Ptune=phone|watch]`.

At every unplugged reading the estimator is given only the readings before it. Its prediction is then
compared with what actually happened next:

- **time left**: the predicted rate against the actual average drain from that reading to the end of
  the unplugged stretch (next charge, or a gap of 3 h or more). Only scored when at least 1 h and
  3 points of the stretch follow. Error = predicted time-left / actual − 1, so +20% means it promised
  20% too much time. The battery almost never reaches 0%, so the actual drain until the next charge
  stands in for "the time the level really dropped by that much".
- **next 10 points**: predicted vs actual time for the level to fall 10 points, when that happens
  before the next charge.

Readings come off the device with
`adb shell content read --uri content://com.batteryleft.samples/samples.csv` (the `SamplesProvider`
added for this, readable only by the adb shell through `android.permission.DUMP`). Release builds
can't be read with `run-as`.

## Pixel 8 (phone), 2026-11-13 → 2026-11-18

456 readings over 4.9 days. Overall unplugged drain is **3.98 %/h** (about 25 h on a full charge). The
old default assumed 2.78 %/h (36 h).

Before (shared watch defaults: window 6 h, half-life 2 h, blend half 2 h, default 2.78 %/h):

| | n | median abs err | median signed | within ±20% |
|---|---|---|---|---|
| time left (all) | 299 | 27% | -2% | 37% |
| time left, BLENDED | 264 | 27% | -2% | 37% |
| time left, HISTORY | 25 | 20% | -10% | 52% |
| time left, RECENT (no history yet) | 8 | 228% | +228% | 0% |
| time left, DEFAULT | 2 | 59% | +59% | 0% |
| next 10 points | 238 | 23% | -4% | 43% |

After (`Params.PHONE`: default rate 4.0 %/h, other knobs unchanged):

| | n | median abs err | median signed | within ±20% |
|---|---|---|---|---|
| time left (all) | 299 | 27% | -2% | 37% |
| time left, BLENDED | 264 | 27% | -2% | 37% |
| time left, HISTORY | 25 | 20% | -10% | 52% |
| time left, RECENT (no history yet) | 8 | 146% | +146% | 0% |
| time left, DEFAULT | 2 | 10% | +10% | 100% |
| next 10 points | 238 | 23% | -4% | 44% |

The default rate only matters for the first day after install, before there is any history. The
phone's install is past that, so the overall row doesn't move. A fresh install (or a cleared log)
now starts close to right instead of promising about 45% too much time.

### Why the median is still about 27% (target was 15%)

Baselines on the same data (median abs time-left error):

| predictor | error |
|---|---|
| current blend of recent and history | 27.2% |
| history only (blend half → ∞) | 37.2% |
| one constant rate, the true 5-day average (uses hindsight) | 41.9% |
| best of an 80-point grid over window, half-life and blend half | 26.2% |

Tuning the knobs gains about 1 point, which is noise on 5 days of data, so they stay as they are. The
current estimator already beats a hindsight constant by a lot. What's left is how the phone gets used:
drain by hour of day runs about **2 %/h overnight (00-07h)** and **4-8 %/h during the day**. A single
"average drain" can't be right at both 8 am and midnight.

Next step: a time-of-day drain profile for the history part (ticket BATT-ejcvjo, below).

### Time-of-day profile (BATT-ejcvjo, 2026-11-18)

The history part is now a per-hour-of-day drain profile instead of one all-day average
(`Estimator.hourlyProfile`), and time left walks the forecast forward hour by hour (`Projection`):

- Each drop between two readings in a past unplugged stretch is spread over the clock hours (local time)
  it spans. Hourly drop and hours are smoothed 1-2-1 with the neighbouring hours, and each hour gets
  `profilePriorH` = 1 pseudo-hour at the all-day average, so hours with little data fall back to it.
- The rate at lead time t is `w(t) * recent + (1 - w(t)) * profile[hour]`, with
  `w(t) = w0 * exp(-t / recentHorizonH)`, `w0` the old blend weight (span / (span + 2 h)) and
  `recentHorizonH` = 4 h. The recent slope speaks for the next few hours; the profile for later ones.
- With no history yet the recent slope doesn't fade (the default rate is only a guess).
- `Estimate.percentPerHour` is now the forecast rate right now; time left is no longer level / rate.
- `Replay` scores the forecast itself: predicted hours for the drop that really happened over the rest of
  the stretch, against the hours it took. For a flat rate this is the same as before (the old model still
  replays at 27.2%).

`Params.PHONE` (window 6 h, half-life 2 h, blend half 2 h, default 4 %/h, prior 1 h, horizon 4 h) on the
same phone log:

| | n | median abs err | median signed | within ±20% |
|---|---|---|---|---|
| time left (all) | 299 | 24% | +3% | 41% |
| time left, BLENDED | 264 | 24% | +4% | 42% |
| time left, HISTORY | 25 | 21% | -17% | 40% |
| time left, RECENT (no history yet) | 8 | 146% | +146% | 0% |
| time left, DEFAULT | 2 | 10% | +10% | 100% |
| next 10 points | 238 | 23% | -2% | 40% |

| predictor (median abs error) | time left | next 10 points |
|---|---|---|
| old: flat history, blended with recent | 27.2% | 23% |
| history only, flat all-day average | 37.2% | |
| history only, time-of-day profile | 29.8% | |
| **profile + recent slope fading over 4 h (kept)** | **24.5%** | **23.0%** |
| profile (prior 2 h) + recent slope, no fade | 29% | 21% |
| profile scaled by (recent / profile at the same hours), fading 4 h | 22.8% | 30% |

Decisions:

- **Kept**, because time left drops 27.2% → 24.5% (within ±20%: 37% → 41%) with next-10-points unchanged,
  and history alone improves from 37% to 30%, which shows the profile itself carries the day/night signal.
  It is about 3 points on 5 days (about 5 discharge stretches), so treat it as "clearly not worse, likely
  better"; re-check when more readings are pulled.
- The recent knobs (window, half-life, blend half) stay where they were. Only the two new knobs come from
  the grid (`-Ptune=phone` now searches them too and ranks by the mean of both metrics). Neighbouring
  settings (prior 1-2 h, horizon 4-8 h, half-life 2-8 h) all land at 24-27% / 23-25%, so this isn't a
  lucky single point.
- **Rejected**, the multiplicative blend (scale the whole profile by how today's recent slope compares
  with the profile's usual rate at those hours). It has the best time-left (22.8%) but worsens the next 10
  points from 23% to 30%: the per-hour ratio is noisy over a short window. The additive fade is simpler
  and doesn't trade one number for the other.
- **Rejected**, the profile without a fade. It is worse (29%) because a daytime recent slope gets applied
  to the night hours ahead.
- The watch uses the same defaults until its own readings are replayed (BATT-asuhrl).

## Pixel Watch 5, 2026-11-13 → 2026-11-18 (BATT-asuhrl)

Installed the export build over the old one (`install -r` kept the log) and pulled it into
`data/watch-samples-2026-11-18.csv`: 373 readings over 4.9 days. Overall unplugged drain is **7.08 %/h**
(about 14 h on a full charge), not the 2.78 %/h (36 h) the watch defaulted to. The watch drains almost
twice as fast as the phone.

Before (`Params.WATCH` with default rate 2.78 %/h):

| | n | median abs err | median signed | within ±20% |
|---|---|---|---|---|
| time left (all) | 191 | 33% | +33% | 33% |
| time left, RECENT | 11 | 23% | +22% | 36% |
| time left, BLENDED | 147 | 36% | +36% | 31% |
| time left, HISTORY | 29 | 36% | +30% | 31% |
| time left, DEFAULT | 4 | 9% | -9% | 100% |
| next 10 points | 181 | 32% | +23% | 34% |

After (default rate 7.1 %/h, set in `Params.WATCH`):

| | n | median abs err | median signed | within ±20% |
|---|---|---|---|---|
| time left (all) | 191 | 38% | +31% | 29% |
| time left, RECENT | 11 | 45% | -45% | 0% |
| time left, BLENDED | 147 | 36% | +36% | 31% |
| time left, HISTORY | 29 | 36% | +30% | 31% |
| time left, DEFAULT | 4 | 64% | -64% | 0% |
| next 10 points | 181 | 34% | +20% | 33% |

Decisions:

- **Default rate 2.78 → 7.1 %/h**, as the ticket says when the overall drain differs much. Note the replay
  scores slightly *worse* (33% → 38%) on this log, but only through the 15 readings scored with no or
  little history (DEFAULT n=4, RECENT n=11); in the first stretches of this log the watch happened to drain
  slower than its 5-day average (signed -64%/-45% now, a too-short estimate). A fresh install with 2.78 would
  promise about 2.5x too much time at the 7 %/h the watch really averages, so 7.1 stays. Re-check when more
  history exists.
- **Other knobs unchanged.** Baselines: pre-profile flat model 41-43%, constant hindsight rate 38.5%, current
  38%. The best grid point is 30.5-32% (window 6 h, half-life 1 h, blend half 2 h), a gain of 6 points, but
  the grid was run with default 2.78, the top ten differ from each other by under 2 points and from the
  defaults only by shortening half-life, and next-10 error gets worse for some of them (30-33% vs 32%).
  With only about 5 stretches that is not clearly beyond noise, so no change; revisit with 2+ weeks of data.
- The watch's time left is noisier than the phone's (33-38% vs 24%): watch drain depends heavily on
  screen/LTE/workout bursts that the hour-of-day profile can't see.
- Regression guard: `ReplayTest.realWatchHistoryStaysAsGoodAsMeasured` (time left < 42%, next 10 < 38%).
