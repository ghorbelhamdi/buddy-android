package app.buddy.assistant;

import android.content.Context;

import java.io.File;

/** The AI chip of a Pixel is for the full Buddy (app/src/full): this app starts no programs of its own on it. */
final class TpuEngine {
    static final String ID = "gemma-4-e2b-tpu";
    static final int CONTEXT = 4096, HISTORY = 2_400;
    static final long fetched = 0;

    private TpuEngine() {
    }

    static boolean runs(String model) {
        return false;
    }

    static boolean chip() {
        return false;
    }

    static boolean ready(Context c) {
        return false;
    }

    static long size() {
        return 0;
    }

    interface Fetch {
        String get(String url, String sha256);
    }

    static String fetch(Context c, File archive, Fetch fetch) {
        return "This app has no engine for it.";
    }

    static void delete(Context c) {
    }

    static ProcessBuilder launch(Context c, File model, int port, String key) {
        throw new IllegalStateException();
    }

    static boolean orphan(String cmd, int port) {
        return false;
    }
}
