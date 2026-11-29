#!/usr/bin/env bash
# Run every 5 min by the transient user timer "batteryleft-install" (see README "Install").
# Installs Battery Left on Alex's Pixel Watch and Pixel 8 the first time each shows up on wireless adb
# (both turn Wireless debugging on while charging, via chargedebug), notes it on magic-todo task 71dd,
# and stops its own timer once both are done or after the deadline.
set -uo pipefail
DIR="$(cd "$(dirname "$0")/.." && pwd)"
STATE="$HOME/.local/state/batteryleft"; mkdir -p "$STATE"
TODO="/home/you/Drive/life/personal/magic-todo/bin/todo"
WATCH=WATCHSERIAL1; PHONE=PHONESERIAL0  # watch: new Pixel Watch 5 large since 2026-11-24 (old small one: WATCHSERIAL0)
DEADLINE=$(date -d 2026-11-27 +%s)
log() { echo "$(date '+%F %T') $*" >> "$STATE/autoinstall.log"; }

stop_timer() { log "stopping timer: $1"; systemctl --user stop batteryleft-install.timer 2>/dev/null; exit 0; }
[ -f "$STATE/wear.done" ] && [ -f "$STATE/mobile.done" ] && stop_timer "both installed"
[ "$(date +%s)" -gt "$DEADLINE" ] && stop_timer "deadline passed"

# Connect whatever advertises wireless adb.
timeout 8 avahi-browse -rpt _adb-tls-connect._tcp 2>/dev/null | awk -F';' '/^=/ && $3=="IPv4" {print $8":"$9}' | sort -u |
  while read -r hp; do timeout 10 adb connect "$hp" >/dev/null 2>&1; done

for t in $(adb devices | awk 'NR>1 && $2=="device" {print $1}'); do
  sn=$(timeout 10 adb -s "$t" shell getprop ro.serialno 2>/dev/null | tr -d '\r')
  case "$sn" in
    "$WATCH") kind=wear; name=watch ;;
    "$PHONE") kind=mobile; name=phone ;;
    *) continue ;;
  esac
  [ -f "$STATE/$kind.done" ] && continue
  if out=$("$DIR/tools/install.sh" "$t" "$kind" 2>&1); then
    touch "$STATE/$kind.done"; log "installed $kind on $t"
    "$TODO" edit 71dd --add-note "[$(date '+%F %H:%M') autoinstall] Battery Left installed on the $name." >/dev/null 2>&1
  else
    log "install $kind on $t failed: $(echo "$out" | tail -3 | tr '\n' ' ')"
  fi
done
