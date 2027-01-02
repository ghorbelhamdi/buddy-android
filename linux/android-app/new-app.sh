#!/bin/bash
# Start a new app: a complete project that builds as it is, to change from there.
#   new-app.sh <project-dir> "<App name>"
# Makes <project-dir> with AndroidManifest.xml, app.properties and java/com/buddyapps/<name>/MainActivity.java
# (<name>: the folder's name in lower-case letters and digits, with a number when another app has it). Refuses a folder that already has an app.
set -euo pipefail
# An agent may have a home of its own (Antigravity has one for each chat): the tools, the list of apps and the key that
# signs them are in Buddy's, where this file is.
D=$(cd -P "$(dirname "$0")" && pwd)
# (only one that is Buddy's: ~/.agents may be the user's link to a folder elsewhere)
case "$D" in */.agents/skills/android-app) [ ! -d "${D%/.agents/skills/android-app}/.buddy/work" ] || HOME=${D%/.agents/skills/android-app} ;; esac
case "$HOME" in */.buddy/sessions/*/agy-home) HOME=${HOME%%/.buddy/sessions/*} ;; esac
[ $# -ge 1 ] || { echo 'usage: new-app.sh <project-dir> "<App name>"' >&2; exit 1; }
P=$1
LABEL=${2:-$(basename "$P")}
NAME=$(basename "$P" | tr 'A-Z' 'a-z' | tr -cd 'a-z0-9')
# a name in another script has no such letters: a number of its own, made from it, keeps two such apps apart
[ -n "$NAME" ] || NAME=app$(basename "$P" | cksum | cut -d' ' -f1)
# (a digit can't come first, and Java keeps these words for itself)
case "$NAME" in
  [0-9]*|abstract|assert|boolean|break|byte|case|catch|char|class|const|continue|default|do|double|else|enum|extends|false|final|finally|float|for|goto|if|implements|import|instanceof|int|interface|long|native|new|null|package|private|protected|public|return|short|static|strictfp|super|switch|synchronized|this|throw|throws|transient|true|try|void|volatile|while) NAME=app$NAME ;;
esac
for f in AndroidManifest.xml app.properties java; do
  [ ! -e "$P/$f" ] || { echo "$P already has an app ($f): edit it, or pick another folder." >&2; exit 1; }
done
# Another project's app with this package (a "Timer" made in another chat) would be replaced by this one on the phone
TAKEN=$(find "$HOME/.buddy/work" "$(dirname "$P")" -maxdepth 5 -name AndroidManifest.xml -exec grep -ho 'package="com\.buddyapps\.[a-z0-9]*"' {} + 2>/dev/null || true)
# (and every package given out so far: an app stays on the phone after its folder is deleted)
GIVEN=$HOME/.buddy/app-packages
TAKEN="$TAKEN
$(cat "$GIVEN" 2>/dev/null || true)"
used() { printf '%s\n' "$TAKEN" | grep -qxF "package=\"com.buddyapps.$1\""; }
if used "$NAME"; then
  n=2
  while used "$NAME$n"; do n=$((n + 1)); done
  NAME=$NAME$n
fi
PKG=com.buddyapps.$NAME
mkdir -p "$HOME/.buddy" && echo "package=\"$PKG\"" >> "$GIVEN"
SRC=$P/java/com/buddyapps/$NAME
mkdir -p "$SRC"
# (the name goes into XML: its & < > " are written as entities)
XLABEL=$(printf '%s' "$LABEL" | sed -e 's/&/\&amp;/g' -e 's/</\&lt;/g' -e 's/>/\&gt;/g' -e 's/"/\&quot;/g')
cat > "$P/AndroidManifest.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$PKG">
    <application android:label="$XLABEL" android:icon="@android:drawable/sym_def_app_icon"
        android:theme="@android:style/Theme.DeviceDefault">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
XML
printf 'versionCode=1\nversionName=1.0\nminSdk=26\n' > "$P/app.properties"
cat > "$SRC/MainActivity.java" <<JAVA
package $PKG;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private int count;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(48, 48, 48, 48);

        TextView text = new TextView(this);
        text.setTextSize(48);
        text.setGravity(Gravity.CENTER);
        text.setText("0");
        root.addView(text);

        Button button = new Button(this);
        button.setText("Tap");
        button.setOnClickListener(v -> text.setText(String.valueOf(++count)));
        root.addView(button);

        setContentView(root);
    }
}
JAVA
echo "Made $P: package $PKG"
echo "Change $SRC/MainActivity.java, then build."
