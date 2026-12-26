#!/usr/bin/env bash
# Where the key of Buddy's own adb lies, and its move out of the agents' reach (AdbKey): its shell lines, run by sh with
# a stand-in adb that knows one trusted key.
#   tools/adbkey-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/AdbKey.java tools/AdbKeyTest.java
mkdir "$out/bin" "$out/broken"
cat > "$out/bin/adb" <<'ADB'
#!/bin/sh
echo "$*" >> "$T/calls"
echo "${ADB_SERVER_SOCKET:-port $ANDROID_ADB_SERVER_PORT}" > "$T/server"
[ -z "${NOSOCKET:-}" ] || [ -z "${ADB_SERVER_SOCKET:-}" ] || exit 1
k=$HOME/.android/adbkey
case "$*" in
  start-server) mkdir -p "$HOME/.android"; [ -s "$k" ] || echo FRESH > "$k" ;;
  *here:1*"content call") echo "${FIRST:-}" ;; # (what listens at the first address)
  *"content call") echo "Result: Bundle[{proof=WORD}]" ;;
  *get-state) if [ "$(cat "$k")" = TRUSTED ]; then echo device; else echo "error: device not found"; exit 1; fi ;;
esac
ADB
# a full storage: half a copy, and no error
cat > "$out/broken/dd" <<'DD'
#!/bin/sh
for a in "$@"; do case $a in of=*) printf TRU > "${a#of=}" ;; esac; done
DD
sed -i "1s|.*|#!$(command -v sh)|" "$out/bin/adb" "$out/broken/dd"
chmod +x "$out/bin/adb" "$out/broken/dd"
failed=0 checks=0
T=$out/t
old=$T/root/.android new=$T/mnt/buddy-adb/.android
fresh() { # fresh [key in the old place]: a phone before the update
  rm -rf "$T"; mkdir -p "$old" "$T/mnt/buddy-adb"; : > "$T/calls"
  [ -z "${1:-}" ] || { echo "$1" > "$old/adbkey"; echo pub > "$old/adbkey.pub"; echo hosts > "$old/adb_known_hosts.pb"; }
}
run() { # run <launch|pair|update|forget> [paired]
  java -cp "$out" app.buddy.assistant.AdbKeyTest "$@" | sed "s|/mnt/buddy-adb|$T/mnt/buddy-adb|g; s|/root/|$T/root/|g; s|HOME=/root;|HOME=$T/root;|g" > "$out/lines"
  T=$T PATH="${EXTRA:+$EXTRA:}$out/bin:$PATH" sh "$out/lines" 2>&1 | tr '\n' ' '
}
keys() { echo "old=$(cat "$old/adbkey" 2>/dev/null || true) new=$(cat "$new/adbkey" 2>/dev/null || true)"; }
check() { # check <what> <got> <wanted>
  checks=$((checks + 1))
  [ "$2" = "$3" ] || { failed=$((failed + 1)); printf 'FAIL %s\n  got  %s\n  want %s\n' "$1" "$2" "$3"; }
}
fresh TRUSTED
check "an earlier Buddy's key still starts the helper" "$(run launch)" "device HELPER "
check "and it has moved" "$(keys)" "old= new=TRUSTED"
check "with its public half and the known devices" "$(cat "$new/adbkey.pub" "$new/adb_known_hosts.pb" | tr '\n' ' ')" "pub hosts "
check "only Buddy may read it" "$(ls -l "$new/adbkey" | cut -c1-10)" "-rw-------"
check "nothing half made is left" "$(ls "$new" | tr '\n' ' ')" "adb_known_hosts.pb adbkey adbkey.pub "
check "the next start too" "$(run launch) $(keys)" "device HELPER  old= new=TRUSTED"
echo AGENT > "$old/adbkey"
check "a key an agent's adb made since stays, and isn't used" "$(run launch) $(keys)" "device HELPER  old=AGENT new=TRUSTED"
check "also when background mode is removed" "$(run forget) $(keys)" "END  old=AGENT new="
fresh FORGOTTEN
check "the phone doesn't let it in: the old one stays" "$(run launch) $(keys)" "error: device not found  old=FORGOTTEN new=FORGOTTEN"
fresh TRUSTED
check "a copy that isn't whole: the old one goes on" "$(EXTRA=$out/broken run launch) $(keys)" "device HELPER  old=TRUSTED new="
check "and leaves nothing" "$(ls "$new" | grep -c 'adbkey\.[0-9]' || true)" 0
check "the next start moves it" "$(run launch) $(keys)" "device HELPER  old= new=TRUSTED"
fresh TRUSTED; mkdir -p "$new"; : > "$new/adbkey"
check "an empty file in the new place isn't a key" "$(run launch) $(keys)" "device HELPER  old= new=TRUSTED"
fresh TRUSTED; rmdir "$T/mnt/buddy-adb"
check "no folder of Buddy's own: as before" "$(run launch) $(keys)" "device HELPER  old=TRUSTED new="
check "and none is made in the Linux" "$(ls "$T/mnt" | wc -l | tr -d ' ')" 0
check "removed there as before" "$(run forget) $(keys)" "END  old= new="
fresh TRUSTED # (the empty folder is there, as a killed proot leaves it)
check "a leftover folder of that name in the Linux isn't Buddy's" "$(UNBOUND=1 run launch) $(keys)" "device HELPER  old=TRUSTED new="
check "and the next start moves the key" "$(run launch) $(keys)" "device HELPER  old= new=TRUSTED"
fresh
check "a new user's key is made in the new place" "$(run pair new) $(keys)" "END  old= new=FRESH"
fresh AGENT
check "and isn't the one an agent has" "$(run pair new) $(keys)" "END  old=AGENT new=FRESH"
fresh TRUSTED
check "Pair again keeps the key" "$(run pair paired) $(keys)" "END  old=TRUSTED new=TRUSTED"
fresh TRUSTED
check "after an update, the helper running: tried, then moved" "$(run update) $(keys)" "END  old= new=TRUSTED"
check "on the port there is" "$(sed -n 2p "$T/calls")" "connect 127.0.0.1:8774"
: > "$T/calls"
check "once" "$(run update)$(cat "$T/calls")" "END "
fresh FORGOTTEN
check "not let in then: the old one stays" "$(run update) $(keys)" "END  old=FORGOTTEN new=FORGOTTEN"
fresh TRUSTED
check "removed before it was ever moved" "$(run forget) $(keys)" "END  old= new="
fresh TRUSTED
check "adb's server listens in Buddy's folder" "$(run launch)$(cat "$T/server")" "device HELPER localfilesystem:$T/mnt/buddy-adb/server"
fresh TRUSTED
check "an adb that can't: on its port" "$(NOSOCKET=1 run launch)$(cat "$T/server")" "device HELPER port 5138"
fresh TRUSTED
check "without Buddy's folder too" "$(UNBOUND=1 run launch)$(cat "$T/server")" "device HELPER port 5138"
fresh TRUSTED
check "the first address that proves to be this phone" "$(echo WORD | FIRST="Result: Bundle[{proof=WORD}]" run ports)" "HELPER here:1 END "
fresh TRUSTED
check "something that only speaks like adb is passed over" "$(echo WORD | FIRST="Result: OK" run ports)" "TRIED here:1: not this phone's debugging: Result: OK   HELPER here:2 END "
check "and let go" "$(grep -c '^disconnect here:1$' "$T/calls")" 1
echo "adb key: $checks checks, $failed failed"
[ "$failed" = 0 ]
