#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
NDK=${ANDROID_NDK:-"$SDK/ndk/25.2.9519653"}
export PATH="$SDK/cmake/3.22.1/bin:$PATH"
out=build/portal
abi=armeabi-v7a
test_mode=OFF
if [[ "${1:-}" == "--emulator" ]]; then
    abi=arm64-v8a
    test_mode=ON
fi
lib="$out/jniLibs/$abi"
mkdir -p "$lib"
archive="$out/sherpa.tar.bz2"
if [[ ! -s "$archive" ]]; then
    curl -fsSL --retry 2 -o "$archive.part" https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.2/sherpa-onnx-v2.0.2-android.tar.bz2
    mv "$archive.part" "$archive"
fi
echo "08d22f7eb5c49bd161d248633eeb66e84735725706e21202b684800e5081a029  $archive" | shasum -a 256 -c -
tar -xjf "$archive" -C "$out" ./jniLibs/"$abi"/{libonnxruntime.so,libsherpa-onnx-c-api.so}
python3 portal/stage.py
cmake -S "$out/native" -B "$out/cmake-$abi" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DOPENSTATION_PORTAL_EMULATOR="$test_mode" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release -DOPENSTATION_SBERPORTAL=ON
cmake --build "$out/cmake-$abi" --target openstationd -j"${JOBS:-6}"
portal/airplay.sh "$abi"
strip=("$NDK"/toolchains/llvm/prebuilt/*/bin/llvm-strip)
"${strip[0]}" --strip-unneeded -o "$lib/libopenstationd.so" "$out/cmake-$abi/openstationd"
mkdir -p "$out/assets/portal"
cp -R assets/alice/cacert.pem assets/alice/models "$out/assets/portal/"
