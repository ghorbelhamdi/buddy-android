package app.buddy.assistant;

/** Stand-in for tools/prompt-diff.sh: a text of the app's is its number (only labels for Buddy's own screens ask one). */
class BuddyApp extends android.app.Application {
    static String str(int id, Object... args) {
        return "string " + id;
    }
}
