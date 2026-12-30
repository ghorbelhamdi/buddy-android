#!/data/data/com.termux/files/usr/bin/bash
# Builds Buddy with the Buddy Engine taken from its repo at the commit pinned in tools/ENGINE_COMMIT: a clean clone
# (never a working copy with changes), built on this phone in Termux and packaged as BUDDY_ENGINE.md describes, then
# the normal ./build.sh with BUDDY_ENGINE_DIR / BUDDY_ENGINE_SRC set. Extra arguments go to ./build.sh.
#   BUDDY_ENGINE_REPO   the repo (default github.com/ghorbelhamdi/buddy-engine)
#   BUDDY_ENGINE_CACHE  where the clone and packages are kept (default ~/.cache/buddy-engine)
set -euo pipefail
cd "$(dirname "$0")/.."
commit=$(tr -d ' \n' < tools/ENGINE_COMMIT)
[[ $commit =~ ^[0-9a-f]{7,40}$ ]] || { echo "tools/ENGINE_COMMIT: not a commit id" >&2; exit 1; }
repo=${BUDDY_ENGINE_REPO:-https://github.com/ghorbelhamdi/buddy-engine.git}
cache=${BUDDY_ENGINE_CACHE:-$HOME/.cache/buddy-engine}
src=$cache/src
mkdir -p "$cache"
[[ -d $src/.git ]] || git clone -q "$repo" "$src"
git -C "$src" fetch -q origin
git -C "$src" -c advice.detachedHead=false checkout -q --force "$commit"
git -C "$src" clean -qfdx
full=$(git -C "$src" rev-parse HEAD)
# The pinned engine must hold everything the last release's had: a pin moved to a branch that began earlier would take
# fixes away again. (Only where that release's tag and commit are known: a shallow clone has neither.)
last=$(git describe --tags --abbrev=0 --match 'v[0-9]*' 2>/dev/null || true)
released=$( [[ -n $last ]] && git show "$last:tools/ENGINE_COMMIT" 2>/dev/null | tr -d ' \n' || true)
if [[ $released =~ ^[0-9a-f]{40}$ ]] && git -C "$src" cat-file -e "$released^{commit}" 2>/dev/null \
    && ! git -C "$src" merge-base --is-ancestor "$released" "$full"; then
  echo "tools/ENGINE_COMMIT: $full doesn't contain $released, the engine of $last" >&2; exit 1
fi
pkg=$cache/android-${full:0:12}
if [[ ! -f $pkg/SHA256SUMS ]]; then
  echo "Building the engine at ${full:0:12}"
  (cd "$src" && SERVER=1 VULKAN=1 DOTPROD=1 CXX=clang++ ./build.sh)
  rm -rf "$pkg.tmp" && mkdir -p "$pkg.tmp/lib" "$pkg.tmp/licenses"
  cp "$src/build/buddy-engine" "$pkg.tmp/buddy-engine"
  patchelf --remove-rpath "$pkg.tmp/buddy-engine"       # (Termux's RUNPATH: the app loads lib/ from its own folder)
  cp "$PREFIX/lib/libc++_shared.so" "$pkg.tmp/lib/"
  cp "$PREFIX/share/doc/libc++/copyright" "$pkg.tmp/licenses/libc++-termux-copyright"
  cp tools/engine-licenses/LICENSE-libcxx-LLVM.TXT "$pkg.tmp/licenses/"
  readelf -d "$pkg.tmp/buddy-engine" | grep NEEDED > "$pkg.tmp/DEPENDENCIES.txt"
  echo "Android engine from buddy-engine $full, built in Termux (CXX=clang++ SERVER=1 DOTPROD=1 VULKAN=1 ./build.sh), RUNPATH removed. Needs lib/libc++_shared.so (Termux libc++, Apache-2.0 WITH LLVM-exception)." > "$pkg.tmp/README.txt"
  (cd "$pkg.tmp" && sha256sum buddy-engine lib/libc++_shared.so > SHA256SUMS)
  mv "$pkg.tmp" "$pkg"
fi
BUDDY_ENGINE_DIR=$pkg BUDDY_ENGINE_SRC=$src ./build.sh "$@"
