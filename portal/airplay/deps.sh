#!/usr/bin/env bash
# Build the additional Shairport Sync AirPlay 2 dependencies with the NDK on PATH.
# Use the release URLs and archive checksums from the pinned Android port.
set -euo pipefail
abi=$1
src=$2
case "$abi" in
    armeabi-v7a) host=arm-linux-androideabi; cc=armv7a-linux-androideabi28-clang ;;
    arm64-v8a) host=aarch64-linux-android; cc=aarch64-linux-android28-clang ;;
    *) exit 2 ;;
esac
prefix="$src/ap2/$abi"
mkdir -p "$prefix"
export CC=$cc CXX=$cc++ AR=llvm-ar RANLIB=llvm-ranlib STRIP=llvm-strip NM=llvm-nm
export CFLAGS='-O2 -fPIC' CXXFLAGS='-O2 -fPIC' CPPFLAGS="-I$prefix/include" LDFLAGS="-L$prefix/lib"
export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig" PKG_CONFIG_PATH="$prefix/lib/pkgconfig"
export MAKE=gmake
command -v gmake >/dev/null || MAKE=make
flags=(--host="$host" --prefix="$prefix" --disable-shared --enable-static)
jobs=${JOBS:-6}

build_dependency() {
    local name=$1 archive url sha dir
    shift
    read -r _ archive url sha < <(grep -E "^get $name(\.tar\.| )" "$src/android/Dockerfile")
    if [[ $name == libsodium ]]; then
        url=https://github.com/jedisct1/libsodium/releases/download/1.0.20-RELEASE/libsodium-1.0.20.tar.gz
    elif [[ $name == nqptp ]]; then
        url="https://github.com/mikebrady/nqptp/archive/$url.tar.gz"
        archive=nqptp.tar.gz
    fi
    archive="$src/ap2/$archive"
    if [[ ! -s "$archive" ]] || ! echo "$sha  $archive" | shasum -c -a 256 - >/dev/null; then
        curl -fsSL --retry 2 --max-time 120 "$url" -o "$archive.part"
        echo "$sha  $archive.part" | shasum -c -a 256 -
        mv "$archive.part" "$archive"
    fi
    if [[ $name == nqptp ]]; then return; fi
    if [[ -f "$prefix/.$name" && $(cat "$prefix/.$name") == "$sha" ]]; then return; fi
    dir="$prefix/build-$name"
    mkdir -p "$dir"
    cd "$dir"
    tar -xf "$archive" --strip-components=1
    if [[ $name == libgpg-error && $abi == arm64-v8a ]]; then
        sed 's/_priv\[4\]/_priv[40]/' src/syscfg/lock-obj-pub.arm-unknown-linux-androideabi.h > src/syscfg/lock-obj-pub.aarch64-unknown-linux-android.h
    fi
    PATH="$prefix/bin:$PATH" ./configure "${flags[@]}" "$@"
    "$MAKE" -j"$jobs"
    "$MAKE" install
    echo "$sha" > "$prefix/.$name"
}

build_dependency libgpg-error --disable-nls --disable-doc
printf '%s\n' '#include <pthread.h>' '#include <gpg-error.h>' \
    '_Static_assert(sizeof(pthread_mutex_t)==sizeof(((gpgrt_lock_t *)0)->u._priv),"bad mutex ABI");' \
    | "$CC" -I"$prefix/include" -x c -c -o /dev/null -
build_dependency libgcrypt --disable-doc --disable-tests --disable-asm
build_dependency libplist --without-cython
build_dependency util-linux --disable-all-programs --enable-libuuid --disable-year2038 --disable-nls
build_dependency libsodium
build_dependency nqptp
