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
# Canonicalize both paths (resolves .. and symlinks even if the keystore does not exist yet).
# Require realpath: without successful canonicalization the containment check below could be
# fooled by ".." segments or a symlinked $HOME, so refuse to sign rather than check the raw path.
if ! command -v realpath >/dev/null 2>&1; then
  echo "ERROR: realpath is required to validate KEYSTORE" >&2; exit 1
fi
if ! KEYSTORE="$(realpath -m "$KEYSTORE")"; then
  echo "ERROR: could not canonicalize KEYSTORE: $KEYSTORE" >&2; exit 1
fi
# Trust boundary: keystore must reside under $HOME/.buddy-keys to avoid signing
# with an attacker-controlled keystore from an arbitrary location. KEYS_DIR is canonicalized
# the same way, so a symlinked $HOME does not reject the default keystore.
if ! KEYS_DIR="$(realpath -m "$HOME/.buddy-keys")"; then
  echo "ERROR: could not canonicalize keystore directory under $HOME" >&2; exit 1
fi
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

echo "Building native libraries"
# proot and the other native libraries are built from source, not kept in git (a checkout that has them but not the
# newer speech helper builds just that)
if [[ ! -f $SRC/jniLibs/arm64-v8a/libproot.so ]]; then bash native/build.sh
elif [[ ! -f $SRC/jniLibs/arm64-v8a/libbuddystt.so ]]; then bash native/build.sh stt; fi
if [[ ! -f $SRC/jniLibs/arm64-v8a/libbuddyopencl.so ]]; then bash native/build.sh clshim; fi

# Build the APK with the on-device tools (aapt2 + javac + d8 + apksigner), as documented for Termux:
# Gradle/AGP would need a desktop Android SDK (platforms + build-tools) at a discoverable ANDROID_HOME,
# and the SDK's host binaries (aapt2, zipalign) are glibc programs that do not run in Termux.
echo "Building APK on-device with aapt2 + javac + d8 + apksigner"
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
echo "1/6 Compiling resources"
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
# Local Qwen4 developer builds only. Leave jniLibs and normal packages untouched.
if [[ -n ${BUDDY_ENGINE_DIR:-} ]]; then
  engine_args=("$OUT/unaligned.apk" "$BUDDY_ENGINE_DIR" "${BUDDY_ENGINE_SRC:?Set BUDDY_ENGINE_SRC to the engine checkout}")
  if [[ -n ${BUDDY_DSP_DIR:-} ]]; then engine_args+=(--dsp "$BUDDY_DSP_DIR"); fi
  python3 tools/pack_buddy_engine.py "${engine_args[@]}"
elif [[ -n ${BUDDY_DSP_DIR:-} ]]; then
  echo "BUDDY_DSP_DIR requires BUDDY_ENGINE_DIR" >&2
  exit 1
fi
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
