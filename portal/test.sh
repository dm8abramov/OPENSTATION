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
    daemon = apk.read(prefix + 'libopenstationd.so')
    assert daemon[:5] == b'\x7fELF\x01' and daemon[18:20] == b'\x28\x00'
    assert b'/data/local/openstation' not in daemon
    assert apk.getinfo('assets/portal/models/silero_vad.int8.onnx').file_size > 0
    print("Signed ARMv7 APK and voice libraries verified")
PY
fi
