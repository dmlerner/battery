#!/usr/bin/env bash
# Install Battery Left on one adb device and start sampling.
#   tools/install.sh <adb-serial> wear|mobile
# wear: on a FIRST install only, also adds the tile to the carousel (developer debug-surface broadcast).
# Never on a reinstall: which tiles Alex keeps, and their order, are his (todo x41j).
set -euo pipefail
SERIAL=$1; KIND=$2
DIR="$(cd "$(dirname "$0")/.." && pwd)"
APK="$DIR/$KIND/build/outputs/apk/release/$KIND-release.apk"
[ -f "$APK" ] || { echo "no $APK; run ./gradlew assembleRelease" >&2; exit 1; }
FRESH=0; adb -s "$SERIAL" shell pm path com.batteryleft >/dev/null 2>&1 || FRESH=1
adb -s "$SERIAL" install -r "$APK"
if [ "$KIND" = wear ]; then
  adb -s "$SERIAL" shell cmd package compile -f -m speed com.batteryleft >/dev/null || true
fi
# Explicit broadcast starts the process: schedules the 15-min sampler and takes the first reading.
adb -s "$SERIAL" shell am broadcast -n com.batteryleft/com.batteryleft.shared.StartReceiver >/dev/null
adb -s "$SERIAL" shell dumpsys deviceidle whitelist +com.batteryleft >/dev/null || true
adb -s "$SERIAL" shell appops set com.batteryleft AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore || true
if [ "$KIND" = wear ] && [ "$FRESH" = 1 ]; then
  adb -s "$SERIAL" shell am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE \
    --es operation add-tile --ecn component com.batteryleft/com.batteryleft.wear.BatteryTileService || true
fi
echo "installed $KIND on $SERIAL"
