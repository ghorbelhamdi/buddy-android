package app.buddy.assistant;

/** Stand-in for tools/prompt-diff.sh: the core with the screen's layer the program gives it, or none. */
class BuddyCore extends android.content.ContextWrapper {
    static BuddyCore core;
    ScreenLayer layer;

    BuddyCore() {
        super(null);
    }

    static BuddyCore get() {
        return core;
    }

    ScreenLayer screen() {
        return layer;
    }
}
