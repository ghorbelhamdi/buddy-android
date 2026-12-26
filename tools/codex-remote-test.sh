#!/usr/bin/env bash
# The Codex session (linux/codex-remote) with a stand-in for codex, and what Buddy makes of its lines (CodexRemote):
# ready only once the server answers, connected only while ChatGPT is. Needs a JDK (javac and java, 8 or newer).
#   tools/codex-remote-test.sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
failed=0
check() { if [[ $2 != "$3" ]]; then failed=1; printf 'FAIL %s\n  want: %s\n  got:  %s\n' "$1" "$3" "$2"; fi; }

mkdir "$out/bin" "$out/root"
# codex: the server stays up, "proxy" reaches it from the try in $out/answers on
cat > "$out/bin/codex" <<SH
#!$(command -v bash)
case "\$*" in
  "app-server proxy") echo x >> "$out/tries"; [ "\$(wc -l < "$out/tries")" -ge "\$(cat "$out/answers")" ] ;;
  app-server*) echo "\$BUDDY_TOKEN" > "$out/token"; echo \$\$ > "$out/server"; exec $(command -v sleep) 60 ;;
  *pair*) echo '{"manualPairingCode":"AB"}' ;;
esac
SH
printf '#!%s\nexec %s 0.02\n' "$(command -v bash)" "$(command -v sleep)" > "$out/bin/sleep"
printf '#!%s\n' "$(command -v bash)" > "$out/bin/pkill" # (nothing of this computer's is ended)
chmod +x "$out/bin/"*
sed -e "s|^export PATH=.*|export PATH=$out/bin:$PATH|" -e "s|/root/|$out/root/|g" linux/codex-remote > "$out/run"
session() { : > "$out/tries"; echo "$1" > "$out/answers"; printf 't0ken\npair\n' | timeout 60 sh "$out/run" - 2>&1 && echo "exit 0" || echo "exit $?"; }
gone() { for _ in 1 2 3 4 5 6 7 8 9 10; do kill -0 "$(cat "$out/server")" 2>/dev/null || { echo gone; return; }; sleep 0.1; done; echo up; }

check "a server that answers" "$(session 3 | head -2)" $'BUDDY_READY\nBUDDY_PAIR {"manualPairingCode":"AB"}'
check "the token from its input" "$(cat "$out/token")" t0ken
check "its end with the session" "$(gone)" gone
check "a server that never answers" "$(session 1000)" $'Codex\'s server started but didn\'t answer.\nexit 1'
check "and it is ended" "$(gone)" gone

{ # only what reads the lines: the rest of the class needs Android
  echo 'class Lines {'
  sed -n '/^    enum State /p; /^    static final class Said /,/^    }$/p' app/src/main/java/app/buddy/assistant/CodexRemote.java
  echo '    public static void main(String[] a) { Said s = new Said(); for (String l : a) { s.read(l); System.out.print(s.state() + " "); } }'
  echo '}'
} > "$out/Lines.java"
javac -d "$out" "$out/Lines.java"
log='INFO codex_app_server_transport::transport::remote_control::websocket: remote control websocket status changed'
check "what the lines say" "$(java -cp "$out" Lines "$log previous_status=Connecting next_status=Connected" BUDDY_READY \
  "$log previous_status=Connected next_status=Connecting" "$log previous_status=Connecting next_status=Errored" "WARN Connected" \
  "$log previous_status=Connecting next_status=Connected")" "STARTING ACTIVE READY READY READY ACTIVE "
check "ready alone" "$(java -cp "$out" Lines BUDDY_READY)" "READY "
[[ $failed = 0 ]] && echo "all passed"
exit $failed
