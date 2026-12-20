#!/usr/bin/env bash
# Start only the installed OpenStation timing helper, using an already-root ADB shell.
# No boot changes. The helper exits after two minutes without an active receiver.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?Usage: portal/airplay-clock.sh SERIAL}
apk=build/portal/OpenStation-SberPortal-2.0.12-AirPlay2.apk
entry=lib/armeabi-v7a/libnqptp.so
[[ -s $apk ]] || { echo "Build the AirPlay 2 APK first." >&2; exit 1; }
expected=$(unzip -p "$apk" "$entry" | shasum -a 256 | cut -d' ' -f1)
device=(adb -s "$serial")
if [[ $("${device[@]}" shell id -u | tr -d '\r') != 0 ]]; then
    echo "NQPTP needs a root ADB shell to bind UDP 319 and 320. Nothing was changed." >&2
    exit 1
fi
"${device[@]}" shell -T sh -s "$expected" <<'ANDROID'
set -eu
pkg=com.openstation.launcher.sberportal
base=$(pm path "$pkg")
case "$base" in
    package:/data/app/*/base.apk) base=${base#package:} ;;
    *) echo "Install the OpenStation AirPlay 2 build first." >&2; exit 1 ;;
esac
exe="${base%/base.apk}/lib/arm/libnqptp.so"
test -x "$exe"
actual=$(sha256sum "$exe")
[ "${actual%% *}" = "$1" ] || { echo "Installed PTP helper differs from the local APK." >&2; exit 1; }
# Android 9 tracks service lifetimes via cpuacct. Use OpenStation's existing
# group for its clock. Otherwise restarting adbd after setup kills the clock.
app_pid=$(pidof "$pkg")
case "$app_pid" in *[!0-9]*|'') echo "Start OpenStation first." >&2; exit 1 ;; esac
uid=$(stat -c %u "/data/user/0/$pkg")
group="/uid_${uid}/pid_${app_pid}"
grep -q -F ":cpuacct:$group" "/proc/$app_pid/cgroup"
test -w "/acct$group/cgroup.procs"
dir="/data/user/0/$pkg/files/ptp"
active() {
    [ -s "$dir/external" ] || return 1
    pid=$(cat "$dir/external")
    case "$pid" in *[!0-9]*|'') return 1 ;; esac
    [ "$(readlink "/proc/$pid/exe")" = "$exe" ] || return 1
    while read -r field real effective saved fs; do
        if [ "$field" = "Uid:" ]; then
            [ "$real" = "$uid" ] && [ "$effective" = "$uid" ] && [ "$saved" = "$uid" ] && return 0
            return 1
        fi
    done < "/proc/$pid/status"
    return 1
}
if ! active; then
    trap '' HUP
    setsid "$exe" --standalone </dev/null >/dev/null 2>&1 &
    sleep 1
fi
active || { echo "NQPTP failed to start. Check UDP 319, 320, 9000." >&2; exit 1; }
# Only the already verified helper is attached, after it drops privileges.
if ! grep -Fxq "$pid" "/acct$group/cgroup.procs"; then
    echo "$pid" > "/acct$group/cgroup.procs"
fi
grep -Fxq "$pid" "/acct$group/cgroup.procs"
echo "NQPTP is ready under the app UID. Enable AirPlay 2 and save within two minutes."
ANDROID
