#!/usr/bin/env bash
set -euo pipefail
dir="$(cd "$(dirname "$0")" && pwd)"
out="$1"
mkdir -p "$out/classes" "$out/dex"
bt="$ANDROID_HOME/build-tools/36.0.0"
jar="$ANDROID_HOME/platforms/android-36/android.jar"
javac --release 8 -cp "$jar" -d "$out/classes" "$dir/FixtureReceiver.java"
"$bt/d8" --min-api 26 --lib "$jar" --output "$out/dex" $(find "$out/classes" -name '*.class')
"$bt/aapt2" link -I "$jar" --manifest "$dir/AndroidManifest.xml" -o "$out/fixture-unsigned.apk"
(cd "$out/dex" && zip -q ../fixture-unsigned.apk classes.dex)
"$bt/zipalign" -f 4 "$out/fixture-unsigned.apk" "$out/fixture-aligned.apk"
keytool -genkeypair -keystore "$out/fixture.p12" -storetype PKCS12 -storepass disposable -keypass disposable -alias fixture -keyalg RSA -keysize 2048 -validity 1 -dname "CN=Disposable emulator fixture" >/dev/null 2>&1
"$bt/apksigner" sign --ks "$out/fixture.p12" --ks-pass pass:disposable --out "$out/fixture.apk" "$out/fixture-aligned.apk"
