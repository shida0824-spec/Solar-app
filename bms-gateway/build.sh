#!/bin/bash
set -e
export JAVA_HOME=$HOME/workspace/jdk17
export PATH=$JAVA_HOME/bin:$PATH
SDK=$HOME/workspace/android-sdk
BT=$SDK/build-tools/34.0.0
AJ=$SDK/platforms/android-34/android.jar
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes build/gen build/dex
# compile resources (manifest only, no res ids needed)
$BT/aapt2 compile --dir app/src/main/res -o build/res.zip 2>/dev/null || true
$BT/aapt2 link -o build/base.apk -I $AJ --manifest app/src/main/AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0 \
  build/res.zip 2>/dev/null || \
$BT/aapt2 link -o build/base.apk -I $AJ --manifest app/src/main/AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 1 --version-name 1.0
find app/src/main/java -name '*.java' > build/sources.txt
$JAVA_HOME/bin/javac -encoding UTF-8 -source 8 -target 8 -cp $AJ -d build/classes @build/sources.txt
$BT/d8 --lib $AJ --min-api 26 --output build/dex build/classes/com/shida/bmsgateway/*.class
cd build && cp base.apk unsigned.apk && zip -q unsigned.apk dex/classes.dex && cd ..
$BT/zipalign -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f debug.keystore ]; then
  $JAVA_HOME/bin/keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
$BT/apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out bms-gateway.apk build/aligned.apk
$BT/apksigner verify bms-gateway.apk && echo "APK OK: $(ls -lh bms-gateway.apk | awk '{print $5}')"
