package app.buddy.assistant;

/** Named like the full Buddy's adb shell class, and holding a command Buddy Code must not carry. */
final class Shell {
    private Shell() {
    }

    static String install(String apk) {
        return "pm install -r " + apk;
    }
}
