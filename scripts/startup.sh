#!/usr/bin/env bash
# Measures Passbook's cold start on the emulator: N runs of force-stop then `am start -W`, printing each TotalTime and the
# median and range, with the host's load average, because the emulator shares the machine's CPUs and a loaded host is noise.
#
#   scripts/startup.sh [runs] [compile]
#
# runs     how many cold starts (default 8).
# compile  what ART is told to do before measuring:
#            keep     leave the app as it is (default),
#            none     throw away any compiled code (`cmd package compile --reset`), the state just after a sideload,
#            profile  install the APK's baseline profile (via androidx.profileinstaller) and compile with it, the state an
#                     app from the Play Store is in after install (`speed-profile`).
#
# Only ever runs against the emulator: the serial is fixed to emulator-5554 and checked to be an emulator. A phone holding
# real data is never touched. Install the build to measure first (for example the `perf` APK with `adb -s emulator-5554 install -r`).
set -euo pipefail
SERIAL=emulator-5554
export ANDROID_SERIAL=$SERIAL
ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
PKG=app.passbook
RUNS="${1:-8}"
COMPILE="${2:-keep}"
a() { "$ADB" -s "$SERIAL" "$@"; }

[[ "$(a shell getprop ro.kernel.qemu 2>/dev/null | tr -d '\r')" == 1 || "$(a shell getprop ro.boot.qemu 2>/dev/null | tr -d '\r')" == 1 ]] \
  || { echo "$SERIAL is not an emulator; refusing to measure." >&2; exit 1; }
a shell pm path "$PKG" >/dev/null || { echo "$PKG is not installed on $SERIAL." >&2; exit 1; }

case "$COMPILE" in
  keep) ;;
  none) a shell cmd package compile --reset "$PKG" >/dev/null ;;
  profile)
    # The receiver ships with androidx.profileinstaller; it copies assets/dexopt/baseline.prof to where ART reads it.
    a shell am start -W -n "$PKG/.MainActivity" >/dev/null; sleep 3
    a shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE "$PKG/androidx.profileinstaller.ProfileInstallReceiver" | tail -1
    a shell am force-stop "$PKG"
    a shell cmd package compile -f -m speed-profile "$PKG" >/dev/null ;;
  *) echo "compile must be keep, none or profile" >&2; exit 2 ;;
esac

flags=$(a shell dumpsys package "$PKG" | grep -m1 pkgFlags | tr -d '\r' | sed 's/^ *//')
state=$(a shell dumpsys package dexopt 2>/dev/null | tr -d "\r" | grep -A2 "^  \[$PKG\]$" | grep -m1 -o 'status=[a-z-]*' || true)
echo "build: $flags  compiled: ${state:-unknown}"
echo "load before: $(uptime | sed 's/.*load average[s]*: //')"

times=()
for i in $(seq 1 "$RUNS"); do
  a shell am force-stop "$PKG"; sleep 1
  t=$(a shell am start -W -n "$PKG/.MainActivity" | tr -d '\r' | awk -F': ' '/TotalTime/ {print $2}')
  times+=("$t"); echo "run $i: ${t} ms"
  sleep 2
done
echo "load after:  $(uptime | sed 's/.*load average[s]*: //')"
printf '%s\n' "${times[@]}" | sort -n | awk '{v[NR]=$1} END {m = NR % 2 ? v[(NR+1)/2] : (v[NR/2] + v[NR/2+1]) / 2; printf "median %d ms, range %d–%d ms, n=%d\n", m, v[1], v[NR], NR}'
