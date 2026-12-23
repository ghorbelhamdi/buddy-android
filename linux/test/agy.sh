#!/usr/bin/env bash
# buddy-agy, offline, in a folder that stands for Buddy's Linux: a stand-in curl serves local files, the "Debian
# packages" are plain tars, and Antigravity is a stand-in that starts only when the libraries and the loader are there.
# Run by run.sh; exits 1 when a case fails.
set -u
cd "$(dirname "$0")" || exit 2
T=$(mktemp -d) || exit 2
trap 'rm -rf "${T:?}"' EXIT
SH=$(command -v sh)
mkdir -p "$T/bin" "$T/www" "$T/home" "$T/s"
stub() { { echo "#!$SH"; cat; } > "$T/bin/$1"; chmod +x "$T/bin/$1"; }
sum() { "sha$1sum" "$2" | cut -d' ' -f1; }

# the address's last part is the file; one that isn't there fails as curl does
stub curl <<'EOF2'
out="" url="" head=""
while [ $# -gt 0 ]; do
  case $1 in -o) out=$2; shift ;; -I) head=1 ;; --connect-timeout|--speed-*) shift ;; -*) ;; *) url=$1 ;; esac
  shift
done
echo "$url" >> "$T/curl.log"
f=$T/www/${url##*/}
case $url in https://deb.debian.org/*) [ ! -e "$T/debian-gone" ] || f=/none ;; esac
[ -f "$f" ] || { echo "curl: (22) The requested URL returned error: 404" >&2; exit 22; }
if [ -n "$head" ]; then echo "content-length: $(wc -c < "$f")"; elif [ -n "$out" ]; then cat "$f" > "$out"; else cat "$f"; fi
EOF2
stub bsdtar <<'EOF2'
exec tar "$@"
EOF2
stub uname <<'EOF2'
echo aarch64
EOF2
# gcompat is installed when $T/gcompat is there
stub apk <<'EOF2'
[ "$1 $2" = "info -W" ] && [ -e "$T/gcompat" ] && echo "$3 is owned by gcompat-1.1.0-r4"
EOF2
export T

# An ELF file that asks for glibc's loader, at its end as Google's has it, or (static) for none. It can't run here:
# $T/s/buddy-agy has the shell run it instead, as $T/bin/run-agy.
elf() { # elf <file> <version> [static]
  python3 - "$@" <<'EOF2'
import struct, sys
interp = b"/lib/ld-linux-aarch64.so.1\0"
ph = [(6, 64, 56)] if sys.argv[3:] else [(6, 64, 56), (3, 5000, len(interp))]
b = b"\x7fELF\x02\x01\x01" + bytes(9) + struct.pack("<HHIQQQIHHHHHH", 3, 183, 1, 0, 64, 0, 0, 64, 56, len(ph), 0, 0, 0)
for t, at, size in ph:
    b += struct.pack("<IIQQQQQQ", t, 4, at, at, at, size, size, 1)
b = b.ljust(5000, b"\0") + (b"" if sys.argv[3:] else interp) + b"\nVERSION=" + sys.argv[2].encode() + b"\n"
open(sys.argv[1], "wb").write(b)
EOF2
  chmod +x "$1"
}
stub run-agy <<'EOF2'
v=$(sed -n 's/^VERSION=//p' "$1" | tr -d '\0')
case $v in *static*) echo "${v%-static}"; exit 0 ;; esac
[ "$(cat "$R/lib/ld-linux-aarch64.so.1" 2>/dev/null)" = loader ] && [ -s "$R/lib/aarch64-linux-gnu/libc.so.6" ] \
  && [ -s "$R/lib/aarch64-linux-gnu/libgcc_s.so.1" ] || { echo "$1: not found" >&2; exit 127; }
