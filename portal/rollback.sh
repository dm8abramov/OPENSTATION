#!/usr/bin/env bash
# Restore the two-app SberPortal installation without removing data from either version.
set -euo pipefail
device=${1:?Usage: portal/rollback.sh ADB_SERIAL}
adb_device() { adb -s "$device" "$@"; }
[[ "$(adb_device shell getprop ro.product.device | tr -d '\r')" == stargate ]] || {
    echo 'Expected SberPortal (stargate)' >&2
    exit 1
}
for package in com.openstation.launcher local.openstation.sberportal.runtime; do
    adb_device shell pm path "$package" | grep -q '^package:' || {
        echo "Missing legacy package $package" >&2
        exit 1
    }
done
adb_device shell pm enable --user 0 com.openstation.launcher
adb_device shell pm enable --user 0 local.openstation.sberportal.runtime
adb_device shell cmd package set-home-activity --user 0 com.openstation.launcher/.MainActivity
adb_device shell am force-stop com.openstation.launcher.sberportal
adb_device shell pm disable-user --user 0 com.openstation.launcher.sberportal
adb_device shell am start -W -n local.openstation.sberportal.runtime/.StartActivity
adb_device shell am start -W -n com.openstation.launcher/.MainActivity
adb_device shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
