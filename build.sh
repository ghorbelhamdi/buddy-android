#!/data/data/com.termux/files/usr/bin/bash
# Builds a signed release APK on-device with aapt2 + javac + d8 + apksigner.
# Output: build/buddy-release.apk
set -euo pipefail
cd "$(dirname "$0")"

SDK_JAR=${SDK_JAR:-$HOME/android-sdk/android-36/android.jar}
# Resolve KEYSTORE to absolute path so apksigner paths always work regardless of CWD
KEYSTORE=${KEYSTORE:-$HOME/.buddy-keys/release.jks}
if [[ "$KEYSTORE" != /* ]]; then
  KEYSTORE="$(pwd)/$KEYSTORE"
fi
# Canonicalize (best-effort; resolves .. and symlinks even if path doesn't yet exist)
if command -v realpath >/dev/null 2>&1; then
  KEYSTORE="$(realpath -m "$KEYSTORE" 2>/dev/null || true)"
fi
# Trust boundary: keystore must reside under $HOME/.buddy-keys to avoid signing
# with an attacker-controlled keystore from an arbitrary location.
KEYS_DIR="$HOME/.buddy-keys"
case "$KEYSTORE" in
  "$KEYS_DIR"|"$KEYS_DIR"/*) ;;
  *) echo "ERROR: KEYSTORE must reside under $KEYS_DIR (refusing: $KEYSTORE)" >&2; exit 1 ;;
esac
PACKAGE=app.buddy.assistant
INFO=app/src/main/java/app/buddy/assistant/BuildInfo.java
VERSION_NAME=$(sed -n 's/.*VERSION = "\(.*\)";/\1/p' "$INFO")
VERSION_CODE=$(sed -n 's/.*VERSION_CODE = \([0-9]*\);/\1/p' "$INFO")
SRC=app/src/main
FLAVOR=${FLAVOR:-github} # github or fdroid (see app/build.gradle.kts)
OUT=build

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "1/2 Building native libraries"
# proot and the other native libraries are built from source, not kept in git (a checkout that has them but not the
# newer speech helper builds just that)
if [[ ! -f $SRC/jniLibs/arm64-v8a/libproot.so ]]; then bash native/build.sh
elif [[ ! -f $SRC/jniLibs/arm64-v8a/libbuddystt.so ]]; then bash native/build.sh stt; fi
if [[ ! -f $SRC/jniLibs/arm64-v8a/libbuddyopencl.so ]]; then bash native/build.sh clshim; fi

echo "2/2 Building APK via Gradle (includes core-library desugaring for API 24-25)"
# Create parent directory of KEYSTORE path before key generation.
KEYSTORE_PARENT="$(dirname "$KEYSTORE")"
mkdir -p "$KEYSTORE_PARENT"
chmod 700 "$KEYSTORE_PARENT"
if [ ! -f "$KEYSTORE" ]; then
  echo "Creating release keystore at $KEYSTORE (keep it safe; updates need the same key)"
  PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  KEYSTORE_PASS_FILE="$(dirname "$KEYSTORE")/password"
  printf '%s' "$PASS" > "$KEYSTORE_PASS_FILE"
  chmod 600 "$KEYSTORE_PASS_FILE"
  keytool -genkeypair -keystore "$KEYSTORE" -alias buddy -keyalg RSA -keysize 4096 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=Buddy, O=Personal" >/dev/null 2>&1
fi
# Pass local signing credentials to Gradle so assembleRelease signs the APK directly.
export BUDDY_KEYSTORE="$KEYSTORE"
export BUDDY_KEY_ALIAS=buddy
KEYSTORE_PASS_FILE="$(dirname "$KEYSTORE")/password"
if [ -f "$KEYSTORE_PASS_FILE" ]; then
  PASS="$(cat "$KEYSTORE_PASS_FILE")"
  export BUDDY_KEYSTORE_PASSWORD="$PASS"
  export BUDDY_KEY_PASSWORD="$PASS"
fi
./gradlew --no-daemon "assemble${FLAVOR^}Release"
mkdir -p "$OUT"
cp "app/build/outputs/apk/$FLAVOR/release/"*.apk "$OUT/buddy-release.apk"

# If Gradle did not sign the APK, sign it with the local keystore before exiting.
if ! apksigner verify "$OUT/buddy-release.apk" >/dev/null 2>&1; then
  if [ -f "$KEYSTORE" ]; then
    apksigner sign --ks "$KEYSTORE" --ks-key-alias buddy \
      --ks-pass "file:$KEYSTORE_PASS_FILE" \
      --out "$OUT/buddy-release-signed.apk" "$OUT/buddy-release.apk"
    mv "$OUT/buddy-release-signed.apk" "$OUT/buddy-release.apk"
  fi
fi
apksigner verify "$OUT/buddy-release.apk"

ls -l "$OUT/buddy-release.apk"
echo "Built $OUT/buddy-release.apk (version $VERSION_NAME, code $VERSION_CODE)"
exit 0
aapt2 compile --dir "$SRC/res" -o "$OUT/res.zip"

echo "2/6 Linking resources and manifest"
# The manifest has no package attribute (Gradle uses `namespace`), so add it for aapt2.
sed "s|<manifest |<manifest package=\"$PACKAGE\" |" "$SRC/AndroidManifest.xml" > "$OUT/AndroidManifest.xml"
aapt2 link -I "$SDK_JAR" --manifest "$OUT/AndroidManifest.xml" \
  --min-sdk-version 24 --target-sdk-version 36 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  -A "$SRC/assets" --java "$OUT/gen" -o "$OUT/base.apk" "$OUT/res.zip"

echo "3/6 Compiling Java"
javac --release 8 -classpath "$SDK_JAR" -Xlint:-options -encoding UTF-8 \
  -d "$OUT/classes" $(find "$SRC/java" "app/src/$FLAVOR/java" third_party/jlatexmath/java "$OUT/gen" -name '*.java')

echo "4/6 Dexing"
d8 --release --min-api 24 --lib "$SDK_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "5/6 Packaging and aligning"
cp "$OUT/base.apk" "$OUT/unaligned.apk"
python3 - "$OUT/unaligned.apk" "$OUT/dex/classes.dex" "$SRC/jniLibs" <<'EOF'
import os, sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
    # native libraries (proot for the built-in Linux): lib/<abi>/lib*.so
    jni = sys.argv[3]
    if os.path.isdir(jni):
        for abi in sorted(os.listdir(jni)):
            for name in sorted(os.listdir(os.path.join(jni, abi))):
                z.write(os.path.join(jni, abi, name), "lib/%s/%s" % (abi, name))
EOF
python3 tools/zipalign.py "$OUT/unaligned.apk" "$OUT/aligned.apk"

echo "6/6 Signing"
if [ ! -f "$KEYSTORE" ]; then
  echo "Creating release keystore at $KEYSTORE (keep it safe; updates need the same key)"
  mkdir -p "$(dirname "$KEYSTORE")"
  chmod 700 "$(dirname "$KEYSTORE")"
  PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  printf '%s' "$PASS" > "$(dirname "$KEYSTORE")/password"
  chmod 600 "$(dirname "$KEYSTORE")/password"
  keytool -genkeypair -keystore "$KEYSTORE" -alias buddy -keyalg RSA -keysize 4096 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=Buddy, O=Personal" >/dev/null 2>&1
fi
apksigner sign --ks "$KEYSTORE" --ks-key-alias buddy \
  --ks-pass "file:$(dirname "$KEYSTORE")/password" \
  --out "$OUT/buddy-release.apk" "$OUT/aligned.apk"
apksigner verify "$OUT/buddy-release.apk"

ls -l "$OUT/buddy-release.apk"
echo "Built $OUT/buddy-release.apk (version $VERSION_NAME, code $VERSION_CODE)"
