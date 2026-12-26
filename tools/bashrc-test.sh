#!/usr/bin/env bash
# The setup command for agents in other terminals (SetupActivity.keepInBashrc), run on a .bashrc of its own: run again
# it replaces Buddy's line, and everything else in the file stays. Needs a JDK (javac and java, 8 or newer).
#   tools/bashrc-test.sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
{ # only the method: the rest of its class needs Android
  echo 'class Line {'
  sed -n '/^    static String keepInBashrc(/,/^    }$/p' app/src/main/java/app/buddy/assistant/SetupActivity.java
  echo '    public static void main(String[] a) { System.out.println(keepInBashrc(a[0], a[1])); }'
  echo '}'
} > "$out/Line.java"
javac -d "$out" "$out/Line.java"
export HOME=$out/home
mkdir "$HOME"
failed=0
check() { if [[ $2 != "$3" ]]; then failed=1; printf 'FAIL %s\n  want: %q\n  got:  %q\n' "$1" "$3" "$2"; fi; }
java=$(command -v java)
keep() { local cmd; cmd=$("$java" -cp "$out" Line "$@"); bash -c "$cmd"; }
is() { cat ~/.bashrc; echo .; } # (with its last newline)

keep BUDDY_TOKEN one
check "no .bashrc yet" "$(is)" $'export BUDDY_TOKEN=one # Buddy phone tools\n.'
printf 'alias a=b\nexport BUDDY_TOKEN=mine\nexport BUDDY_TOKEN=one # Buddy phone tools\n\nif true; then\n  x=1\nfi' > ~/.bashrc
chmod 640 ~/.bashrc
keep BUDDY_TOKEN two; keep BUDDY_TOKEN three
own=$'alias a=b\nexport BUDDY_TOKEN=mine\n\nif true; then\n  x=1\nfi\n'
check "one line, the rest as it was" "$(is)" "$own"$'export BUDDY_TOKEN=three # Buddy phone tools\n.'
check "its rights" "$(stat -c %a ~/.bashrc)" 640
json='{"mcp":{"phone":{"headers":{"Authorization":"Bearer t"}}}}'
keep OPENCODE_CONFIG_CONTENT "'$json'"; keep OPENCODE_CONFIG_CONTENT "'$json'"; keep BUDDY_TOKEN four
check "another agent's line stays" "$(grep -c 'Buddy phone tools$' ~/.bashrc)" 2
check "what a new shell gets" "$(bash -c '. ~/.bashrc; echo "$BUDDY_TOKEN $OPENCODE_CONFIG_CONTENT $x"')" "four $json 1"

# the mark was changed, cut off or stands somewhere else
odd=$'export BUDDY_TOKEN=old # Buddy phone\n# Buddy phone tools\necho "export BUDDY_TOKEN=x # Buddy phone tools"\n# Buddy phone tools\nalias z=y\n'
printf %s "$odd" > ~/.bashrc
keep BUDDY_TOKEN five; keep BUDDY_TOKEN six
check "a damaged mark" "$(is)" "$odd"$'export BUDDY_TOKEN=six # Buddy phone tools\n.'
mkdir ~/dotfiles; mv ~/.bashrc ~/dotfiles/bashrc; ln -s dotfiles/bashrc ~/.bashrc
keep BUDDY_TOKEN seven
check "a .bashrc that is a link" "$(readlink ~/.bashrc) $(tail -n 1 ~/dotfiles/bashrc)" 'dotfiles/bashrc export BUDDY_TOKEN=seven # Buddy phone tools'
[[ $failed = 0 ]] && echo "all passed"
exit $failed
