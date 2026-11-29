# Battery Left

Battery percent **and how long it will last**, on the Pixel Watch (complication, tile, app) and the Pixel 8
(home-screen widget, app). Package `com.batteryleft` on both.

## What it shows

- **Complication** (bar / ring = battery level): percent on one side, time left on the other.
  Time left is hours (`18h`, `4.5h` under 10 h), dropping to minutes under an hour (`45m`).
  While charging it shows time to full (`+45m`) or `full`.
  Three sources in the complication picker, same data; they differ only in which text the face puts first,
  because each watch face decides where "text" and "title" go:
  - **Battery: % | time left** and **Battery: time left | %**: try both, keep whichever reads right on your face.
    (On Pixel "Athletica"'s top bar, "time left | %" draws as `62% 22H`.)
  - **Battery: % and time, one line**: `62% 22h` as a single text, for faces that only draw one.
- **Tile** "Battery left": ring, `62%`, `22h 19m left`, `empty tmrw 5:13 PM`, drain rate `2.8%/h`.
- **App**: the same plus a 24 h level graph and what the estimate is based on.
- **Phone widget** "Battery left": `47%  16h left`, a level bar, and when it runs out.

## How the estimate works (`core/.../Estimator.kt`)

Every surface refresh (complication every 5 min) and a 15-minute WorkManager job log a reading
(`time, level, charging`) to `files/samples.csv` (8 days kept). Time left walks a forecast drain rate forward
hour by hour from now until 0%. The forecast blends
- **recent**: weighted least-squares slope over the current unplugged stretch (last 6 h, newer readings weigh more), and
- **history**: a time-of-day profile, the drain in each hour of the day (local time) over the unplugged stretches of the
  last 7 days, smoothed with the neighbouring hours and pulled towards the all-day average where an hour has little data.
  Nights drain far slower than days, so at 10 pm the hours ahead count as cheap.
Just after unplugging, history dominates; the longer you've been unplugged, the more the recent slope counts
(weight = hours / (hours + 2)). That weight fades with how far ahead the forecast looks (e-folding 4 h): what
you're doing now says a lot about the next hour and little about 3 am. The %/h shown next to "empty at" is the
forecast drain right now. Before any history exists the watch assumes 100% lasts 14 h (phone: 25 h), so the first day's
numbers are a guess and get better as readings accumulate. Charging uses Android's own time-to-full when it
has one, otherwise the charge trend.

Accuracy, measured by replaying real readings (`./gradlew :core:replay -Pcsv=...`): see `docs/accuracy.md`.
On the phone the median time-left error is about 24% (27% before the time-of-day profile). The phone uses its
own default of 4 %/h (`Params.PHONE`) until it has history. Pull a device's readings with
`adb shell content read --uri content://com.batteryleft.samples/samples.csv`.

## Build and install

```
./gradlew :core:test assembleRelease
tools/install.sh <adb-serial> wear      # watch: installs, starts sampling; adds the tile on a first install only
tools/install.sh <adb-serial> mobile    # phone
```
Release builds are signed with the debug key (`gradle.properties`), so they install over each other.
Watch: see the `connect-watch` skill. Phone: serial `PHONESERIAL0`, reachable only while charging (chargedebug).

`tools/autoinstall.sh` runs every 5 min from the transient user timer `batteryleft-install`
(`systemctl --user list-timers batteryleft-install.timer`): it installs on the watch and phone the first time
each shows up on wireless adb, notes it on magic-todo task 71dd, and stops itself when both are done
(or on 2026-11-27). Log and markers: `~/.local/state/batteryleft/`.

## After installing

- Watch face: long-press the face > Customize > Complications > pick a slot > "Battery Left" > one of the three sources.
- Tile: the install script adds it on a first install only. Reinstalls never touch the carousel, so a tile you removed
  stays removed (todo x41j). To add it: swipe to the end of the tiles > + > "Battery left".
- Phone: long-press the home screen > Widgets > Battery Left.
