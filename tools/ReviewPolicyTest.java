package app.buddy.assistant;

import static app.buddy.assistant.ReviewPolicy.*;

class ReviewPolicyTest {
    static int n;

    static void ok(boolean b) {
        if (!b) throw new AssertionError(n);
        n++;
    }

    public static void main(String[] args) {
        for (String p : new String[]{"archive", "Archiv", "Zálohy", "history", "sessions", "keys", "foo.jks", ".git",
                "foo.key", "Main.java", "account.db", "foo.pem", "app.gradle", "secret.zip", "src", "backup.tar.gz",
                "node_modules", "bad\nname"}) ok(protectedName(p));
        ok(!protectedName("build"));
        long age = 7 * DAY;
        ok(classify("build/a.class", false, 10, 4096, age - 1) == 0);
        ok(classify("build/a.class", false, 10, 4096, age) == BUILD);
        ok(classify("build/buddy-release.apk", false, 50 * MB, 50 * MB, age) == 0);
        ok(classify("a/test/app.apk", false, 10, 4096, age) == TEST);
        ok(classify("a/test.apk", false, 10, 4096, age) == TEST);
        ok(classify("a/fixtures/root/.npm/_cacache/aa", false, 500 * MB, 0, age) == SPARSE);
        ok(classify("project/project.zip", false, 500 * MB, 500 * MB, age) == 0);
        ok(classify("lib/a.zip", true, 50 * MB, 50 * MB, age) == TEMP);
        ok(classify("lib/a.zip", true, 50 * MB - 1, 50 * MB, age) == 0);
        ok(classify("lib/a.tmp", true, 50 * MB, 50 * MB, -1) == 0);
        System.out.println("OK " + n);
    }
}
