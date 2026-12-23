package app.buddy.assistant;

/** The F-Droid build: F-Droid builds, signs and updates it, so it has no self-updater. */
final class Flavor {
    static final boolean FDROID = true;
    /** Where this build comes from, for a bug report (CheckActivity). */
    static final String STORE = "F-Droid";

    private Flavor() {
    }
}
