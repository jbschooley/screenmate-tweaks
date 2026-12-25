#!/bin/sh
# Builds screenmate-tweaks.apk with the plain SDK tools (no Gradle). Output: ./screenmate-tweaks.apk
# Signing: KEYSTORE, KEYSTORE_PASS and KEY_ALIAS pick a release key (PKCS12, one password); without them
# it signs with debug.keystore, created on first use. The version comes from git: the tag (or commit) names
# it, and the commit count numbers it, so each later commit can be installed over an earlier build.
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}
BT=$SDK/build-tools/35.0.0
AJ=$SDK/platforms/android-35/android.jar

VERSION_CODE=$(git rev-list --count HEAD 2>/dev/null || echo 1)
VERSION_NAME=$(git describe --tags --always --dirty 2>/dev/null || echo dev)
VERSION_NAME=${VERSION_NAME#v}

rm -rf build && mkdir -p build/classes build/dex build/gen
# Resources first: linking them generates R.java, which the code compiles against.
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk --manifest AndroidManifest.xml -I "$AJ" build/res.zip --java build/gen \
  --min-sdk-version 34 --target-sdk-version 34 --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"
# stubs/ holds hidden framework interfaces: compiled against, never packaged (-implicit:none).
javac --release 17 -Xlint:-options -cp "$AJ" -sourcepath stubs -implicit:none -d build/classes \
  $(find src build/gen -name '*.java')
"$BT/d8" --min-api 34 --lib "$AJ" --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
if [ -z "$KEYSTORE" ]; then
  KEYSTORE=debug.keystore KEYSTORE_PASS=android KEY_ALIAS=bdfswitch
  [ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias bdfswitch -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=bdfswitch" >/dev/null
fi
export KEYSTORE_PASS # read by apksigner from the environment, so it stays out of the process list
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:KEYSTORE_PASS --ks-key-alias "$KEY_ALIAS" \
  --out screenmate-tweaks.apk build/aligned.apk
"$BT/apksigner" verify screenmate-tweaks.apk && echo "built $(pwd)/screenmate-tweaks.apk ($VERSION_NAME, code $VERSION_CODE)"
