package app.buddy.assistant;

/** The GitHub build: updates itself from GitHub releases. */
final class Flavor {
    static final boolean FDROID = false;
    /** Where this build comes from, for a bug report (CheckActivity). */
    static final String STORE = "GitHub";

    private Flavor() {
    }
}
