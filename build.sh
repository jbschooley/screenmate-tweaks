#!/bin/sh
# Builds screenmate-tweaks.apk with the plain SDK tools (no Gradle). Output: ./screenmate-tweaks.apk
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-35/android.jar

rm -rf build && mkdir -p build/classes build/dex
# stubs/ holds hidden framework interfaces: compiled against, never packaged (-implicit:none).
javac --release 17 -Xlint:-options -cp "$AJ" -sourcepath stubs -implicit:none -d build/classes $(find src -name '*.java')
"$BT/d8" --min-api 34 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk --manifest AndroidManifest.xml -I "$AJ" build/res.zip \
  --min-sdk-version 34 --target-sdk-version 34 --version-code 1 --version-name 1.0
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias bdfswitch -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=bdfswitch" >/dev/null
"$BT/apksigner" sign --ks debug.keystore --ks-pass pass:android --ks-key-alias bdfswitch \
  --out screenmate-tweaks.apk build/aligned.apk
"$BT/apksigner" verify screenmate-tweaks.apk && echo "built $(pwd)/screenmate-tweaks.apk"