echo "$v"
EOF2
package() { # package <name>.deb <library>...: a "deb"
  local n=$1 f d=$T/pkg; shift
  rm -rf "$d"; mkdir -p "$d/lib/aarch64-linux-gnu" "$d/usr/share/doc"
  for f; do printf '%s' "${f#*=}" > "$d/lib/aarch64-linux-gnu/${f%%=*}"; done
  tar cf "$T/data.tar.xz" -C "$d" ./lib ./usr && tar cf "$T/www/$n" -C "$T" data.tar.xz
}
package libc6_2.36-9+deb12u14_arm64.deb ld-linux-aarch64.so.1=loader libc.so.6=libc
package libgcc-s1_12.2.0-14+deb12u1_arm64.deb libgcc_s.so.1=libgcc
release() { # release <version> [checksum]
  elf "$T/antigravity" "$1" && tar czf "$T/www/cli_$1.tar.gz" -C "$T" antigravity
  printf '{\n "version": "%s",\n "url": "https://example.org/cli_%s.tar.gz",\n "sha512": "%s"\n}\n' "$1" "$1" \
    "${2:-$(sum 512 "$T/www/cli_$1.tar.gz")}" > "$T/www/linux_arm64.json"
}
C=$T/www/libc6_2.36-9+deb12u14_arm64.deb G=$T/www/libgcc-s1_12.2.0-14+deb12u1_arm64.deb
cp "$C" "$T/www/$(sum 1 "$C")"; cp "$G" "$T/www/$(sum 1 "$G")" # (Debian's archive has them by SHA-1)
sed -e "s/^LIBC_SHA256=.*/LIBC_SHA256=$(sum 256 "$C")/" -e "s/^LIBC_SHA1=.*/LIBC_SHA1=$(sum 1 "$C")/" \
  -e "s/^LIBGCC_SHA256=.*/LIBGCC_SHA256=$(sum 256 "$G")/" -e "s/^LIBGCC_SHA1=.*/LIBGCC_SHA1=$(sum 1 "$G")/" \
  -e 's/timeout 60 "$1" --version/timeout 60 run-agy "$1"/' ../buddy-agy > "$T/s/buddy-agy"
cp ../buddy-progress "$T/s/"

n=0 failed=0
fresh() { rm -rf "$T/root" "$T/home" "$T/gcompat" "$T/debian-gone"; mkdir -p "$T/root/lib" "$T/home/.local/bin"; }
agy() { # agy <what>: $out, $code, and what was asked for in $T/curl.log
  : > "$T/curl.log"
  out=$(HOME=$T/home R=$T/root BUDDY_AGY_ROOT=$T/root PATH=$T/bin:$PATH sh "$T/s/buddy-agy" "$1" 2>&1); code=$?
}
check() { # check <case> <condition>
  n=$((n + 1))
  if eval "$2"; then echo "ok   agy $1"; else echo "FAIL agy $1: exit $code, said '$out'"; failed=$((failed + 1)); fi
}
version() { sed -n 's/^VERSION=//p' "$T/home/.local/bin/agy" | tr -d '\0'; }
B=$T/home/.local/bin/agy L=$T/root/lib
asked() { grep -c . "$T/curl.log"; }

release 1.6.2
fresh; agy --buddy-install
check install '[ $code = 0 ] && [ "$out" = "Antigravity 1.6.2 is installed." ] && [ "$(version)" = 1.6.2 ] && [ "$(cat "$L/ld-linux-aarch64.so.1")" = loader ] && [ "$(head -n 1 "$T/root/etc/buddy/glibc")" = "debian 2.36-9+deb12u14" ] && [ ! -e "$T/home/.cache/buddy-agy" ]'
agy --buddy-install
check install-again-downloads-nothing '[ $code = 0 ] && [ "$out" = "Antigravity 1.6.2 is the newest version." ] && [ "$(asked)" = 1 ]'
agy --buddy-ready
check ready-asks-nothing '[ $code = 0 ] && [ -z "$out" ] && [ "$(asked)" = 0 ]'
rm -rf "${L:?}" "$T/root/etc"; agy --buddy-ready
check new-linux-same-home '[ $code = 0 ] && [ "$(asked)" = 2 ] && [ "$(cat "$L/ld-linux-aarch64.so.1")" = loader ] && [ -s "$T/root/etc/buddy/glibc" ]'
rm "$L/aarch64-linux-gnu/libc.so.6"; agy --buddy-ready
check library-gone '[ $code = 0 ] && [ -s "$L/aarch64-linux-gnu/libc.so.6" ]'
# cut off after the libraries, before the loader
rm "$L/ld-linux-aarch64.so.1" "$T/root/etc/buddy/glibc"; agy --buddy-ready
check cut-off-before-the-loader '[ $code = 0 ] && [ "$(cat "$L/ld-linux-aarch64.so.1")" = loader ]'

