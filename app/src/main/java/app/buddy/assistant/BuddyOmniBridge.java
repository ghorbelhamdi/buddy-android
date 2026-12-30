package app.buddy.assistant;

/**
 * The one Java class the rest of this app uses to reach the merged OmniRoute code.
 *
 * Every call into Kotlin goes through here, so the seam is one file to read when something fails, and this
 * app's own classes never import a Kotlin package directly. It is in this package for the same reason
 * {@link OmniSeam} is: package-private Java and Kotlin only see each other inside one package.
 */
final class BuddyOmniBridge {

    private BuddyOmniBridge() {
    }

    /** One row for Settings -> Check Buddy: the merged code, answering a question with a checkable answer. */
    static CheckActivity.Result selfCheck() {
        String line;
        boolean ok;
        try {
            line = OmniSeam.selfCheckLine();
            ok = !line.contains("WRONG");
        } catch (Throwable t) {
            // A seam that throws must say so here rather than take the check screen with it.
            line = "The merged code failed: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            ok = false;
        }
        return new CheckActivity.Result(BuddyApp.str(R.string.check_merged_code), ok, line, null, null);
    }
}
