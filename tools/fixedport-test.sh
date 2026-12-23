#!/usr/bin/env bash
# The fixed port of background mode (FixedPort): its shell lines, run by sh with a stand-in adb.
#   tools/fixedport-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/FixedPort.java tools/FixedPortTest.java
mkdir "$out/bin"
# STATE: what the fixed port answers (device from the third look on, or always the same word)
cat > "$out/bin/adb" <<'ADB'
#!/bin/sh
echo "$*" >> "$OUT/calls"
case "$*" in
  "-s 127.0.0.1:8774 get-state")
    n=$(($(cat "$OUT/n" 2>/dev/null || echo 0) + 1)); echo "$n" > "$OUT/n"
    [ "$STATE" = device ] && [ "$n" -lt "${LATE:-1}" ] && { echo "error: device offline"; exit 1; }
    echo "$STATE" ;;
esac
ADB
printf '#!/bin/sh\n' > "$out/bin/sleep"
sed -i "1s|.*|#!$(command -v sh)|" "$out/bin/adb" "$out/bin/sleep"
chmod +x "$out/bin/adb" "$out/bin/sleep"
failed=0 checks=0
run() { # run <open|close> <state> [late]
  rm -f "$out/calls" "$out/n"
  java -cp "$out" app.buddy.assistant.FixedPortTest "$1" > "$out/lines"
  OUT=$out STATE=$2 LATE=${3:-1} PATH="$out/bin:$PATH" sh "$out/lines" | tr '\n' ' '
}
check() { # check <what> <got> <wanted>
  checks=$((checks + 1))
  [ "$2" = "$3" ] || { failed=$((failed + 1)); printf 'FAIL %s\n  got  %s\n  want %s\n' "$1" "$2" "$3"; }
}
check "the port answers after a while: the helper starts over it" "$(run open device 3)" "FIXED=yes HELPER 127.0.0.1:8774 END "
check "asked for once, over the connection there was" "$(grep -c tcpip "$out/calls") $(grep tcpip "$out/calls")" "1 -s 127.0.0.1:40001 tcpip 8774"
check "and that one is let go" "$(grep -c '^disconnect 127.0.0.1:40001$' "$out/calls")" 1
check "it doesn't take the key: no helper, and no other address tried" "$(run open unauthorized)" "FIXED=no unauthorized END "
check "asked for once then too" "$(grep -c tcpip "$out/calls")" 1
check "given up" "$(run close device)" "CLOSED=yes END "
check "with adb's usb command, on that port" "$(tail -n 1 "$out/calls")" "-s 127.0.0.1:8774 usb"
check "not there: nothing else is done" "$(run close "error: closed")" "CLOSED=no error: closed END "
check "no usb command then" "$(grep -c ' usb$' "$out/calls" || true)" 0
echo "fixed port: $checks checks, $failed failed"
[ "$failed" = 0 ]
