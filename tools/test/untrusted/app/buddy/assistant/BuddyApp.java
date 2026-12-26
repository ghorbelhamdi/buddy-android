package app.buddy.assistant;

/** Stand-ins for what Untrusted names of the rest of Buddy (tools/chat-words-test.sh). */
final class BuddyApp {
    static android.content.Context context() {
        return null;
    }
}

final class Prefs {
    static String token(android.content.Context c) {
        return "";
    }
}

final class Linux {
    static java.io.File root(android.content.Context c) {
        return new java.io.File("none");
    }
}
