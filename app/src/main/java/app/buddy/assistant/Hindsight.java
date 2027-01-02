package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Memory between chats on the user's own Hindsight server (github.com/vectorize-io/hindsight), off until they turn it on in
 * Settings → Memory. Before a message of the user's goes to the agent, what the server remembers about it goes along; after
 * the answer, the turn goes to the server. Buddy's own memory notes (the Memory skill) are another thing and work as before.
 *
 * Never for an incognito chat, a notification rule's run or a scheduled one. A server that can't be reached costs a chat a
 * moment once, and the turns wait on the phone until it can.
 */
final class Hindsight {
    private static final String KEY = "hindsight_key";
    private static final int CONNECT_MS = 1_500, RECALL_MS = 4_000, SEND_MS = 20_000;
    /** After a try that didn't get through, chats don't wait for the server for so long. */
    private static final long DOWN_MS = 2 * 60_000;
    private static final int QUEUE = 300;
    private static volatile long downUntil;
    private static final ExecutorService SENDER = Executors.newSingleThreadExecutor(r -> new Thread(r, "hindsight"));
    private static final ExecutorService ASKER = Executors.newCachedThreadPool(r -> new Thread(r, "hindsight-recall"));

    private Hindsight() {
    }

    /** A file of its own: not in Buddy's settings, which a backup holds. */
    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("hindsight", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) {
        return sp(c).getBoolean("on", false) && !url(c).isEmpty();
    }

    static String url(Context c) {
        return sp(c).getString("url", "");
    }

    static String bank(Context c) {
        return sp(c).getString("bank", "buddy");
    }

    /** Each turn goes to the server once it is answered; off: only Dream saves there. */
    static boolean live(Context c) {
        return sp(c).getBoolean("live", true);
    }

    static synchronized void setLive(Context c, boolean on) {
        if (on) sp(c).edit().putBoolean("live", true).apply();
        else next(c, sp(c).edit().putBoolean("live", false)); // (what waited to be saved isn't, as in setOn)
    }

    static boolean hasKey(Context c) {
        return Secrets.has(c, KEY);
    }

    static boolean sameServer(Context c, String url) {
        return SpeechRequest.server(url).equals(SpeechRequest.server(url(c)));
    }

    /**
     * Counts up with each change of the server or the switch: what was on its way or waited for the one before isn't sent.
     * Kept on the phone together with that change, and each turn that waits has the count of its time in its name: Android may
     * end Buddy before those turns are deleted.
     */
    private static int epoch(Context c) {
        return sp(c).getInt("epoch", 0);
    }

    private static void next(Context c, SharedPreferences.Editor change) {
        change.putInt("epoch", epoch(c) + 1).apply();
        SENDER.execute(() -> tidy(c));
    }

    /** {where the memories are, the key}: together, so a key never goes to a server it isn't for. */
    private static synchronized String[] at(Context c) {
        return new String[]{HindsightWire.memories(url(c), bank(c)), Secrets.get(c, KEY)};
    }

    static synchronized void setOn(Context c, boolean on) {
        downUntil = 0;
        next(c, sp(c).edit().putBoolean("on", on)); // (what waited to be saved isn't, once the user says no)
    }

    /** key "": the saved one stays, unless the address is another server now: a key never goes to one it isn't for. */
    static synchronized void save(Context c, String url, String bank, String key) throws Exception {
        // (another path on the same computer can be another server's memories; for the key the computer counts)
        boolean other = !HindsightWire.memories(url, bank).equals(HindsightWire.memories(url(c), bank(c)));
        if (!key.isEmpty()) Secrets.put(c, KEY, key);
        else if (!sameServer(c, url)) Secrets.remove(c, KEY);
        SharedPreferences.Editor e = sp(c).edit().putString("url", url).putString("bank", bank).putBoolean("on", true);
        if (other) next(c, e); // (what waited was for the server before)
        else e.apply();
        downUntil = 0;
        synchronized (GIVEN) {
            GIVEN.clear();
        }
    }

    static synchronized void remove(Context c) {
        next(c, sp(c).edit().clear());
        Secrets.remove(c, KEY);
    }

    // ------------------------------------------------------------------ requests

    private static final class Said extends IOException {
        final int code;

        Said(int code, String words) {
            super(code + (words.isEmpty() ? "" : ": " + words));
            this.code = code;
        }
    }

