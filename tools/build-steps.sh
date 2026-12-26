# The resource, manifest and Java steps of the phone build, shared by build.sh and tools/check.sh so a check compiles
# exactly what a build would. Sourced from the checkout's root; what goes into each app comes from tools/editions.list.

SDK_JAR=${SDK_JAR:-$HOME/android-sdk/android-36/android.jar}
NAMESPACE=app.buddy.assistant # the Java package of every app, so R stays app.buddy.assistant.R
TARGET_SDK=36
INFO=app/src/main/java/app/buddy/assistant/BuildInfo.java
VERSION_NAME=$(sed -n 's/.*VERSION = "\(.*\)";/\1/p' "$INFO")
VERSION_CODE=$(sed -n 's/.*VERSION_CODE = \([0-9]*\);/\1/p' "$INFO")

# editions <args>: tools/editions.py's answer, failing the build when the list or the app is wrong
editions() {
  python3 tools/editions.py "$@"
}

# paths [--all] <kind> <app>: fills PATHS with the paths of that kind for the app
paths() {
  local out
  out=$(editions paths "$@") || return 1
  PATHS=()
  if [[ -n $out ]]; then mapfile -t PATHS <<<"$out"; fi
}

# min_sdk <app>: the oldest API level the app runs on, for aapt2 and d8 (the list's number, which Gradle takes too)
min_sdk() {
  editions min-sdk "$1"
}

# code_of <app>: its version code, which Gradle makes in the same way
code_of() {
  local add
  add=$(editions code-add "$1") || return 1
  echo $((VERSION_CODE + add))
}

# can_debug <app>: may BUDDY_DEBUG=1 build it? Only the apps that have something of their own for testing.
can_debug() {
  if [[ $1 != mcp && $1 != watch && $1 != watch-play ]]; then
    echo "BUDDY_DEBUG: only the mcp, watch and watch-play builds can be made debuggable" >&2
    return 1
  fi
}

# leave_out <app>: the names of the native libraries that stay out of the app, separated by spaces, or nothing. Buddy
# Code runs no downloaded native models while play's Edition.DOWNLOADED_NATIVE is false (a missing field counts as
# false), so the libraries only those models use stay out of it, as in the Gradle build (app/build.gradle.kts).
leave_out() {
  local edition=app/src/play/java/app/buddy/assistant/Edition.java
  if [[ $1 == play ]] && ! grep -qE 'DOWNLOADED_NATIVE[[:space:]]*=[[:space:]]*true' "$edition"; then
    echo "libbuddystt.so libbuddyopencl.so"
  fi
}

# steps_resources <app> <out>: compiles every res folder, builds the manifest, stages the picked assets and links
# them into <out>/base.apk, with R.java in <out>/gen
steps_resources() {
  local app=$1 out=$2 id i min code
  id=$(editions id "$app") || return 1
  min=$(min_sdk "$app") || return 1
  code=$(code_of "$app") || return 1
  mkdir -p "$out/res" "$out/gen"

  local base=() overlay=()
  paths res "$app" || return 1
  for i in "${!PATHS[@]}"; do
    aapt2 compile --dir "${PATHS[$i]}" -o "$out/res/base-$i.zip" || return 1
    base+=("$out/res/base-$i.zip")
  done
  paths res-overlay "$app" || return 1
  for i in "${!PATHS[@]}"; do
    aapt2 compile --dir "${PATHS[$i]}" -o "$out/res/overlay-$i.zip" || return 1
    overlay+=(-R "$out/res/overlay-$i.zip")
  done
  # an overlay may also add resources the base doesn't have
  if (( ${#overlay[@]} )); then overlay+=(--auto-add-overlay); fi

  local manifests=()
  paths manifest "$app" || return 1
  manifests+=("${PATHS[@]}")
  paths manifest-add "$app" || return 1
  manifests+=("${PATHS[@]}")
  python3 tools/manifest.py --namespace "$NAMESPACE" --app-id "$id" -o "$out/AndroidManifest.xml" \
    "${manifests[@]}" || return 1

  # the first -A folder wins on a duplicate name; the picked files come first
  local assets=() picked
  picked=$(editions stage "$app" "$out/assets-pick") || return 1
  if [[ -n $picked ]]; then assets+=(-A "$picked"); fi
  paths assets "$app" || return 1
  for i in "${PATHS[@]}"; do assets+=(-A "$i"); done

  # BUDDY_DEBUG=1: an APK for testing, which Android lets a debugger into and which has Buddy MCP's "Try it", or the
  # watch app's phone to try it with
  local debug=()
  if [[ ${BUDDY_DEBUG:-} == 1 ]]; then
    can_debug "$app" || return 1
    debug=(--debug-mode)
  fi

  # --custom-package keeps R in the Java package when the application id differs; never
  # --rename-manifest-package, which leaves an activity-alias's targetActivity relative
  aapt2 link "${debug[@]}" -I "$SDK_JAR" --manifest "$out/AndroidManifest.xml" --custom-package "$NAMESPACE" \
    --min-sdk-version "$min" --target-sdk-version "$TARGET_SDK" \
    --version-code "$code" --version-name "$VERSION_NAME" \
    "${overlay[@]}" "${assets[@]}" --java "$out/gen" -o "$out/base.apk" "${base[@]}"
}

# steps_java <app> <out>: compiles the app's Java folders and <out>/gen into <out>/classes; with BUDDY_DEBUG=1 also the
# folders that only a build for testing has
steps_java() {
  local app=$1 out=$2 folders
  paths java "$app" || return 1
  folders=("${PATHS[@]}")
  if [[ ${BUDDY_DEBUG:-} == 1 ]]; then
    paths java-debug "$app" || return 1
    folders+=("${PATHS[@]}")
  fi
  mkdir -p "$out/classes"
  find "${folders[@]}" "$out/gen" -name '*.java' | LC_ALL=C sort >"$out/sources.txt"
  javac --release 8 -classpath "$SDK_JAR" -Xlint:-options -encoding UTF-8 -d "$out/classes" @"$out/sources.txt"
}
