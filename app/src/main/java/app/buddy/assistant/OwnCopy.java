package app.buddy.assistant;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Whether what is on the clipboard was put there by the agent's own last tap ("Copy link") in an app the user set to
 * Trust. Reading that back needs no card; anything else on the clipboard may be the user's, and Buddy asks. Android
 * keeps when a text was copied, not by whom, so only the chat's last tap counts and only for a moment after it. Plain
 * Java: tools/owncopy-test.sh.
 */
final class OwnCopy {
    /** How long after the tap an app may take to copy. */
    static final long AFTER_MS = 2000;

    /** A tap in a trusted app, by the clock Android stamps a copied text with. */
    static final class Tap {
        final long from, to;

        Tap(long at) {
            from = at;
            to = at + AFTER_MS;
        }

        /** copiedAt: when the text on the clipboard was copied (0: unknown). secret: the app marked it as sensitive. */
        boolean made(long copiedAt, boolean secret) {
            return !secret && copiedAt >= from && copiedAt <= to;
        }
    }

    private static final Map<String, Tap> LAST = new ConcurrentHashMap<>();

    /** Just before the chat's agent taps in the app pkg. The system's share sheet belongs to the app that opened it. */
    static void tapping(String chat, String pkg, boolean trusted, long now) {
        if (chat == null) return;
        if (trusted || (LAST.containsKey(chat) && shareSheet(pkg))) LAST.put(chat, new Tap(now));
        else LAST.remove(chat);
    }

    /** The chat's last tap if it was in a trusted app, else null. It counts for one read. */
    static Tap take(String chat) {
        return chat == null ? null : LAST.remove(chat);
    }

    private static boolean shareSheet(String pkg) {
        return "android".equals(pkg) || "com.android.intentresolver".equals(pkg);
    }

    private OwnCopy() {
    }
}
