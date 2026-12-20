#!/usr/bin/env bash
# ADB diagnostics only. Never log Bluetooth addresses, names or media metadata.
set -euo pipefail
device=${1:?Usage: portal/bluetooth-audio.sh ADB_SERIAL}
adb_device() { adb -s "$device" "$@"; }
[[ "$(adb_device shell getprop ro.product.device | tr -d '\r')" == stargate ]] || {
    echo 'Expected SberPortal (stargate)' >&2
    exit 1
}
pid=$(adb_device shell pidof com.android.bluetooth | tr -d '\r')
[[ "$pid" =~ ^[0-9]+$ ]] || { echo 'Bluetooth service unavailable' >&2; exit 1; }
adb_device shell dumpsys bluetooth_manager | awk '
    /name=A2dpSinkStateMachine state=/ {print "A2DP", $NF}
    /^AVDTP Stack State:/ {avdtp=1}
    avdtp && /Stream control block:/ {codec=""}
    avdtp && /Configured codec:/ {codec=$NF}
    avdtp && /In use: true/ && codec!="" {print "Active AVDTP codec:",codec; seen=1}
    END {if(!seen) print "No active AVDTP codec reported"}'
adb_device shell dumpsys media.audio_flinger | awk -v pid="$pid" '
    /^Input thread/ {output=0}
    /^Output thread/ {output=1; sid=""; session=""}
    output && /Master mono:|Output device:|Sample rate:/ {print}
    output && $2=="yes" && $3==pid && $4~/^[0-9]+$/ && $10==3 {
        sid=$4; found=1
        print "Bluetooth session", sid, "rate", $9, "channel mask", $8
    }
    output && /effects for session/ {session=$NF}
    output && /Session Status State Engine/ {getline; state=$3}
    output && /- name:/ && (session=="0" || (sid!="" && session==sid)) {
        print "Session",session,"effect",substr($0,index($0,"name:")+6),"state",state
    }
    END {if (!found) print "No active Bluetooth media track"}'
adb_device shell readlink /sys/bus/i2c/devices/4-004c/driver | awk -F/ 'NF {print "Amplifier driver:", $NF}'
