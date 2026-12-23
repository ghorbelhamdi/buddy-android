package app.buddy.assistant;

/** Stand-in for tools/prompt-diff.sh: the chat's model is the one the program sets. */
class Models {
    static String ref = "";

    static String effective(Sessions.Session s) {
        return ref;
    }
}
