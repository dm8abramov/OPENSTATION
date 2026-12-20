#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=build/portal
mkdir -p "$out"
"${CXX:-c++}" -std=c++17 -DOPENSTATION_SBERPORTAL=1 -Idaemon/src -Idaemon/third_party \
    portal/tests/portal_test.cpp daemon/src/config.cpp -o "$out/portal_test"
"$out/portal_test"
if [[ $# -gt 0 ]]; then
    SDK=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
    BT="$SDK/build-tools/${BUILD_TOOLS:-35.0.1}"
    "$BT/apksigner" verify "$1"
    "$BT/aapt" dump badging "$1" | grep -E "^(package:|native-code:|sdkVersion:|targetSdkVersion:)"
    python3 - "$1" <<'PY'
import sys, zipfile
from hashlib import sha256
with zipfile.ZipFile(sys.argv[1]) as apk:
    prefix = "lib/armeabi-v7a/"
    shared = [path for path in apk.namelist() if path.startswith("lib/") and path.endswith(".so")]
    assert all(path.startswith(prefix) for path in shared), shared
    for name, digest in {
        "libonnxruntime.so": "7a8f17a707e52e0ac3a026be319272876d9eae61f4bb19585292772d785f7744",
        "libsherpa-onnx-c-api.so": "b46b3da2914472f4cd48168ec28712fbe024757b9b7875e255dfd9ceb4ac09a8",
    }.items():
        assert sha256(apk.read(prefix + name)).hexdigest() == digest, name
    engine = apk.read(prefix + "libshairport_sync.so")
    assert engine[:5] == b'\x7fELF\x01' and engine[18:20] == b'\x28\x00'
    for entry in (b"Java_com_hkfuertes_shairport_Engine_run", b"Java_com_hkfuertes_shairport_Engine_stop",
                  b"onPlaybackStarted", b"onMediaEvent", b"Java_com_hkfuertes_shairport_Engine_transport",
                  b"sendMediaRemoteCommand", b"updateMRNowPlayingInfo", b"mdnsPublish", b"mdnsUnpublish", b"AAudioStream_write"):
        assert entry in engine, entry
    for entry in (b"nqptp", b"_airplay._tcp", b"timingProtocol", b"airplay2", b"_raop._tcp"):
        assert entry in engine, entry
    clock = apk.read(prefix + "libnqptp.so")
    assert clock[:5] == b'\x7fELF\x01' and clock[18:20] == b'\x28\x00'
    assert b"NQPTP_SHM_DIRECTORY" in clock and b"setresuid" in clock and b"ready" in clock
    assert b"--standalone" in clock and b"files/ptp/external" in clock
    assert apk.getinfo("assets/airplay-licenses/NQPTP.txt").file_size > 0
    assert apk.getinfo("assets/airplay-licenses/FFmpeg.txt").file_size > 0
    daemon = apk.read(prefix + 'libopenstationd.so')
    assert daemon[:5] == b'\x7fELF\x01' and daemon[18:20] == b'\x28\x00'
    assert b'/data/local/openstation' not in daemon
    assert apk.getinfo('assets/portal/models/silero_vad.int8.onnx').file_size > 0
    print("Signed ARMv7 APK, AirPlay and voice libraries verified")
PY
fi
