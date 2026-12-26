#!/usr/bin/env bash
# arecord, Buddy's stand-in recorder: what it asks for on the microphone's socket, and that it passes the sound on.
# A small stand-in for busybox's nc and for the app (python3).
set -u
cd "$(dirname "$0")" || exit 2
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
n=0 failed=0
check() { n=$((n + 1)); if [ "$2" != "$3" ]; then failed=$((failed + 1)); printf 'FAIL %s\n  want: %s\n  got:  %s\n' "$1" "$3" "$2"; fi; }
mkdir "$T/bin"
cat > "$T/bin/busybox" <<EOF
#!$(command -v python3)
import os, socket, sys
assert sys.argv[1] == "nc" and sys.argv[2].startswith("local:/") and sys.argv[3:] == ["1"], sys.argv
s = socket.socket(socket.AF_UNIX)
os.chdir(os.path.dirname(sys.argv[2][6:]))
s.connect(os.path.basename(sys.argv[2]))
s.sendall(os.read(0, 100))
while b := s.recv(4096):
    os.write(1, b)
EOF
chmod +x "$T/bin/busybox"
cat > "$T/app.py" <<'EOF'
import os, socket, sys
os.chdir(sys.argv[1])
s = socket.socket(socket.AF_UNIX)
s.bind("mic.sock")
s.listen(1)
c, _ = s.accept()
open("asked", "wb").write(c.makefile("rb").readline())
c.sendall(b"sound")
c.close()
EOF
rec() { PATH=$T/bin:$PATH BUDDY_MIC_SOCKET=$T/mic.sock timeout 5 sh ../arecord "$@"; }
check "off: it says so" "$(rec -r 16000 2>&1; echo $?)" "arecord: Buddy's microphone is off (open Buddy's Terminal)
1"
python3 "$T/app.py" "$T" & app=$!
for _ in $(seq 50); do [ -S "$T/mic.sock" ] && break; sleep 0.1; done
check "the sound" "$(rec -f S16_LE -r 48000 -c 2 -t raw -q - < /dev/null 2>/dev/null | head -c 5)" sound
wait $app
check "the rate and channels it asked for" "$(cat "$T/asked")" "48000 2"
echo "arecord: $n checks, $failed failed"
[ $failed = 0 ]
