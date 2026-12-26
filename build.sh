#!/data/data/com.termux/files/usr/bin/bash
# Builds a signed release APK of one app on-device with aapt2 + javac + d8 + apksigner:
#   APP=github|fdroid|play|mcp|watch|watch-play ./build.sh     (FLAVOR=... works too; github when neither is set)
# tools/editions.list says what goes into each app and where its APK goes (build/<app>/...). Only build/<app> is
# wiped, so the other apps' builds stay. The github build is also copied to build/buddy-release.apk.
#   BUDDY_DEBUG=1 APP=mcp ./build.sh        Buddy MCP for testing: debuggable, with "Try it" on its page. Never release it.
#   BUDDY_DEBUG=1 APP=watch ./build.sh      the watch app for testing: debuggable, with watch-app/src/debug. Nor this one.
#   APP=watch-play ./build.sh               the watch app as Google Play has it, as an APK to look at. Google Play takes the
#                                           .aab that the GitHub workflow makes.
set -euo pipefail
cd "$(dirname "$0")"

KEYSTORE=${KEYSTORE:-$HOME/.buddy-keys/release.jks}
APP=${APP:-${FLAVOR:-github}}
source tools/build-steps.sh
APK=$(editions apk "$APP")
OUT=build/$APP

# The on-phone engine goes only into the apps the list allows (github and Buddy Code). The optional Hexagon module goes
# only into the GitHub APK: it is built for the phone's DSP, not its CPU, and Play's checks may not accept it.
paths --all engine "$APP"
PATHS_ENGINE=("${PATHS[@]}")
if [[ -n ${BUDDY_ENGINE_DIR:-} ]] && (( ${#PATHS[@]} == 0 )); then
  echo "BUDDY_ENGINE_DIR: the $APP build carries no engine (tools/editions.list)" >&2
  exit 1
fi
if [[ -n ${BUDDY_DSP_DIR:-} && -z ${BUDDY_ENGINE_DIR:-} ]]; then
  echo "BUDDY_DSP_DIR requires BUDDY_ENGINE_DIR" >&2
  exit 1
fi
if [[ -n ${BUDDY_DSP_DIR:-} && $APP != github ]]; then
  echo "BUDDY_DSP_DIR: only the github build may carry the Hexagon module" >&2
  exit 1
fi

if [[ ${BUDDY_DEBUG:-} == 1 ]]; then can_debug "$APP" || exit 1; fi # (before the last build is wiped)

rm -rf "$OUT"
mkdir -p "$OUT/dex"

# proot and the other native libraries are built from source, not kept in git (a checkout that has them but not the
# newer speech helper builds just that); only for the apps that carry them
paths --all jnilibs "$APP"
JNI=("${PATHS[@]}")
LEAVE_OUT=$(leave_out "$APP")
if (( ${#JNI[@]} )); then
  LIBS=app/src/main/jniLibs/arm64-v8a # where native/build.sh writes
  if [[ ! -f $LIBS/libproot.so ]]; then bash native/build.sh
  elif [[ ! -f $LIBS/libbuddystt.so ]]; then bash native/build.sh stt; fi
  if [[ ! -f $LIBS/libbuddyopencl.so ]]; then bash native/build.sh clshim; fi
fi

echo "1/5 Compiling and linking resources and the manifest"
steps_resources "$APP" "$OUT"

echo "2/5 Compiling Java"
steps_java "$APP" "$OUT"

echo "3/5 Dexing"
MIN_SDK=$(min_sdk "$APP")
d8 --release --min-api "$MIN_SDK" --lib "$SDK_JAR" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "4/5 Packaging and aligning"
cp "$OUT/base.apk" "$OUT/unaligned.apk"
LEAVE_OUT=$LEAVE_OUT python3 - "$OUT/unaligned.apk" "$OUT/dex/classes.dex" "${JNI[@]}" <<'EOF'
import os, sys, zipfile
leave_out = set(os.environ["LEAVE_OUT"].split())
with zipfile.ZipFile(sys.argv[1], "a", zipfile.ZIP_DEFLATED) as z:
    z.write(sys.argv[2], "classes.dex")
    # native libraries (proot for the built-in Linux): lib/<abi>/lib*.so
    for jni in sys.argv[3:]:
        if os.path.isdir(jni):
            for abi in sorted(os.listdir(jni)):
                for name in sorted(os.listdir(os.path.join(jni, abi))):
                    if name not in leave_out:
                        z.write(os.path.join(jni, abi, name), "lib/%s/%s" % (abi, name))
EOF
# Local Qwen4 developer builds only. Leave jniLibs and normal packages untouched.
if [[ -n ${BUDDY_ENGINE_DIR:-} ]]; then
  engine_args=("$OUT/unaligned.apk" "$BUDDY_ENGINE_DIR" "${BUDDY_ENGINE_SRC:?Set BUDDY_ENGINE_SRC to the engine checkout}")
  if [[ -n ${BUDDY_DSP_DIR:-} ]]; then engine_args+=(--dsp "$BUDDY_DSP_DIR"); fi
  python3 tools/pack_buddy_engine.py "${engine_args[@]}"
fi
python3 tools/zipalign.py "$OUT/unaligned.apk" "$OUT/aligned.apk"

echo "5/5 Signing"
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
  --out "$APK" "$OUT/aligned.apk"
apksigner verify "$APK"
# where the github APK has always been, for the scripts and habits that pick it up there
if [[ $APP == github ]]; then
  cp "$APK" build/buddy-release.apk
  if [[ -f $APK.idsig ]]; then cp "$APK.idsig" build/buddy-release.apk.idsig; fi
fi

# Buddy Code's rules on the finished APK: nothing of the screen, adb or updater code, or of its permissions, may be in
# it, nor any of the full Buddy's strings or what its agents are told.
# Buddy MCP's: no permission to install or to use the internet, no native code, and nothing of the full Buddy.
# And the watch app's: no permission but its five, no native code, and no phone to try it with outside a debug build.
if [[ $APP == play || $APP == mcp || $APP == watch* ]]; then
  if ! python3 tools/guard.py "$APP" "$APK" --summary; then
    echo "$APK breaks the rules of its app (above): don't use it" >&2
    exit 1
  fi
fi
# The watch app also runs on Android 6, and neither javac nor d8 says a word about a call that isn't there.
if [[ $APP == watch* ]] && ! python3 tools/api_check.py "$APP" "$APK"; then
  echo "$APK would crash on an older watch (above): don't use it" >&2
  exit 1
fi

ls -l "$APK"
echo "Built $APK ($APP, $(editions id "$APP"), version $VERSION_NAME, code $(code_of "$APP"))"
# (a test build once went out without it, and nobody saw)
if [[ -z ${BUDDY_ENGINE_DIR:-} ]] && (( ${#PATHS_ENGINE[@]} > 0 )); then echo "NOTE: no Buddy Engine inside (tools/engine_from_repo.sh builds with it)"; fi
