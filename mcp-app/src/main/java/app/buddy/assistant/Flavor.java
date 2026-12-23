package app.buddy.assistant;

/** Buddy MCP compiles the shared code, which reads this. FDROID marks the F-Droid build of the full Buddy. */
final class Flavor {
    static final boolean FDROID = false;
    /** Where this build comes from, for a bug report (CheckActivity). */
    static final String STORE = "GitHub";

    private Flavor() {
    }
}
