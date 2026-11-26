#!/usr/bin/env bash
set -eu

ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLS="$ROOT/tools"
BUILD="$ROOT/build"
OUT="$ROOT/output"
ASSETS="$ROOT/app/src/main/assets"
JAVA="$ROOT/app/src/main/java"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
RES="$ROOT/app/src/main/res"

JYTHON_JAR="$TOOLS/jython-standalone.jar"
ANDROID_JAR_URL="https://raw.githubusercontent.com/Sable/android-platforms/master/android-34/android.jar"
JYTHON_JAR_URL="https://repo1.maven.org/maven2/org/python/jython-standalone/2.7.3/jython-standalone-2.7.3.jar"

mkdir -p "$TOOLS" "$BUILD/classes" "$BUILD/res" "$BUILD/dex_app" "$OUT" "$ASSETS"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -n "$SDK" ] && [ -d "$SDK/platforms" ] && [ -d "$SDK/build-tools" ]; then
    PLATFORM=$(find "$SDK/platforms" -mindepth 1 -maxdepth 1 -type d -name 'android-*' | sort -V | tail -1)
    BUILD_TOOLS=$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
    ANDROID_JAR="$PLATFORM/android.jar"
    AAPT2="$BUILD_TOOLS/aapt2"
    D8="$BUILD_TOOLS/d8"
    APKSIGNER="$BUILD_TOOLS/apksigner"
else
    ANDROID_JAR="$TOOLS/android.jar"
    AAPT2=aapt2
    D8=d8
    APKSIGNER=apksigner
fi

if [ ! -f "$ANDROID_JAR" ]; then
    curl -fsSL --max-time 300 -o "$ANDROID_JAR" "$ANDROID_JAR_URL"
fi
if [ ! -f "$JYTHON_JAR" ]; then
    curl -fsSL --max-time 600 -o "$JYTHON_JAR" "$JYTHON_JAR_URL"
fi

cp "$ROOT/file.py" "$ASSETS/file.py"
rm -rf "$ASSETS/Lib"
mkdir -p "$ASSETS/Lib"
unzip -qq -o "$JYTHON_JAR" 'Lib/*' -d "$ASSETS"
rm -f "$ASSETS/Lib/.ready"

"$AAPT2" compile --dir "$RES" -o "$BUILD/res/resources.zip"

"$AAPT2" link \
    -o "$BUILD/unsigned.apk" \
    -I "$ANDROID_JAR" \
    --manifest "$MANIFEST" \
    -R "$BUILD/res/resources.zip" \
    --min-sdk-version 26 \
    --target-sdk-version 34 \
    --version-code 1 \
    --version-name 1.0 \
    --auto-add-overlay

javac -source 8 -target 8 -nowarn \
    -cp "$ANDROID_JAR:$JYTHON_JAR" \
    -d "$BUILD/classes" \
    $(find "$JAVA" -name '*.class' -prune -o -name '*.java' -print)

rm -rf "$BUILD/dex_app"
mkdir -p "$BUILD/dex_app"
"$D8" --lib "$ANDROID_JAR" --classpath "$JYTHON_JAR" --min-api 26 \
    --output "$BUILD/dex_app" \
    $(find "$BUILD/classes" -name '*.class' -print)

if [ ! -f "$TOOLS/jython-classes1.dex" ]; then
    rm -rf "$TOOLS/jython_dex"
    mkdir -p "$TOOLS/jython_dex"
    "$D8" --lib "$ANDROID_JAR" --min-api 26 --output "$TOOLS/jython_dex" "$JYTHON_JAR"
    index=1
    for dex in "$TOOLS"/jython_dex/*.dex; do
        mv "$dex" "$TOOLS/jython-classes$index.dex"
        index=$((index + 1))
    done
fi

python3 - "$BUILD/unsigned.apk" "$BUILD/dex_app" "$TOOLS" "$ASSETS" "$BUILD/packed.apk" <<'PY'
import os
import shutil
import sys
import zipfile

unsigned, app_dex, tools, assets, output = sys.argv[1:]
shutil.copyfile(unsigned, output)
with zipfile.ZipFile(output, "a", zipfile.ZIP_DEFLATED) as zf:
    dex_names = ["classes.dex"]
    for name in sorted(os.listdir(app_dex)):
        if name.endswith(".dex"):
            zf.write(os.path.join(app_dex, name), dex_names[0])
            dex_names.pop(0)
    index = 2
    for name in sorted(os.listdir(tools)):
        if name.startswith("jython-classes") and name.endswith(".dex"):
            zf.write(os.path.join(tools, name), "classes%d.dex" % index)
            index += 1
    for base, dirs, files in os.walk(assets):
        for name in files:
            path = os.path.join(base, name)
            arc = "assets/" + os.path.relpath(path, assets)
            zf.write(path, arc)
PY

if [ ! -f "$TOOLS/debug.jks" ]; then
    keytool -genkeypair \
        -keystore "$TOOLS/debug.jks" \
        -storepass android -keypass android \
        -alias debug -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=PyKeepAlive, OU=Dev, O=Dev, L=NA, ST=NA, C=US" >/dev/null 2>&1
fi

"$APKSIGNER" sign \
    --ks "$TOOLS/debug.jks" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --out "$OUT/PyKeepAlive.apk" \
    "$BUILD/packed.apk"

"$APKSIGNER" verify --verbose "$OUT/PyKeepAlive.apk"
ls -lh "$OUT/PyKeepAlive.apk"
