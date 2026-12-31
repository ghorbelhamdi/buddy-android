#!/usr/bin/env bash
# Which button labels ask first, which of them only send, and what a rule's countdown may approve (Guard), and the same
# for a web page's buttons and Enter in its fields (WebRisk), on a computer.
#   tools/button-words-test.sh     needs a JDK (javac and java, 8 or newer) and android.jar (SDK_JAR, see build-steps.sh)
set -eu
cd "$(dirname "$0")/.."
sdk=${SDK_JAR:-$HOME/android-sdk/android-36/android.jar}
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
mkdir "$out/src"
# what Guard needs of the rest of Buddy, for the parts this test doesn't use
names=$(grep -oE 'R\.string\.\w+' app/src/main/java/app/buddy/assistant/Guard.java | sort -u | sed 's/.*\.//' | paste -sd, -)
cat >"$out/src/Stubs.java" <<EOF
package app.buddy.assistant;
import android.content.Context;
final class R { static final class string { static int $names; } }
final class BuddyApp { static String str(int id, Object... a) { return ""; } }
final class Prefs {
    static String guardList(Context c, String l) { return "[]"; }
    static void setGuardList(Context c, String l, String v) { }
    static String appSafety(Context c, String p) { return null; }
    static boolean autonomousDefault(Context c) { return false; }
    static java.util.Set<String> asideApps(Context c) { return new java.util.HashSet<>(); }
}
final class McpServer {
    static final ThreadLocal<String> CALLER_RUN = new ThreadLocal<>(), CALLER_KEY = new ThreadLocal<>(), CALLER_CHAT = new ThreadLocal<>();
}
final class Triggers { static boolean ruleRun(String chat) { return false; } }
final class Ids { static boolean ours(String pkg) { return false; } }
final class ChatHub {
    static String clip(String s, int max) { return s.length() <= max ? s : s.substring(0, max); }
    static ChatHub get(Context c) { return new ChatHub(); }
    String approvalsFor(String chat) { return ""; }
    java.util.Set<String> allowedFor(String chat) { return new java.util.HashSet<>(); }
}
EOF
main=app/src/main/java/app/buddy/assistant
javac -encoding UTF-8 -nowarn -cp "$sdk" -d "$out" "$out/src/Stubs.java" "$main"/{Guard,WebRisk,ApprovalOrder,ApprovalWords,ButtonWords,Risk}.java tools/ButtonWordsTest.java
java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$out:$sdk" app.buddy.assistant.ButtonWordsTest
