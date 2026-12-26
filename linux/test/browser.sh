#!/usr/bin/env bash
# The weekly update of the background browser's Chromium (linux/buddy-browser update), with a stand-in for apk that
# keeps its installed version, what it could download and what it did in a folder of this test. Nothing goes in place
# before the app says go, a failed or incomplete download changes nothing, and the version is read from apk's own list.
# What was cut off while it was put in place is finished by the next run or update, and Chromium starts in any case.
set -u
cd "$(dirname "$0")/.." || exit 2
T=$(mktemp -d) || exit 2
trap 'rm -rf "${T:?}"' EXIT
mkdir -p "$T/bin" "$T/db" "$T/etc" "$T/buddy"
B=$(command -v bash)
sed -e "s#^export PATH=.*#export PATH=$T/bin:$PATH#" -e "s#/root/.buddy#$T/buddy#g" -e "s#/etc/apk#$T/etc#g" \
  -e "s# /lib/apk/db/installed /usr/lib/apk/db/installed# $T/db/installed#" -e "s#/usr/bin/chromium#$T/bin/chromium#g" \
  buddy-browser > "$T/browser.sh"
printf '%s\n' https://example.org/v3.24/main https://example.org/v3.24/community '@edge https://example.org/edge/main' > "$T/etc/repositories"
printf '#!%s\necho chromium\n' "$B" > "$T/chromium"
printf '#!%s\nexit 1\n' "$B" > "$T/bin/pkill"
# apk: OUT is the version out there, NET what fails (update, fetch: apk 2, which can't; cache: both downloads;
# place: putting them in place), CUT what ends in the middle of that (all: script and apk, apk: only apk). $T/mixed is
# there while some packages are new and others old.
cat > "$T/bin/apk" <<EOF
#!$B
echo "\$*" >> "$T/calls"
have=\$(sed -n '/^P:chromium\$/{n;s/^V://p;}' "$T/db/installed")
cache=\$2
case " \$* " in
  *" update "*) [ "\$NET" != update ] ;;
  *" add -s "*)
    [ "\$have" = "\$OUT" ] && { echo "OK: 1 MiB"; exit 0; }
    case " \$* " in *" --no-network "*) [ -f "\$cache/chromium" ] && [ -f "\$cache/webrtc" ] || { echo "OK: 1 MiB"; exit 0; } ;; esac
    echo "(1/3) Purging old-lib (1.0-r0)"
    echo "(2/3) Upgrading chromium (\$have -> \$OUT)"
    echo "(3/3) Installing webrtc-audio-processing-2@edge (2.1-r3)" ;;
  *" fetch "*) case \$NET in fetch|cache) exit 1 ;; esac
    case " \$* " in
      *"/release chromium ") touch "\$cache/chromium" ;;
      *"/edge webrtc-audio-processing-2 ") touch "\$cache/webrtc" ;;
      *) exit 1 ;;
    esac ;;
  *" cache download "*) [ "\$NET" != cache ] && touch "\$cache/chromium" "\$cache/webrtc" ;;
  *" --no-network add "*|*" --wait 240 add "*)
    touch "$T/mixed"
    cp "$T/chromium" "$T/bin/chromium"
    case \$CUT in all) kill -9 \$PPID \$\$ ;; apk) kill -9 \$\$ ;; esac
    [ "\$NET" = place ] && exit 1
    rm -f "$T/mixed"
    printf 'P:musl\nV:1.2-r0\n\nP:chromium\nV:%s\n' "\$OUT" > "$T/db/installed" ;;
  *) echo "unexpected: \$*" >&2; exit 9 ;;
esac
EOF
chmod 755 "$T/bin/apk" "$T/bin/pkill" "$T/chromium"
cp "$T/chromium" "$T/bin/chromium"
failed=0
check() { # name, got, want
  if [ "$2" = "$3" ]; then echo "ok   browser: $1"; else echo "FAIL browser: $1: got '$2', want '$3'"; failed=$((failed + 1)); fi
}
again() { # <run or update> <out there> <what fails> <the app's answer> <what is cut off>: from where things are now
  : > "$T/calls"
  local out code
  out=$(printf '%s' "$4" | OUT=$2 NET=$3 CUT=${5:-} sh "$T/browser.sh" "$1" 2>&1); code=$?
  [ "$1" = run ] && out="$out $(cat "$T/buddy/browser.log" 2>/dev/null)" && rm -f "$T/buddy/browser.log"
  echo $out $code
}
before() { # the older one is installed and nothing was begun
  rm -rf "$T/buddy" "$T/mixed" && mkdir "$T/buddy"
  printf 'P:musl\nV:1.2-r0\n\nP:chromium\nV:158.0.1-r0\n' > "$T/db/installed"
}
go() { # <out there> <what fails> <the app's answer>: the output on one line, then the exit code
  before
  again update "$@"
}
left() { [ -e "$T/mixed" ] && echo mixed; ls "$T/buddy" | grep -v '^browser$'; }
now() { sed -n '/^P:chromium$/{n;p;}' "$T/db/installed"; }
yes=$'go\n'

