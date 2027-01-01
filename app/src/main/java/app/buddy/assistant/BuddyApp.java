package app.buddy.assistant;

import android.app.Application;
import android.content.Context;

/** The app's context, for code with no Context at hand (static helpers) that needs a string in the user's language. */
public class BuddyApp extends Application {
    private static Context ctx;

    @Override
    public void onCreate() {
        super.onCreate();
        ctx = this;
        Edition.onAppCreate(this); // what starts with the process: each app has its own
        // Read the chats off the main thread: the hub's first get() loads every chat file, and doing that where the
        // bubble or a screen first asks would stall the UI when the chat list opens or a model is picked
        if (!Edition.MCP) new Thread(() -> ChatHub.get(this), "buddy-chat-load").start();
    }

    static Context context() {
        return ctx;
    }

    /** String resource id in the app's language, formatted with args if there are any. */
    static String str(int id, Object... args) {
        return args.length == 0 ? ctx.getString(id) : ctx.getString(id, args);
    }

    /** Plural resource id for the count n, formatted with args (usually n itself). */
    static String plural(int id, int n, Object... args) {
        return ctx.getResources().getQuantityString(id, n, args);
    }
}
