#!/usr/bin/env bash
# The setup of the Android build tools (linux/android-app/setup-toolchain.sh) leaves no download behind in /tmp: not when
# it goes well, nor when the server or the connection fails, or it is stopped. With stand-ins for apk, the tools and
# curl, and its paths outside the home folder moved into a folder of this test.
set -u
cd "$(dirname "$0")/.." || exit 2
T=$(mktemp -d) || exit 2
trap 'rm -rf "${T:?}"' EXIT
mkdir -p "$T/bin" "$T/tmp" "$T/etc/apk" "$T/usr"
echo "https://example.org/alpine/v3.22/main" > "$T/etc/apk/repositories"
sed -e "s#/etc/apk#$T/etc/apk#g" -e "s#/usr/local/bin#$T/usr#g" android-app/setup-toolchain.sh > "$T/setup.sh"
B=$(command -v bash)
for p in apk aapt2 javac; do printf '#!%s\nexit 0\n' "$B" > "$T/bin/$p"; done
# curl -fsSL -o <file> <address>: some bytes, then as CURL says
cat > "$T/bin/curl" <<EOF
#!$B
echo half > "\$3"
case \$CURL in fail) exit 56 ;; stop) kill -TERM \$PPID; exit 0 ;; esac
EOF
# unzip … -d <folder>: the files the script looks for
cat > "$T/bin/unzip" <<EOF
#!$B
for d; do :; done
mkdir -p "\$d/android-36"
touch "\$d/d8.jar" "\$d/apksigner.jar" "\$d/android-36/android.jar"
EOF
chmod 755 "$T"/bin/*
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   toolchain: $1"; else echo "FAIL toolchain: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
go() { # what curl does
  rm -rf "$T/home"; mkdir "$T/home"
  CURL=$1 HOME=$T/home TMPDIR=$T/tmp PATH=$T/bin:$PATH "$B" "$T/setup.sh" >/dev/null 2>&1
}
go fail; check "a failed download says so" $? 56
check "a failed download leaves nothing" "$(ls "$T/tmp")" ""
go stop; check "stopped" $? 143
check "a stopped one leaves nothing" "$(ls "$T/tmp")" ""
go fine; check "it goes well" $? 0
check "and leaves nothing" "$(ls "$T/tmp")" ""
[ "$failed" = 0 ]