    private static String request(String url, String key, String body, int wait) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        try {
            h.setInstanceFollowRedirects(false); // (the words and the key go to the address the user gave, nowhere else)
            h.setConnectTimeout(Math.max(CONNECT_MS, wait / 4));
            h.setReadTimeout(wait);
            if (key != null && !key.isEmpty()) h.setRequestProperty("Authorization", "Bearer " + key);
            if (body != null) {
                h.setRequestMethod("POST");
                h.setRequestProperty("Content-Type", "application/json");
                h.setDoOutput(true);
                try (OutputStream o = h.getOutputStream()) {
                    o.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = h.getResponseCode();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; in != null && (n = in.read(buf)) > 0; ) {
                    b.write(buf, 0, n);
                    if (b.size() > 1 << 20) throw new IOException("the answer is too long");
                }
            }
            String said = b.toString("UTF-8");
            if (code < 200 || code > 299) {
                if (key != null && key.length() >= 8) said = said.replace(key, "…");
                throw new Said(code, HindsightWire.clip(said.trim(), 200));
            }
            return said;
        } finally {
            h.disconnect();
        }
    }

    private static String now() {
        return time(System.currentTimeMillis());
    }

    private static String time(long ms) {
        return java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime()
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString();
    }

    /** Tries an address before it is saved: null when it answers and takes the key, else why not. Not on the main thread. */
    static String test(Context c, String url, String bank, String key) {
        String k = !key.isEmpty() ? key : sameServer(c, url) ? Secrets.get(c, KEY) : null;
        String root = url.replaceAll("/+$", "");
        try {
            request(root + "/health", null, null, 8_000);
            request(root + "/v1/default/banks?limit=1", k, null, 8_000);
            return null;
        } catch (Said e) {
            return e.code == 401 || e.code == 403 ? c.getString(R.string.hindsight_bad_key) : e.getMessage();
        } catch (IOException | RuntimeException e) {
            return FilePlaces.why(e instanceof Exception ? (Exception) e : new IOException(e));
        }
    }

    // ------------------------------------------------------------------ before a message

    /** The facts each chat was given already, while Buddy runs: its agent still has them. */
    private static final Map<String, Set<String>> GIVEN = new LinkedHashMap<String, Set<String>>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Set<String>> e) {
            return size() > 50;
        }
    };

    /** The chat's agent begins a conversation: it has nothing of what was given before. */
    static void anew(String chat) {
        synchronized (GIVEN) {
            GIVEN.remove(chat);
        }
    }

    /** The server will never take this very request. */
    private static boolean refused(Said e) {
        return e.code == 400 || e.code == 413 || e.code == 422;
    }

    /**
     * What goes with this message of the user's, or "" (nothing remembered, the server is slow or away). Not on the main
     * thread; a few seconds at most.
     */
    static String recall(Context c, String chat, String text, boolean lite) {
        if (!on(c) || text.trim().length() < 3 || System.currentTimeMillis() < downUntil) return "";
        String query = HindsightWire.clean(text);
        if (query.isEmpty()) return "";
        final String[] at = at(c);
        java.util.concurrent.Future<String> f = null;
        try {
            final String body = HindsightWire.recall(query, lite ? 400 : 1024, now());
            f = ASKER.submit(() -> request(at[0] + "/recall", at[1], body, RECALL_MS));
            List<HindsightWire.Fact> facts = HindsightWire.facts(f.get(RECALL_MS + CONNECT_MS, TimeUnit.MILLISECONDS)); // (a slow trickle too)
            Set<String> given = new HashSet<>();
            if (!lite) synchronized (GIVEN) {
                given = GIVEN.computeIfAbsent(chat, k -> java.util.Collections.synchronizedSet(new HashSet<>()));
            }
            String lines = HindsightWire.lines(facts, given, lite ? 1_200 : 4_000);
            return lines.isEmpty() ? "" : "\n\n[" + HindsightWire.LEAD + "]\n" + Untrusted.fenced(Untrusted.code(), Untrusted.defuse(lines));
        } catch (Exception e) {
            if (f != null) f.cancel(true);
            Throwable why = e instanceof java.util.concurrent.ExecutionException ? e.getCause() : e;
            // (404: nothing was saved in this bank yet, so the server doesn't know it)
            if (!(why instanceof Said && (refused((Said) why) || ((Said) why).code == 404))) downUntil = System.currentTimeMillis() + DOWN_MS; // (else only this one)
            android.util.Log.w("BuddyHindsight", "recall: " + e.getClass().getSimpleName());
            return "";
        }
    }

    // ------------------------------------------------------------------ after the answer

    private static File queue(Context c) {
        return new File(c.getNoBackupFilesDir(), "hindsight");
    }

    private static File[] waiting(Context c) {
        File[] l = queue(c).listFiles((d, n) -> n.endsWith(".json"));
        if (l == null) return new File[0];
        Arrays.sort(l, java.util.Comparator.comparing(File::getName));
        return l;
    }

    /** How many turns wait, without those a switch just turned off left, which are on their way out. */
    static int queued(Context c) {
        int n = 0, now = epoch(c);
        for (File f : waiting(c)) if (of(f, now)) n++;
        return n;
    }

    /** This turn waits for the server and the switch of that count (see epoch). */
    private static boolean of(File f, int epoch) {
        String[] name = f.getName().split("\\.");
        return name.length > 1 && name[1].equals(String.valueOf(epoch));
    }

    /** A turn of this chat is over: it goes to the server, now or once that can be reached. */
    static void turn(Context c, String chat, List<String> user, String answer) {
        if (!on(c) || !live(c)) return;
        final Context app = c.getApplicationContext();
        final String when = now();
        final int mine = epoch(app);
        SENDER.execute(() -> {
            String text = HindsightWire.turn(user, answer);
            if (text.isEmpty() || !on(app) || mine != epoch(app) || GONE.contains(safe(chat))) return;
            try {
                String id = UUID.randomUUID().toString();
                keep(app, chat, mine, HindsightWire.retain(id, text, when, "A chat of the user's with Buddy, their phone's assistant"));
            } catch (Exception e) {
                android.util.Log.w("BuddyHindsight", "keep: " + e.getClass().getSimpleName());
            }
            send(app);
        });
    }

    private static void keep(Context c, String chat, int mine, String body) throws IOException {
        File d = queue(c);
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("no folder");
        File[] l = waiting(c);
        for (int i = 0; i <= l.length - QUEUE; i++) //noinspection ResultOfMethodCallIgnored
            l[i].delete(); // (a server away for weeks: the oldest go)
        File tmp = new File(d, "new.tmp"), to = new File(d, System.currentTimeMillis() + "-" + System.nanoTime() % 1_000_000 + "." + mine + "." + safe(chat) + ".json");
        java.nio.file.Files.write(tmp.toPath(), body.getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(to)) throw new IOException("not written");
    }

    private static String safe(String chat) {
        return chat.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    /** What waits goes to the server, oldest first, until one doesn't get through. (SENDER's thread.) */
    private static void send(Context c) {
        tidy(c);
        final int mine = epoch(c);
        for (File f : waiting(c)) {
            String[] at = at(c);
            if (!on(c) || mine != epoch(c)) return;
            String[] name = f.getName().split("\\.");
            if (name.length > 2 && GONE.contains(name[2])) continue; // (deleted below)
            try {
                request(at[0], at[1], new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), SEND_MS);
            } catch (Said e) {
                // (it will never take this one: gone. A wrong key, a busy or broken server: later)
                if (!refused(e)) return;
            } catch (IOException e) {
                return;
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Buddy starts: what waits is tried. (Each answered turn tries it too.) */
    static void flush(Context c) {
        final Context app = c.getApplicationContext();
        SENDER.execute(() -> send(app)); // (off: what a switch turned off left is deleted)
    }

    /** Chats deleted or made incognito while the sender works: it leaves theirs out from that moment on. */
    private static final Set<String> GONE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** This chat is deleted, or incognito now: nothing of it that still waits is sent. */
    static void forget(Context c, String chat) {
        final Context app = c.getApplicationContext();
        GONE.add(safe(chat));
        SENDER.execute(() -> {
            for (File f : waiting(app)) if (f.getName().endsWith("." + safe(chat) + ".json")) //noinspection ResultOfMethodCallIgnored
                f.delete();
            GONE.remove(safe(chat));
        });
    }

    /** What waited for a server or a switch before the ones now is deleted. (SENDER's thread.) */
    private static void tidy(Context c) {
        int now = epoch(c);
        for (File f : waiting(c)) if (!of(f, now)) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    /**
     * Saves a message of the user's now (Dream's pick): false when the server can't be reached or doesn't take it. Its id
     * comes from its words: one that got there though the answer didn't is kept once when it is sent again. at: when the
     * user wrote it, as in Sessions.Msg.at ("tomorrow" in it is the day after that).
     */
    static boolean save(Context c, String words, long at) {
        if (!on(c)) return false;
        try {
            String[] to = at(c);
            String id = UUID.nameUUIDFromBytes((to[0] + "\n" + words).getBytes(StandardCharsets.UTF_8)).toString();
            request(to[0], to[1], HindsightWire.retain(id, "User: " + words, time(Math.abs(at)),
                    "What the user wrote about themselves in an earlier chat with Buddy, their phone's assistant. It may be a request, or a text of someone else's to work on"
                            + (at < 0 ? ". When they wrote it isn't known: at the time given, or any time before it" : "")), SEND_MS);
            return true;
        } catch (Exception e) {
            android.util.Log.w("BuddyHindsight", "save: " + e.getClass().getSimpleName());
            return false;
        }
    }
}
