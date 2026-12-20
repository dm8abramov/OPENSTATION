#!/usr/bin/env bash
# Standalone Android build. Reuses the Kotlin compiler shipped with Gradle 8.13.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-"$HOME/Library/Android/sdk"}
BT="$SDK/build-tools/${BUILD_TOOLS:-35.0.1}"
android="$SDK/platforms/android-35/android.jar"
out="$PWD/build/portal"
if [[ -z "${GRADLE_HOME:-}" ]]; then
    candidates=("$HOME"/.gradle/wrapper/dists/gradle-8.13-*/*/gradle-8.13)
    GRADLE_HOME=${candidates[0]}
fi
lib="$GRADLE_HOME/lib"
stdlib=("$lib"/kotlin-stdlib-[0-9]*.jar)
[[ -f "${stdlib[0]}" ]] || { echo "Set GRADLE_HOME to a Gradle 8.13 distribution"; exit 1; }
abi=armeabi-v7a
suffix="-AirPlay2"
if [[ "${1:-}" == "--emulator" ]]; then
    abi=arm64-v8a
    suffix="-AirPlay2-emulator"
fi
[[ -x "$out/jniLibs/$abi/libopenstationd.so" ]] || { echo "Run portal/native.sh first"; exit 1; }
[[ -s "$out/jniLibs/$abi/libshairport_sync.so" ]] || { echo "Run portal/native.sh first"; exit 1; }
[[ -x "$out/jniLibs/$abi/libnqptp.so" ]] || { echo "Run portal/native.sh first"; exit 1; }
src=launcher/app/src/main
work=$(mktemp -d "$out/apk.XXXXXXXX")
mkdir -p "$work/gen" "$work/classes" "$work/dex"
python3 - "$src" "$work" "$abi" <<'PY'
from pathlib import Path
import sys
src, w = map(Path, sys.argv[1:3])
manifest=(src/'AndroidManifest.xml').read_text()
manifest=manifest.replace('<manifest ', '<manifest package="com.openstation.launcher" ',1)
if sys.argv[3] == 'arm64-v8a':
    manifest = manifest.replace('<application', '<application android:debuggable="true"', 1)
(w/'AndroidManifest.xml').write_text(manifest)
(w/'gen/BuildConfig.java').write_text('package com.openstation.launcher; public final class BuildConfig { public static final String VERSION_NAME = "2.0.12"; }')
PY
"$BT/aapt2" compile --dir "$src/res" -o "$work/res.zip"
"$BT/aapt2" link -I "$android" -o "$work/resources.apk" --manifest "$work/AndroidManifest.xml" \
    --rename-manifest-package com.openstation.launcher.sberportal --version-code 103 --version-name 2.0.12 \
    --min-sdk-version 28 --target-sdk-version 28 --java "$work/gen" -A "$src/assets" -A "$out/assets" "$work/res.zip"
find "$work/gen" -name '*.java' -print0 | xargs -0 javac --release 8 -d "$work/classes"
java -Xmx3g -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 1.8 -language-version 1.9 \
    -classpath "$android:$work/classes:${stdlib[0]}" -d "$work/kotlin.jar" "$src/java"
jar cf "$work/resources.jar" -C "$work/classes" .
"$BT/d8" --min-api 28 --lib "$android" --output "$work/dex" "$work/resources.jar" "$work/kotlin.jar" "${stdlib[0]}"
python3 - "$work" "$out" "$abi" <<'PY'
import sys,zipfile
from pathlib import Path
work, out = map(Path,sys.argv[1:3])
abi=sys.argv[3]
with zipfile.ZipFile(work/'resources.apk','a',zipfile.ZIP_DEFLATED) as z:
    for dex in (work/'dex').glob('classes*.dex'): z.write(dex, dex.name)
    for so in (out/'jniLibs'/abi).glob('*.so'): z.write(so, 'lib/'+abi+'/'+so.name)
    for item in ('assets/portal/cacert.pem','assets/market_catalog.json','assets/portal/models/silero_vad.int8.onnx'):
        assert item in z.namelist(), item
PY
"$BT/zipalign" -f 4 "$work/resources.apk" "$work/aligned.apk"
ks=${DEBUG_KEYSTORE:-"$HOME/.android/debug.keystore"}
if [[ ! -f "$ks" ]]; then
    ks="$out/debug.keystore"
    [[ -f "$ks" ]] || keytool -genkeypair -keystore "$ks" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname CN=Android
fi
apk="$out/OpenStation-SberPortal-2.0.12$suffix.apk"
"$BT/apksigner" sign --ks "$ks" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out "$apk" "$work/aligned.apk"
"$BT/apksigner" verify --verbose "$apk"
python3 - "$work" <<'PY'
import shutil,sys
shutil.rmtree(sys.argv[1])
PY
echo "$apk"
