#!/usr/bin/env bash
# The Buddy Engine for the Gradle build of the GitHub APK (.github/workflows/build.yml): its source at the commit in
# tools/ENGINE_COMMIT, built with the NDK and put where only the "github" flavor takes it (app/src/github, not in git).
# F-Droid's APK comes without it, and with it Qwen4. On the phone, tools/engine_from_repo.sh does the same for build.sh.
#   ANDROID_NDK_HOME    the NDK
#   BUDDY_ENGINE_REPO   the repo (default github.com/ghorbelhamdi/buddy-engine)
set -euo pipefail
cd "$(dirname "$0")/.."
commit=$(tr -d ' \n' < tools/ENGINE_COMMIT)
[[ $commit =~ ^[0-9a-f]{40}$ ]] || { echo "tools/ENGINE_COMMIT: not a full commit id" >&2; exit 1; }
repo=${BUDDY_ENGINE_REPO:-https://github.com/ghorbelhamdi/buddy-engine.git}
bin=$(echo "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"/toolchains/llvm/prebuilt/*/bin)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
git init -q "$work/src"
git -C "$work/src" fetch -q --depth 1 "$repo" "$commit"
git -C "$work/src" checkout -q FETCH_HEAD
(cd "$work/src" && CXX="$bin/aarch64-linux-android26-clang++" SERVER=1 VULKAN=1 DOTPROD=1 ./build.sh 2> build.log) \
  || { grep -A5 "error" "$work/src/build.log" | head -60 >&2; exit 1; }

# laid out as tools/pack_buddy_engine.py expects it, which checks everything and says what goes in the APK
pkg=$work/pkg
mkdir -p "$pkg/lib" "$pkg/licenses"
cp "$work/src/build/buddy-engine" "$pkg/buddy-engine"
"$bin/llvm-strip" "$pkg/buddy-engine"
cp "$bin/../sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$pkg/lib/"
"$bin/llvm-strip" "$pkg/lib/libc++_shared.so"
cp tools/engine-licenses/LICENSE-libcxx-LLVM.TXT "$pkg/licenses/"
echo "libc++_shared.so from the Android NDK: Apache-2.0 WITH LLVM-exception (see LICENSE-libcxx-LLVM.TXT)." > "$pkg/licenses/libc++-termux-copyright"
(cd "$pkg" && sha256sum buddy-engine lib/libc++_shared.so > SHA256SUMS)
python3 - "$pkg" "$work/src" <<'PY'
import sys
from pathlib import Path
sys.path.insert(0, 'tools')
sys.dont_write_bytecode = True
from pack_buddy_engine import payload
for name, data in payload(Path(sys.argv[1]), Path(sys.argv[2])).items():
    out = Path('app/src/github') / (name.replace('lib/', 'jniLibs/', 1) if name.startswith('lib/') else name)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(data)
    print(out, len(data))
PY
