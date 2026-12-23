package app.buddy.assistant;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The reports of replies that still have to reach the developer (ReportSheet): each is sent at once, and one that didn't
 * get through waits here for the next try. Plain Java, so tools/report-test.sh can run it; one thread at a time.
 */
final class ReportQueue {
    /** So many wait at most: more would only pile up, as nothing gets through. */
    static final int MAX = 20;

    enum Result {SENT, QUEUED, FULL}

    /** Where the waiting reports are kept: one per line (JSON has no line breaks of its own). */
    interface Store {
        String load();

        void save(String lines);
    }

    /** Sends one report: the server's HTTP status. */
    interface Post {
        int send(String body) throws IOException;
    }

    private final Store store;
    private final Post post;
    /** Reports from incognito chats: gone with Buddy's process, as nothing of such a chat is written down. */
    private final List<String> unwritten = new ArrayList<>();

    ReportQueue(Store store, Post post) {
        this.store = store;
        this.post = post;
    }

    /**
     * Sends this report. It is kept first, so it isn't lost when Android ends Buddy meanwhile. FULL: it didn't get
     * through, and too many wait already for it to be kept.
     */
    Result send(String report, boolean incognito) {
        boolean room = waiting() < MAX;
        if (room) add(report, incognito);
        boolean sent;
        try {
            sent = ok(post.send(report));
        } catch (Exception e) { // (any failure at all: the sheet would stay at "Sending…")
            sent = false;
        }
        if (sent && room) remove(report, incognito);
        return sent ? Result.SENT : room ? Result.QUEUED : Result.FULL;
    }

    /** Tries the waiting ones again, the oldest first. No answer at all ends the round: the rest would get none either. */
    void retry() {
        for (boolean incognito : new boolean[]{false, true}) {
            for (String report : incognito ? new ArrayList<>(unwritten) : written()) {
                try {
                    if (ok(post.send(report))) remove(report, incognito);
                } catch (Exception e) {
                    return;
                }
            }
        }
    }

    int waiting() {
        return written().size() + unwritten.size();
    }

    private static boolean ok(int status) {
        return status >= 200 && status < 300;
    }

    private List<String> written() {
        List<String> all = new ArrayList<>();
        for (String line : store.load().split("\n")) if (!line.isEmpty()) all.add(line);
        return all;
    }

    private void add(String report, boolean incognito) {
        if (incognito) {
            unwritten.add(report);
            return;
        }
        List<String> all = written();
        all.add(report);
        store.save(String.join("\n", all));
    }

    private void remove(String report, boolean incognito) {
        if (incognito) {
            unwritten.remove(report);
            return;
        }
        List<String> all = written();
        all.remove(report);
        store.save(String.join("\n", all));
    }

    /** The start of a text: at most so many bytes of UTF-8, no character cut in two. */
    static String clip(String s, int bytes) {
        int used = 0, i = 0;
        while (i < s.length()) {
            int c = s.codePointAt(i);
            int n = c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
            if (used + n > bytes) break;
            used += n;
            i += Character.charCount(c);
        }
        return s.substring(0, i);
    }

    /** Posts JSON and returns the HTTP status. A redirect isn't followed: it would arrive as a request without the report. */
    static int post(String url, String body) throws IOException {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        try {
            con.setRequestMethod("POST");
            con.setInstanceFollowRedirects(false);
            con.setConnectTimeout(10_000);
            con.setReadTimeout(15_000);
            con.setDoOutput(true);
            con.setFixedLengthStreamingMode(data.length);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            con.setRequestProperty("User-Agent", "Buddy"); // (Android's own names the phone's model)
            try (OutputStream out = con.getOutputStream()) {
                out.write(data);
            }
            return con.getResponseCode();
        } finally {
            con.disconnect();
        }
    }
}
