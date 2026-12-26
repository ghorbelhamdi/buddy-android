package app.buddy.assistant;

/** ToolError on a computer, run by tools/tool-error-test.sh. */
public final class ToolErrorTest {
    static int n, failed;

    public static void main(String[] args) {
        check("its own words", ToolError.said(new IllegalStateException("No such file"), "tap"), "No such file");
        check("no words", ToolError.said(new NullPointerException(), "tap"), "NullPointerException in tap");
        check("empty words", ToolError.said(new java.io.IOException(" "), "open_app"), "IOException in open_app");
        String unnamed = ToolError.said(new RuntimeException() { }, "find");
        check("a class without a name", String.valueOf(unnamed.startsWith("app.buddy.assistant.") && unnamed.endsWith(" in find")), "true");
        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void check(String what, String got, String want) {
        n++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got);
    }
}
