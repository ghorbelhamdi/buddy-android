package app.buddy.assistant;

import android.content.Context;
import java.io.InputStream;

/**
 * Keeps Hermes ready for its chats: the server of linux/buddy-hermes.py, which every message of a Hermes chat connects
 * to. Buddy holds it itself, as a message's run takes everything it started with it when it ends (its proot's
 * --kill-on-exit), and several chats share the server. It ends by itself after a while without a message.
 */
final class HermesServer {
    /** Its exit status when Hermes or its helper was updated and it should start again (AGAIN in the script). */
    private static final int AGAIN = 77;
    private static Process running;

    private HermesServer() {
    }

    /**
     * What was said in a chat before the message being answered, oldest first, for a chat whose conversation Hermes no
     * longer has (a restored backup brings Buddy's chats, not Hermes's own records). "" when there's nothing.
     */
    static String chatSoFar(Context c, String chat) {
        Sessions.Session s = chat == null ? null : ChatHub.get(c).sessions.find(chat);
        if (s == null) return "";
        java.util.List<Sessions.Msg> all = new java.util.ArrayList<>(s.messages);
        int end = all.size() - 1; // (the message being answered is the last one that started a run)
        while (end >= 0 && all.get(end).kind != Bubble.Kind.USER && !all.get(end).turn) end--;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < end; i++) {
            Sessions.Msg m = all.get(i);
            // (a rule's line holds someone else's message)
            if (m.rule || m.kind != Bubble.Kind.USER && m.kind != Bubble.Kind.BUDDY || m.text == null || m.text.trim().isEmpty()) continue;
            b.append(m.kind == Bubble.Kind.USER ? "User: " : m.from.isEmpty() ? "You: " : m.fromName + " (team member): ")
                    .append(m.text.trim()).append("\n\n");
        }
        return b.toString();
    }

    /** Starts it if it isn't running. Returns at once: a message waits for it on its own. */
    static synchronized void start(Context c) {
        if (running != null && running.isAlive()) return;
        final Context app = c.getApplicationContext();
        if (!Linux.installed(app) || !SetupState.installed(app, "hermes")) return;
        final Process p;
        try {
            p = Linux.builder(app, "/root/bin/buddy-hermes", "--buddy-serve", "/root/.buddy/hermes", "hold").start();
        } catch (Exception e) {
            return; // (the message's own run starts one then, and says what went wrong)
        }
        running = p;
        new Thread(() -> {
            byte[] b = new byte[4096];
            try (InputStream in = p.getInputStream()) {
                while (in.read(b) > 0) ; // (its output goes to its own log; a full pipe would stop it)
            } catch (Exception ignored) {
            }
            int code = -1;
            try {
                code = p.waitFor();
            } catch (InterruptedException ignored) {
            }
            synchronized (HermesServer.class) {
                if (running == p) running = null;
            }
            if (code == AGAIN) start(app);
        }, "hermes-server").start();
    }
}
