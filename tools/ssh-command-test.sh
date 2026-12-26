#!/usr/bin/env bash
# The command that sets up `ssh buddy` in Termux (SshCommand), run in an empty home with a stand-in ssh and curl.
#   tools/ssh-command-test.sh     needs a JDK (javac and java, 8 or newer) and ssh-keygen
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
n=0 failed=0
check() { n=$((n + 1)); if [[ $2 != "$3" ]]; then failed=$((failed + 1)); printf 'FAIL %s\n  want: %s\n  got:  %s\n' "$1" "$3" "$2"; fi; }
javac -encoding UTF-8 -d "$out" app/src/main/java/app/buddy/assistant/SshCommand.java tools/SshCommandTest.java
t() { java -cp "$out" app.buddy.assistant.SshCommandTest "$@"; }

mkdir -p "$out/bin" "$out/home"
printf '#!/bin/sh\necho "curl $*" >> "%s/calls"\n' "$out" > "$out/bin/curl"
printf '#!/bin/sh\necho "ssh $*" >> "%s/calls"\n' "$out" > "$out/bin/ssh"
chmod +x "$out/bin/curl" "$out/bin/ssh"
run() { : > "$out/calls"; env HOME="$out/home" PATH="$out/bin:$PATH" bash -c "$(t code "$1")" >/dev/null; }
hosts() { cat "$out/home/.ssh/known_hosts"; }

ssh-keygen -q -t ed25519 -N '' -C root@localhost -f "$out/one"
ssh-keygen -q -t ed25519 -N '' -C root@localhost -f "$out/two"
one=$(t key "$(cat "$out/one.pub")") two=$(t key "$(cat "$out/two.pub")")
check "the key without its comment" "$one" "$(cut -d' ' -f1,2 "$out/one.pub")"
check "no key" "$(t key "")" null
check "a file that holds something else" "$(t key "ssh-ed25519 AAAA'; echo x '")" null

run "$one"
check "the server's key is known before the first sign-in" "$(hosts)" "[127.0.0.1]:8767 $one"
check "only that one is taken" "$(tail -n 1 "$out/calls")" "ssh -o StrictHostKeyChecking=yes buddy true"
check "the name" "$(cat "$out/home/.ssh/config")" $'\nHost buddy\n  HostName 127.0.0.1\n  Port 8767\n  User root'
echo "example.com $two" >> "$out/home/.ssh/known_hosts"
run "$two"
check "Buddy's Linux installed anew: its new key only, others stay" "$(hosts)" "example.com $two"$'\n'"[127.0.0.1]:8767 $two"
check "the name is there once" "$(grep -c '^Host buddy$' "$out/home/.ssh/config")" 1
# (ssh-keygen goes by the account's home, not by $HOME: the command has to name the file)
check "no key file but the one in this home" "$(t code KEY | grep -o 'ssh-keygen [^;&]*known_hosts -R' )" "ssh-keygen -f ~/.ssh/known_hosts -R"
echo "ssh command: $n checks, $failed failed"
[[ $failed = 0 ]]