release 1.6.3; agy --buddy-update
check update '[ $code = 0 ] && [ "$(version)" = 1.6.3 ] && grep -qx "BUDDY_TO 1.6.3" <<<"$out" && grep -qx "BUDDY_PROGRESS install 0 0" <<<"$out"'
release 1.6.1; agy --buddy-update
check never-back '[ $code = 0 ] && [ "$(version)" = 1.6.3 ] && [ "$(asked)" = 1 ]'
release 1.6.4 "$(printf '%0128d' 0)"; agy --buddy-update
check bad-checksum '[ $code = 1 ] && [ "$(version)" = 1.6.3 ] && grep -q "didn.t match its checksum" <<<"$out" && [ ! -e "$T/home/.cache/buddy-agy" ]'
rm "$T/www/linux_arm64.json"; agy --buddy-update
check no-answer '[ $code = 1 ] && grep -qx "BUDDY_FAIL find" <<<"$out" && grep -q "error: 404" <<<"$out" && [ "$(version)" = 1.6.3 ]'

# the static copies from before 1.6.2: nothing to do before a run, and an update brings the glibc with the new one
release 1.6.2
fresh; elf "$B" 1.6.1-static static; agy --buddy-ready
check old-static-ready '[ $code = 0 ] && [ -z "$out" ] && [ "$(asked)" = 0 ] && [ ! -e "$L/aarch64-linux-gnu" ]'
agy --buddy-update
check old-static-update '[ $code = 0 ] && [ "$(version)" = 1.6.2 ] && [ "$(cat "$L/ld-linux-aarch64.so.1")" = loader ]'
fresh; elf "$B" 1.6.1-static static; mv "$C" "$C.away"; touch "$T/debian-gone"; mv "$T/www/$(sum 1 "$C.away")" "$T/s/kept"; agy --buddy-update
check old-static-kept-without-glibc '[ $code = 1 ] && [ "$(version)" = 1.6.1-static ] && [ ! -e "$L/ld-linux-aarch64.so.1" ] && grep -q "Couldn.t download Debian.s libc6" <<<"$out"'
mv "$C.away" "$C"; mv "$T/s/kept" "$T/www/$(sum 1 "$C")"
fresh; touch "$T/debian-gone"; agy --buddy-install
check debian-archive '[ $code = 0 ] && [ "$(version)" = 1.6.2 ] && grep -q "^https://snapshot.debian.org/file/" "$T/curl.log"'
fresh; cp "$C" "$T/s/kept"; echo x >> "$C"; agy --buddy-install; cp "$T/s/kept" "$C"
check wrong-file-from-debian '[ $code = 0 ] && grep -q "^https://snapshot.debian.org/file/" "$T/curl.log"'

# a loader that is there already
fresh; mkdir -p "$L/aarch64-linux-gnu"; printf loader > "$L/ld-linux-aarch64.so.1"; printf mine > "$L/aarch64-linux-gnu/libc.so.6"; printf mine > "$L/aarch64-linux-gnu/libgcc_s.so.1"; agy --buddy-install
check working-glibc-kept '[ $code = 0 ] && [ "$(cat "$L/aarch64-linux-gnu/libc.so.6")" = mine ] && [ ! -L "$L/ld-linux-aarch64.so.1" ] && [ "$(head -n 1 "$T/root/etc/buddy/glibc")" = other ] && ! grep -q debian "$T/curl.log"'
fresh; ln -s ld-musl-aarch64.so.1 "$L/ld-linux-aarch64.so.1"; agy --buddy-install
check broken-loader-set-aside '[ $code = 0 ] && [ "$(readlink "$L/ld-linux-aarch64.so.1.before-buddy")" = ld-musl-aarch64.so.1 ]'
fresh; touch "$T/gcompat"; printf stub > "$L/ld-linux-aarch64.so.1"; agy --buddy-install
check gcompat-kept '[ $code = 1 ] && [ "$(cat "$L/ld-linux-aarch64.so.1")" = stub ] && grep -q "apk del gcompat" <<<"$out" && [ "$(asked)" = 1 ] && [ ! -e "$B" ]'

echo "$n agy cases, $failed failed"
[ "$failed" -eq 0 ]
