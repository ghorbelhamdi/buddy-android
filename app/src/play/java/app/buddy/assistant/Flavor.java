package app.buddy.assistant;

/** The Google Play build (Buddy Code). FDROID marks the F-Droid build of the full Buddy, which this isn't. */
final class Flavor {
    static final boolean FDROID = false;
    /** Where this build comes from, for a bug report (CheckActivity). */
    static final String STORE = "Google Play";

    private Flavor() {
    }
}