check "nothing new" "$(go 158.0.1-r0 '' '')" "BUDDY_UPDATED BUDDY_VERSION 158.0.1 0"
check "nothing new downloads nothing" "$(grep -cE ' fetch | cache download ' "$T/calls")" 0
check "a new one" "$(go 159.0.2-r1 '' "$yes")" "BUDDY_DOWNLOADED BUDDY_UPDATED BUDDY_VERSION 159.0.2 0"
check "is in place" "$(now)" V:159.0.2-r1
check "only what is new is downloaded" "$(grep -c ' cache download ' "$T/calls")" 0
check "with apk 2" "$(go 159.0.2-r1 fetch "$yes")" "BUDDY_DOWNLOADED BUDDY_UPDATED BUDDY_VERSION 159.0.2 0"
check "without the app's go" "$(go 159.0.2-r1 '' '')" "BUDDY_DOWNLOADED 1"
check "nothing changes" "$(now)" V:158.0.1-r0
check "no network" "$(go 159.0.2-r1 update "$yes")" 1
check "the download fails" "$(go 159.0.2-r1 cache "$yes")" 1
check "nothing changes then" "$(now)" V:158.0.1-r0
check "nothing is left" "$(ls "$T/buddy")" ""

ran="BUDDY_STATUS starting chromium 0"
finished="BUDDY_STATUS installing BUDDY_STATUS starting chromium 0"
cut() { before; again update 159.0.2-r1 '' "$yes" "${1:-all}" >/dev/null 2>&1; }
before
check "an ordinary start" "$(again run 159.0.2-r1 '' '')" "$ran"
check "asks apk nothing" "$(cat "$T/calls")" ""
cut
check "cut off in the middle" "$(left | tr '\n' ' ')" "mixed browser-placing browser-update "
check "the next start finishes it without the network" "$(again run 159.0.2-r1 update '')" "$finished"

check "is in place then" "$(now) $(left)" "V:159.0.2-r1 "
check "the start after that is an ordinary one" "$(again run 159.0.2-r1 '' '')" "$ran"
cut
again run 159.0.2-r1 update '' all >/dev/null 2>&1
check "cut off twice" "$(left | tr '\n' ' ')" "mixed browser-placing browser-update "
check "the third start finishes it" "$(again run 159.0.2-r1 update '') $(now) $(left)" "$finished V:159.0.2-r1 "
cut apk
check "only apk was ended" "$(left | tr '\n' ' ')" "mixed browser-placing browser-update "
again run 159.0.2-r1 '' '' apk >/dev/null 2>&1
check "the packages stay when it is ended again" "$(left | tr '\n' ' ')" "mixed browser-placing browser-update "
cut
rm -rf "$T/buddy/browser-update"
check "without packages and network Chromium still starts" "$(again run 159.0.2-r1 update '')" "$finished"
check "and it is still to be finished" "$(left | tr '\n' ' ')" "mixed browser-placing "
check "a download that fails doesn't stop it either" "$(again run 159.0.2-r1 cache '')" "$finished"
check "nor does apk" "$(again run 159.0.2-r1 place '')" "$finished"
check "with the network it is finished" "$(again run 160.0.1-r0 '' '') $(now) $(left)" "$finished V:160.0.1-r0 "
cut
rm -f "$T/buddy/browser-update/webrtc"
check "with a package missing all is downloaded again" "$(again run 159.0.2-r1 '' '') $(now) $(left)" "$finished V:159.0.2-r1 "
cut
check "the next update waits for the app too" "$(again update 159.0.2-r1 '' '')" "BUDDY_DOWNLOADED 1"
check "keeps what is to be finished" "$(left | tr '\n' ' ')" "mixed browser-placing browser-update "
check "and finishes it without the network" "$(again update 159.0.2-r1 update "$yes") $(left)" "BUDDY_DOWNLOADED BUDDY_UPDATED BUDDY_VERSION 159.0.2 0 "
cut
printf 'P:chromium\nV:159.0.2-r1\n' > "$T/db/installed"; rm -f "$T/mixed"
check "cut off after apk was done" "$(again run 159.0.2-r1 '' '') $(left)" "$finished "

# the first install
none() { before; rm -f "$T/bin/chromium"; printf 'P:musl\nV:1.2-r0\n' > "$T/db/installed"; }
none
check "the first install" "$(again run 159.0.2-r1 '' '') $(now) $(left)" "$finished V:159.0.2-r1 "
none
check "without the network" "$(again run 159.0.2-r1 update '') $(left)" "BUDDY_STATUS installing BUDDY_FAILED 1 "
again run 159.0.2-r1 '' '' all >/dev/null 2>&1
check "cut off" "$(left | tr '\n' ' ')" "mixed browser-placing "
check "the next start finishes it" "$(again run 159.0.2-r1 '' '') $(now) $(left)" "$finished V:159.0.2-r1 "
[ "$failed" = 0 ]
