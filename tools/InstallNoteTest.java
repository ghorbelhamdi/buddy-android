package app.buddy.assistant;

/** What is kept of a failed install's error, as tools/install-note-test.sh runs it. */
public final class InstallNoteTest {
    private static int failed, checks;

    private static void is(String error, String want) {
        checks++;
        String got = InstallNote.of(error);
        if (got.equals(want)) return;
        failed++;
        System.out.println("FAIL " + error + "\n  got  " + got + "\n  want " + want);
    }

    public static void main(String[] args) {
        // the error as it came
        for (String s : new String[]{"curl: (6) Could not resolve host: github.com", "npm error code E404\n[exit 1]",
                "npm error 404 Not Found - GET https://registry.npmjs.org/@openai%2fcodex",
                "npm install -g @openai/codex@1.2.3 failed", "https://registry.npmjs.org/@openai/codex: 500",
                "http://127.0.0.1:4873/@openai/codex refused", "/rootfs/x and my/root/x stay"}) is(s, s);
        is(null, "");
        is("  \n ", "");
        // no folder of this phone
        is("/data/user/0/app.buddy.assistant/files/linux/alpine/root/.local: No space", "~/root/.local: No space");
        is("open '/data/data/app.buddy.code/files/x' failed", "open '~/x' failed");
        is("/data/user/10/app.buddy.assistant: denied", "~: denied");
        is("rm: /root/.npm/_cacache, '/root': busy", "rm: ~/.npm/_cacache, '~': busy");
        // nothing that signs in
        is("GET https://me:s3cret@mirror.example/x failed", "GET https://…@mirror.example/x failed");
        is("GET https://me:p@ss@mirror.example/x", "GET https://…@mirror.example/x");
        is("GET https://ghp_abc@github.com/x", "GET https://…@github.com/x");
        is("proxy me:s3cret@10.0.0.1:8080 refused", "proxy …@10.0.0.1:8080 refused");
        is("http_proxy=me:s3cret@10.0.0.1:8080", "http_proxy=…@10.0.0.1:8080");
        is("…cret@mirror.example/x failed", "…mirror.example/x failed");
        // short
        String long300 = new String(new char[300]).replace('\0', 'a');
        is("…" + long300, "…" + long300);
        is(long300 + "bb", long300 + "…");
        is(long300.substring(1) + "\uD83D\uDE00bb", long300.substring(1) + "…");
        is(long300.substring(8) + " https://me:s3cret@mirror.example/x", long300.substring(8) + " https:/…");
        System.out.println(failed == 0 ? "install note: OK (" + checks + " checks)" : failed + " of " + checks + " failed");
        if (failed > 0) System.exit(1);
    }
}
