#!/usr/bin/env bash
# Run from the FFmpeg source tree, with the NDK's llvm tools on PATH.
set -euo pipefail
case "$1" in
    armeabi-v7a) arch=arm; cpu=armv7-a; cc=armv7a-linux-androideabi28-clang ;;
    arm64-v8a) arch=aarch64; cpu=armv8-a; cc=aarch64-linux-android28-clang ;;
    *) exit 2 ;;
esac
out="$2"
mkdir -p "$out"
src=$PWD
cd "$out"
if [[ ! -s ffbuild/config.mak ]] || ! grep -q "^CONFIG_AAC_DECODER=yes" ffbuild/config.mak; then
    "$src/configure" --target-os=android --enable-cross-compile --arch="$arch" --cpu="$cpu" \
        --cc="$cc" --ar=llvm-ar --nm=llvm-nm --ranlib=llvm-ranlib --strip=llvm-strip \
        --enable-pic --enable-static --disable-shared --disable-programs --disable-doc --disable-debug \
        --disable-autodetect --disable-everything --disable-avdevice --disable-avformat --disable-avfilter \
        --disable-swscale --disable-network --enable-decoder=alac,pcm_s16be,aac --enable-parser=aac --enable-small
fi
make=gmake
command -v gmake >/dev/null || make=make
"$make" -j"${JOBS:-6}" libavcodec/libavcodec.a libswresample/libswresample.a libavutil/libavutil.a
