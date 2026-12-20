#!/usr/bin/env bash
# Build Shairport Sync and the optional AirPlay 2 PTP clock for Android.
set -euo pipefail
cd "$(dirname "$0")/.."
abi=${1:?expected Android ABI}
case "$abi" in armeabi-v7a|arm64-v8a) ;; *) exit 2 ;; esac
SDK=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
NDK=${ANDROID_NDK:-"$SDK/ndk/25.2.9519653"}
llvm=("$NDK"/toolchains/llvm/prebuilt/*/bin)
export PATH="${llvm[0]}:$SDK/cmake/3.22.1/bin:$PATH"
out="$PWD/build/portal"
src="$out/airplay-src"
scripts="$PWD/portal/airplay"
mkdir -p "$src" "$out/jniLibs/$abi"

unpack_source() {
    local name=$1 archive="$src/$1.tar.gz" url="https://github.com/$2/archive/$3.tar.gz" sha=$4
    if [[ -f "$src/$name/.source-sha" && "$(cat "$src/$name/.source-sha")" == "$sha" ]]; then
        return
    fi
    if [[ ! -s "$archive" ]] || ! echo "$sha  $archive" | shasum -a 256 -c - >/dev/null; then
        curl -fsSL --retry 2 -o "$archive.part" "$url"
        echo "$sha  $archive.part" | shasum -a 256 -c -
        mv "$archive.part" "$archive"
    fi
    mkdir -p "$src/$name"
    tar -xzf "$archive" -C "$src/$name" --strip-components=1
    echo "$sha" > "$src/$name/.source-sha"
}

unpack_source popt rpm-software-management/popt refs/tags/popt-1.19-release 6eb40d650526cb9fe63eb4415bcecdf9cf306f7556e77eff689abc5a44670060
unpack_source libconfig hyperrealm/libconfig refs/tags/v1.8.1 e95798d2992a66ecd547ce3651d7e10642ff2211427c43a7238186ff4c372627
unpack_source ffmpeg FFmpeg/FFmpeg refs/tags/n8.1.2 9fd092511605bbebafe095ea6d38d9e40f34d12f7386e1258372df8be0576eb7
unpack_source android hkfuertes/shairport-android 061495758f1a37ca27b11098a98043a1f05b2bb1 4dfb1017a779561c9cf6e7c3421406a76f7f66a0efa57c20a36dd5ccda108037
unpack_source upstream mikebrady/shairport-sync 28b969a4137090d59c7fc8c18c2e1665d6ef7822 a6008b424152ff2fd9df14ab4782d3900c2005fc71bba9b6b6c1a78d0dbdc60f

patches=("$src"/android/native/patches/shairport-sync/{0002,0003,0005,0007,0008,0012}-*.patch "$scripts/portal.patch" "$scripts/media.patch")
key=$(shasum -a 256 "$src/upstream/.source-sha" "${patches[@]}" | shasum -a 256)
if [[ ! -f "$src/sync/.patches" || "$(cat "$src/sync/.patches")" != "$key" ]]; then
    work=$(mktemp -d "$src/sync.XXXXXXXX")
    cp -R "$src/upstream/." "$work/"
    for file in "${patches[@]}"; do
        patch -d "$work" -p1 -f < "$file"
    done
    echo "$key" > "$work/.patches"
    python3 - "$work" "$src/sync" <<'PY'
from pathlib import Path
import shutil, sys
work, dest = map(Path, sys.argv[1:])
if dest.exists():
    shutil.rmtree(dest)
work.rename(dest)
PY
fi

"$scripts/deps.sh" "$abi" "$src"
python3 "$scripts/prepare.py" "$src" "$abi"
(cd "$src/ffmpeg" && "$scripts/ffmpeg.sh" "$abi" "$src/ff-$abi")
cmake -S "$scripts" -B "$out/airplay-$abi" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DPORTAL_TEST_PTP_PORTS="${PORTAL_TEST_PTP_PORTS:-OFF}" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release
cmake --build "$out/airplay-$abi" -j"${JOBS:-6}"
llvm-strip --strip-unneeded -o "$out/jniLibs/$abi/libshairport_sync.so" "$out/airplay-$abi/libshairport_sync.so"
llvm-strip --strip-unneeded -o "$out/jniLibs/$abi/libnqptp.so" "$out/airplay-$abi/nqptp"
ap2="$src/ap2/$abi"
licenses="$out/assets/airplay-licenses"
mkdir -p "$licenses"
cp "$src/sync/LICENSES" "$licenses/Shairport-Sync.txt"
cp "$src/popt/COPYING" "$licenses/popt.txt"
cp "$src/libconfig/LICENSE" "$licenses/libconfig.txt"
cp "$src/ffmpeg/COPYING.LGPLv2.1" "$licenses/FFmpeg.txt"
cp "$ap2/nqptp/COPYING" "$licenses/NQPTP.txt"
cp "$ap2/build-libgcrypt/COPYING.LIB" "$licenses/libgcrypt.txt"
cp "$ap2/build-libgpg-error/COPYING.LIB" "$licenses/libgpg-error.txt"
cp "$ap2/build-libplist/COPYING.LESSER" "$licenses/libplist.txt"
cp "$ap2/build-util-linux/libuuid/COPYING" "$licenses/libuuid.txt"
cp "$ap2/build-libsodium/LICENSE" "$licenses/libsodium.txt"
