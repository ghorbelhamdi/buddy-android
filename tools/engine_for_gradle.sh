#!/usr/bin/env bash
# The Buddy Engine for the Gradle build (.github/workflows/build.yml): its source at the commit in tools/ENGINE_COMMIT,
# built with the NDK and put in the engine folder of tools/editions.list (app/src/engine, not in git), which only the
# apps listed there take: the GitHub APK and Buddy Code. F-Droid's APK and Buddy MCP come without it, and with it
# Qwen4. On the phone, tools/engine_from_repo.sh does the same for build.sh.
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
# the engine's build.sh takes one command as its compiler, so a small script adds what native/build.sh gives the other
# libraries: segments laid out for phones with 16 KB memory pages, where this NDK's own default is 4 KB
cat > "$work/cxx" <<EOF
#!/bin/sh
exec "$bin/aarch64-linux-android26-clang++" -Wl,-z,max-page-size=16384 "\$@"
EOF
chmod +x "$work/cxx"
(cd "$work/src" && CXX="$work/cxx" SERVER=1 VULKAN=1 DOTPROD=1 ./build.sh 2> build.log) \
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
# every engine folder the list names (one today), each with a jniLibs and an assets folder as Gradle reads them
folders=$(for app in $(python3 tools/editions.py apps); do python3 tools/editions.py paths --all engine "$app"; done \
  | sort -u)
[[ -n $folders ]] || { echo "tools/editions.list names no engine folder" >&2; exit 1; }
python3 - "$pkg" "$work/src" $folders <<'PY'
import sys
from pathlib import Path
sys.path.insert(0, 'tools')
sys.dont_write_bytecode = True
from guard import PAGE_16K, elf_info
from pack_buddy_engine import payload
entries = payload(Path(sys.argv[1]), Path(sys.argv[2]))
# the guard's own rule for Buddy Code's libraries, asked here so a wrong build stops before the apps are built with it
for name, data in entries.items():
    if name.endswith('.so'):
        aligns = elf_info(data)[1]
        if not aligns or min(aligns) < PAGE_16K:
            sys.exit('%s: its segments are aligned to %s, and phones with 16 KB pages need 0x4000 or more' % (
                name, ', '.join('0x%x' % a for a in aligns) or 'nothing'))
for folder in sys.argv[3:]:
    for name, data in entries.items():
        out = Path(folder) / (name.replace('lib/', 'jniLibs/', 1) if name.startswith('lib/') else name)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(data)
        print(out, len(data))
PY
