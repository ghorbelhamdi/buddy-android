#!/usr/bin/env bash
# The Phone control tile in Quick Settings, on a computer. What a tap on it does (TileTap): off always works, on never without
# the user's yes to the disclosure or on a locked phone. And that agents are kept off it (OwnTile), by its name in each of
# Buddy's languages, as the app's texts have it.
#   tools/tiletap-test.sh     needs a JDK (javac and java, 8 or newer)
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" app/src/full/java/app/buddy/assistant/TileTap.java app/src/screen/java/app/buddy/assistant/OwnTile.java \
  app/src/main/java/app/buddy/assistant/SeenText.java tools/TileTapTest.java
sed -n 's/.*<string name="phone_control">\(.*\)<\/string>.*/\1/p' app/src/full/res/values*/strings_full.xml >"$out/names"
java -cp "$out" app.buddy.assistant.TileTapTest "$out/names" app/src/full/AndroidManifest.xml
# the buttons of Buddy's notices that switch it on: known by these texts, which each language has to have
for t in $(sed -n 's/.*WORDS = {\(.*\)};.*/\1/p' app/src/screen/java/app/buddy/assistant/OwnTile.java | tr -d '",'); do
  n=$(grep -l "<string name=\"$t\">." app/src/full/res/values*/strings_full.xml | wc -l)
  [ "$n" -eq 20 ] || { echo "FAIL $t: in $n languages, not 20"; exit 1; }
done
