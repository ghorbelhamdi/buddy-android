package app.buddy.assistant;

import java.util.List;

/** Checks WorkText on a computer: tools/work-test.sh. */
public class WorkTextTest {
    static int bad, n;

    static void is(String what, Object got, Object want) {
        n++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        bad++;
        System.out.println("FAIL " + what + "\n  got  " + got + "\n  want " + want);
    }

    static void cmd(String c, String want) {
        WorkText.Command x = WorkText.command(c);
        is(c, x.kind + " " + x.name, want);
    }

    static String show(List<WorkText.Line> l) {
        StringBuilder b = new StringBuilder();
        for (WorkText.Line x : l) b.append(x.n).append(x.sign).append(x.text).append('|');
        return b.toString();
    }

    public static void main(String[] a) {
        cmd("bash linux/test/run.sh --update", "run run.sh");
        cmd("cd /x/y && git status --short", "run git status");
        cmd("bash -lc 'cd a && npm run build'", "run npm run build");
        cmd("/bin/bash -lc \"sed -n '1,200p' src/Main.java\"", "read Main.java");
        cmd("rg -n \"isContextOverflow\" pi/src", "search isContextOverflow");
        cmd("grep -rn 'a b' . | head -20", "search a b");
        cmd("cat a/b.txt", "read b.txt");
        cmd("cat > b.txt <<'E'\nhello; rm x\nE", "write b.txt");
        cmd("/bin/sh -lc 'D=$HOME/s; cd Dice\nsed -i '\"'\"'s/a/b/'\"'\"' Manifest.xml\ncat > res/dice.xml <<'\"'\"'EOF'\"'\"'\n<v a=\"1\">\nEOF\nbash \"$D/build.sh\" .'", "run build.sh");
        cmd("sed -i s/a/b/ x/A.java; cat > B.java <<E\nE", "write A.java, B.java");
        cmd("pwd; cat a.xml; cp a b", "read a.xml");
        cmd("rm -rf build", "run rm");
        cmd("cat notes.md | python3 x.py", "run notes.md");
        cmd("ls -la src", "list src");
        cmd("ls", "list .");
        cmd("find . -name '*.java' | wc -l", "search *.java");
        cmd("FOO=1 timeout 60 ./gradlew assembleDebug 2>&1 | tail -5", "run gradlew assembleDebug");
        cmd("python3 - <<'PY'\nimport os; print(1)\nPY\ngit diff", "run python3, git diff");
        cmd("git add -A; git commit -m 'x; y'; git push", "run git add, git commit…");
        cmd("sleep 5; make test", "run make test");
        cmd("", "run ");
        cmd("echo 'unclosed", "run ");
        cmd("cat a.txt; make", "run make");
        cmd("cd m && printf -- '- Likes blue.\\n' > likes.md && printf '## Always\\n' > main.md && cat main.md && ls -la", "write likes.md, main.md");
        cmd("cd m && ls -A && set -C && echo '- x' > likes.md && printf '## Always\\n' > main.md; tail -n +1 *.md", "write likes.md, main.md");
        cmd("echo hi >> a/b.txt && cat a/b.txt", "write b.txt");
        cmd("echo hi | tee -a b.md; cat b.md", "write b.md");
        cmd("echo x > a.txt; ./build.sh", "run build.sh");
        cmd("echo hi; ls", "list .");
        cmd("echo hi > /dev/null; ls", "list .");
        cmd("echo no >&2; cat a.txt", "read a.txt");
        cmd("cat a.txt >&2", "read a.txt");
        cmd("echo x > \"$f\"; ls", "list .");
        cmd("echo \">>> Building\"; ./gradlew assembleDebug", "run gradlew assembleDebug");
        cmd("echo '>>> tests' && ls", "list .");
        cmd("echo '> done'", "run ");
        cmd("echo \"1> first\"; make", "run make");
        cmd("echo \\>\\>\\> Building; make", "run make");
        cmd("cat a.log > /dev/stderr", "read a.log");
        cmd("cat a.log > /dev/null", "read a.log");
        cmd("sort a > b.txt", "run sort");
        cmd("echo a >/dev/stderr; ls", "list .");
        cmd("echo a | tee /dev/tty; ls", "list .");
        cmd("cat > \"b c.txt\" <<'E'\nx\nE", "write b c.txt");
        cmd("tail -n 20", "run tail");

        is("unified", show(WorkText.diff("--- a\n+++ b\n@@ -4,2 +4,3 @@ x\n one\n-two\n+2\n+3\n@@ -20 +21 @@\n-z\n")),
                "4 one|5-two|5+2|6+3|0@|20-z|");
        is("numbered", show(WorkText.diff(" 1 one\n-2 two\n+2 2\n    ...\n+ 10 ten")), "1 one|2-two|2+2|0@|10+ten|");
        is("bare", show(WorkText.diff("-one\n+two")), "0-one|0+two|");
        is("a removed comment line", show(WorkText.diff("@@ -1,2 +1 @@\n--- x\n y")), "1--- x|2 y|".replace("2 y", "1 y"));
        is("change", show(WorkText.change("a\nb\nc\n", "a\nB\nc\n")), "0 a|0-b|0+B|0 c|");
        is("written", show(WorkText.written("a\nb\n")), "1+a|2+b|");
        is("nothing", show(WorkText.diff("")), "");
        is("count", WorkText.count(WorkText.diff("-one\n+two\n+three"))[0], 2);

        is("telling", WorkText.telling("ok a\n83 runs, 1 failed\n\nsee log\n"), "83 runs, 1 failed");
        is("telling, not markup", WorkText.telling("Built /root/.buddy/work/x/app.apk\n</manifest>\n}"), "Built app.apk");
        is("why", WorkText.why("Exit code 2\n---\nname: x\nls: /root/a/b/c.txt: No such file or directory"), "ls: c.txt: No such file or directory");
        is("why, plain", WorkText.why("<tool_use_error>String to replace is missing</tool_use_error>"), "String to replace is missing");
        is("phone, wrong screen", WorkText.phoneWhy("Error: Element 40 is from the other screen's read. Call read_screen again."),
                "Element 40 is from the other screen's read.");
        is("phone, read only", WorkText.phoneWhy("Element 41 is on the user's read-only screen. Stop tapping. Give the user the link."),
                "Element 41 is on the user's read-only screen.");
        is("phone, protected", WorkText.phoneWhy("BLOCKED: that's one of Buddy's own screens."), "that's one of Buddy's own screens.");
        is("phone, missing", WorkText.phoneWhy("Error: Unknown element 35. Call read_screen again."), "Unknown element 35.");
        is("phone, no app", WorkText.phoneWhy("No installed app matches 'browser'. Nothing opened. Use list_apps."),
                "No installed app matches 'browser'.");
        is("phone, screen listing", WorkText.phoneWhy("Screen 1080x2376 px\n## App window"), "");
        is("phone, other failure", WorkText.phoneWhy("Error: Connection closed\nmore details"), "Connection closed");
        is("outcome", WorkText.outcome("a\nb\nBuilt /root/x/y/app.apk") + "|" + WorkText.outcome("<a>\nminSdk=26\nsnake/java/com/Main.java"), "Built app.apk|");
        is("names", WorkText.names("see https://a.b/c/d/e and x/y/z.txt, a/b"), "see https://a.b/c/d/e and z.txt, a/b");
        is("partial", WorkText.partial("{\"file_path\": \"/a/B.java\", \"n\": 3, \"content\": \"one\\n\\\"two\\").toString(), "{file_path=/a/B.java, content=one\n\"two}");
        is("partial, deeper", WorkText.partial("{\"path\":\"a\",\"edits\":[{\"oldText\":\"x\",\"newText\":\"y\\u00").toString(), "{path=a, edits=null}".replace("edits=null", "oldText=x, newText=y"));
        is("partial, a name", WorkText.partial("{\"file_pa").toString(), "{}");
        is("heredoc", String.join("|", WorkText.heredoc("mkdir a; cat > a/B.java <<'EOF'\nclass B {\n}\nEOF\nbash build.sh")), "B.java|class B {\n}");
        is("heredoc so far", String.join("|", WorkText.heredoc("cat > x <<E\n1\nE\ncat <<EOF > y.txt\none\ntw")), "y.txt|one\ntw");
        is("heredoc, none", String.valueOf(WorkText.heredoc("python3 - <<'E'\nprint(1)\nE")), "null");
        is("wrote and ran", WorkText.command("cat > B.java <<E\nx\nE\nbash build.sh").wrote, "B.java");
        is("cut", show(WorkText.written("a\n…\ny\nz", 9)), "1+a|0@|8+y|9+z|");
        StringBuilder k = new StringBuilder();
        for (int[] x : WorkText.colors("  return \"a\" + 12; // if")) k.append(x[0]).append('-').append(x[1]).append(':').append(x[2]).append(' ');
        is("colours", k.toString(), "2-8:4 9-12:2 15-17:3 19-24:1 ");
        is("telling last", WorkText.telling("a\nb\n-----\n"), "b");
        is("plain", WorkText.plain("\u001B[31mred\u001B[0m\n10%\r50%\r100%\n"), "red\n100%\n");
        is("tone", WorkText.tone("83 runs, 0 failed") + "," + WorkText.tone("1 failed") + "," + WorkText.tone("hello") + ","
                + WorkText.tone("BUILD SUCCESSFUL in 3s"), "1,-1,0,1");
        List<String[]> h = WorkText.hits("a/b.java:12:  if (x)\n--\nFound 2 files\n", 5);
        is("hits", h.size() + String.join("/", h.get(0)) + String.join("/", h.get(1)), "2a/b.java/12/if (x)//Found 2 files");
        cmd("rm -rf build && ls", "run rm");
        cmd("cd x; mv a b; cat b", "run mv");
        cmd("find . -name '*.db' -delete", "run find -delete");
        cmd("find . -name '*.sh' -exec chmod +x {} +", "run find -exec chmod");
        cmd("find . -name '*.java' -exec grep -l foo {} +", "search *.java");
        cmd("cat > app.py << 'EOF'\nimport os\ndef main():\n  pass\nEOF", "write app.py");
        cmd("cat > app.py <<- EOF\nimport os\nEOF\npython app.py", "run app.py");
        is("a line number that is none", show(WorkText.diff("@@ -99999999999 +1 @@\n-a\n+b")), "0-a|1+b|");
        is("numbers as text", show(WorkText.diff("@@\n-123\n+456")), "0-123|0+456|");
        is("two replacements", show(WorkText.diff("@@\n-1 a\n+2 b\n@@\n-c")), "0-1 a|0+2 b|0@|0-c|");
        char[] cr = new char[400_000];
        java.util.Arrays.fill(cr, '\r');
        long t0 = System.nanoTime();
        is("a long end of returns", WorkText.plain("x\ry" + new String(cr) + "\nz"), "y\nz");
        is("words", String.valueOf(WorkText.words("foo|(bar_baz\\b)+.*\\.java$")), "\\Qfoo\\E|\\Qbar_baz\\E|\\Qjava\\E");
        is("words, none", String.valueOf(WorkText.words("^(.+)+$|[a-z]*")), "null");
        is("in no time", (System.nanoTime() - t0) / 1_000_000 < 2000, true);
        System.out.println("work text: " + n + " cases, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
