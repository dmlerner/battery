# Wi-Fi wake storms on the Pixel Watch (BATT-230wmi, 2026-11-19)

Follow-up to `drain-analysis-2026-11-19.md` section 2 and fix 3: hours where the CPU wakes every ~1.2 s from
`bcmsdh_sdmmc` (Wi-Fi SDIO) at about +5 %/h. Worked offline from the 11-19 16:09 batterystats dump
(`/tmp/batt-2026-11-19/bs.txt`, history 11-17 17:48 to 11-19 16:09), the desktop adb server log (`/tmp/adb.1000.log`)
and the adb commands in Claude session transcripts. The watch was not on adb this session.

## What a storm is

- A steady stream of inbound Wi-Fi packets, one every 1.2 to 1.3 s, for hours. 200 runs of 30 or more wake-ups,
  in 10 episodes: 11-17 17:49 to 18:45, 19:58 to 21:18, 21:37 to 21:47, 22:14 to 22:59 (gap 22:31 to 22:42),
  11-18 10:05 to 12:29.
- Seen as wake reasons only while the CPU is asleep. Each minute NoiseDose holds the CPU for its 10 s probe and then
  sends its Data Layer sync (`Wear_Transport` wake lock at about :10). The stream shows from about :12 until the next
  probe, so the "40 s bursts each minute" are one continuous stream with the awake part hidden.
- During an episode `wifi_radio` never goes idle (no `+wifi_radio` transitions), against one or two a minute
  otherwise: the radio is held in its active state the whole time.
- It needs Wi-Fi associated. The watch had Wi-Fi up for many hours with no storm (11-18 07 to 09 and 13 to 19), so
  Wi-Fi alone is not enough, and neither are NoiseDose's syncs over it.

## What lines up: a live adb wireless-debugging session

From the desktop adb log (both servers, pids 542049 on port 5037 and 1327031 on 5038, both since 11-10):

| Storm episode | adb TLS session to the watch (`adb-WATCHSERIAL0-..._adb-tls-connect._tcp`) |
|---|---|
| ... to 18:44:58 | dropped 18:45 (both servers) |
| 19:58 to 21:18:02 | dropped 21:20:12 |
| 21:37 to 21:47:01 | handshakes 21:35:12 and 21:40 (connect.sh's `ip:port`), dropped 21:47:28 |
| 22:14 to 22:59:58 | handshakes 22:13:16 and 22:13:33 (`ip:port`), dropped 23:03:48 |
| 11-18 10:05 to 12:28:58 | handshakes 10:04:14 and 10:06:14 (`ip:port`), dropped 12:32:08 |

Every episode ends within about 4 minutes of the session dropping, and three of them start 1 to 2 minutes after a
fresh handshake. Battery level at the edges runs from 30% to 100%, so it is not chargedebug's 75% home rule.

Ruled out:
- **Streaming adb from Claude sessions.** No `logcat` without `-d`, no `screenrecord` or `scrcpy`, and no Monitor
  in any storm window. The 11-18 10:05 to 12:29 episode had about 40 adb commands in 2.5 h, all short.
- **`wear-adb-trigger.service`.** It runs `adb devices -l` every 15 s, which only talks to the local server.
- **The Data Layer sync by itself.** There were the same per-minute syncs with Wi-Fi up and no storm.

Not explained: not every live session storms. 11-18 13:05 to 14:34 was probably on the charger, where the CPU doesn't
suspend, so no wake-ups get logged. The same goes for the 11-19 charger test in the drain analysis ("idle adb is not
it"), so that test does not count. 11-18 08:48 to 10:04 was off the charger, but whether that session went to the
watch or the phone can't be told from the log. So the packet source is still unknown. Likely candidates are an
adb-level keepalive or retry from one of the two desktop servers (each one auto-connects over mDNS, and
`connect.sh` adds a third `ip:port` link), or mDNS traffic while wireless debugging is advertised.

## Fix shipped (recommended default, no Alex input needed)

- `~/.claude/skills/connect-watch/release.sh`: the last step of every watch session. If the watch is unplugged, it
  sets chargedebug's `off:60` timer. That turns Wireless debugging off, which drops every adb link to the watch.
  Either way it disconnects `connect.sh`'s `ip:port` links on both servers. On the charger it leaves Wireless
  debugging on, because a storm costs nothing there and the deploy job needs it.
- The connect-watch `SKILL.md` has a new section, "Done with the watch: release it", that says to run it.
- Trade-off: the Off timer wins over charging, so a watch put on the charger within the hour reaches adb only when
  the timer ends. Change it with `OFF_MIN=`.

Expected saving: 0 on a normal day. About 0.6 %/h averaged over a dev-heavy day like 11-17 or 11-18 (5 of 34 clean
hours stormed, at +4 to 6 %/h each).

## Still open

The packet source is still unknown. The live A/B (one link, two links, `ip:port` added, none) is the blocked ticket BATT-mxbyeo,
`Watch: watch on adb - Wi-Fi wake storm A/B`. If it shows one desktop adb server is enough, the cheaper fix is
to stop the second server (port 5038) or turn off its mDNS auto-connect (`ADB_MDNS_AUTO_CONNECT`), and to keep
Wireless debugging on while worn.

### A/B run 2026-11-20 11:33 (BATT-mxbyeo), partial

Watch unplugged (level 95), `on:60` set, screen off at 11:33:52, then no adb to the watch. Two links were up, both
from the mDNS auto-connects to the same watch port (desktop server 5037 and server 5038, no `connect.sh` `ip:port` link).

- Per-link `segs_out` toward the watch over 4 samples at 30 s: **+25 per 30 s (0.83/s) on both links**. So the
  ~0.8 packets/s stream is on each link; no single link or server is the sole source (each link carries it).
- `dumpsys batterystats --history` shows the storm (`bcmsdh_sdmmc` wake every ~1.22 s) from 11:33:41 to 11:35:22,
  53 wakes, i.e. it started the moment the screen went off, while the two links were up.
- At about 11:35:25 both links died by themselves (no adb command was sent; Wi-Fi/wireless debugging dropped) and the
  storm stopped with them. From 11:35:54 on there was no TCP connection to the watch, so the 10 min of phase A
  mostly sampled an empty table.
- Phase B (disconnect one link, then log) could not be run: nothing was left to disconnect.
- Reading: consistent with an adb-level periodic packet (about every 1.2 s, per link) that wakes the watch while the
  session is up; it ends when the link goes. Not yet shown: whether ONE link alone also storms (the cheap fix of
  dropping server 5038 would only help if one link is silent). Next A/B: with the watch unplugged, run with only
  server 5037 connected (`adb -P 5038 disconnect` of the mDNS transport right after screen off).

### Single-link run 2026-11-20 13:49 (BATT-mxbyeo)

Watch unplugged, `on:60` set, 5038 mDNS link disconnected, screen off 13:49:49, then no adb to the watch until 14:00.

- Only server 5037's link up (13:49-13:53): **+25 per 30 s (0.83 pkt/s)**, same rate as with two links. One link alone carries
  the stream, so dropping server 5038 does NOT fix it.
- At 13:53 server 5038 auto-reconnected via mDNS and also carried 0.83 pkt/s; both stayed up to 14:00 (links did not drop this time).
- bcmsdh wakes: 95 in 13:49:50-13:53:00 (single link), 205 in 13:53:30-13:59:50 (two links): storm on throughout.
- Conclusion: the ~1.2 s packet is per adb wireless-debugging session, not per server. The only fix is having no session while
  unplugged (release.sh / Wireless debugging off), already the shipped mitigation. Phase B (disconnect last link) is moot.
