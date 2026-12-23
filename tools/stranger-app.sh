#!/data/data/com.termux/files/usr/bin/bash
# Builds a test app that tries to use Buddy MCP's service as an app it doesn't know, and lists what it got: nothing.
#   tools/stranger-app.sh [package]     app.buddy.stranger by default; the APK is build/stranger/<package>.apk
# With app.buddy.code it takes Buddy Code's name with another certificate, which must not help it either; Android
# installs that only where the real Buddy Code isn't. It is signed with a throwaway key made here on the first run, never
# with Buddy's. It is for testing on a phone and never part of an app or a release.
set -euo pipefail
cd "$(dirname "$0")/.."
source tools/build-steps.sh

ID=${1:-app.buddy.stranger}
if [[ $# -gt 1 || ! $ID =~ ^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$ ]]; then
  echo "usage: tools/stranger-app.sh [package]" >&2
  exit 2
fi
DIR=build/stranger
KEY=$DIR/throwaway.jks
PASS=throwaway # (it protects nothing)
WORK=$(mktemp -d "${TMPDIR:-/tmp}/stranger.XXXXXX")
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$DIR" "$WORK/classes" "$WORK/dex"

if [[ ! -f $KEY ]]; then
  keytool -genkeypair -keystore "$KEY" -alias stranger -keyalg RSA -keysize 2048 -validity 3650 \
    -storepass "$PASS" -keypass "$PASS" -dname "CN=Throwaway key of a test app" 2>/dev/null
fi

python3 tools/manifest.py --namespace "$NAMESPACE" --app-id "$ID" -o "$WORK/AndroidManifest.xml" tools/stranger/AndroidManifest.xml
# for Android 13: from 14 on a foreground service has to name a purpose Android knows, and a flood has none
aapt2 link -I "$SDK_JAR" --manifest "$WORK/AndroidManifest.xml" --min-sdk-version 30 --target-sdk-version 33 \
  --version-code 1 --version-name 1 -o "$WORK/app.apk"
# with the code Buddy Code says HELLO with, so that its message is the real one
javac --release 8 -classpath "$SDK_JAR" -Xlint:-options -encoding UTF-8 -implicit:class \
  -sourcepath app/src/pair/java:app/src/main/java -d "$WORK/classes" tools/stranger/StrangerActivity.java
d8 --release --min-api 30 --lib "$SDK_JAR" --output "$WORK/dex" $(find "$WORK/classes" -name '*.class')
python3 - "$WORK/app.apk" "$WORK/dex/classes.dex" <<'EOF'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
EOF
python3 tools/zipalign.py "$WORK/app.apk" "$WORK/aligned.apk"
apksigner sign --ks "$KEY" --ks-key-alias stranger --ks-pass "pass:$PASS" --v4-signing-enabled false \
  --out "$DIR/$ID.apk" "$WORK/aligned.apk"
apksigner verify "$DIR/$ID.apk"
ls -l "$DIR/$ID.apk"
