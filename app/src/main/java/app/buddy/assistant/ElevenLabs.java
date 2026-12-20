package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replies read aloud with an ElevenLabs voice (issue #98: Claude's own voice isn't offered to other apps), from the
 * user's own ElevenLabs account. Signing in runs ElevenLabs' own command-line tool in Buddy's Linux (its "onboard init",
 * made for this: the user approves on ElevenLabs' page, and it creates an API key); Buddy then keeps that key in its
 * encrypted store and deletes the tool's copy, so no agent can read it. A key can also be pasted.
 */
final class ElevenLabs {
    private ElevenLabs() {
    }

    private static final String KEY = "elevenlabs_key";
    private static final String API = "https://api.elevenlabs.io";
    /** Fast, made for reading as it comes, and multilingual (32 languages). */
    private static final String MODEL = "eleven_flash_v2_5";
    /** The tool's version, pinned: what was looked at is what runs. */
    private static final String CLI_VERSION = "1.14.2";
    private static final String DIR = "/root/.buddy/elevenlabs";
    private static final Handler main = new Handler(Looper.getMainLooper());

    static boolean signedIn(Context c) {
        return Secrets.has(c, KEY);
    }

    static void saveKey(Context c, String key) throws Exception {
        Secrets.put(c, KEY, key.trim());
        Prefs.setElevenVoice(c, "", "");
    }

    static void signOut(Context c) {
        Secrets.remove(c, KEY);
        Prefs.setElevenVoice(c, "", "");
        stop();
    }

    // ------------------------------------------------------------------ signing in

    interface Done {
        /** null: signed in; else what went wrong, as it was said. */
        void done(String error);
    }

    private static volatile Process signing;
    /** A sign-in under way, from the tap on (its process starts a moment later). */
    private static final java.util.concurrent.atomic.AtomicBoolean busySigning = new java.util.concurrent.atomic.AtomicBoolean();

    static boolean signingIn() {
        return busySigning.get();
    }

    static void cancelSignIn() {
        Process p = signing;
        if (p != null) p.destroyForcibly();
    }

    /** ElevenLabs' tool signs in and makes a key; its approval page opens on the user's screen. Not the main thread. */
    /**
     * Until when a key on the clipboard is taken as this sign-in's: ElevenLabs' approval page copies the new key to the
     * clipboard for its tool to read, and the tool in Buddy's Linux can't reach the phone's ("You're signed in, but no
     * key reached this command"); Buddy takes it from there when the user comes back, and clears it as the tool would.
     */
    private static volatile long clipboardUntil;
    /** The whole clip, an ElevenLabs key ("sk_" then letters and digits): not part of another service's ("gsk_…"). */
    private static final Pattern KEY_SHAPE = Pattern.compile("sk_[A-Za-z0-9]{24,}");

    /** A sign-in starts: a key the approval page copied (now, or a try before) is this sign-in's. */
    static void expectKey() {
        clipboardUntil = System.currentTimeMillis() + 20 * 60_000;
    }

    /** The sign-in is over without a key (the user saw why, or cancelled): a key copied later isn't taken. */
    static void stopExpecting() {
        clipboardUntil = 0;
    }

    static boolean awaitingKey() {
        return !signedIn(BuddyApp.context()) && System.currentTimeMillis() < clipboardUntil;
    }

    /** The new key from the clipboard, if it's there (only while Buddy is in front: Android allows no other). */
    static boolean takeFromClipboard(Context c) {
        if (!awaitingKey()) return false;
        android.content.ClipboardManager cm = c.getSystemService(android.content.ClipboardManager.class);
        android.content.ClipData clip = cm == null ? null : cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return false;
        CharSequence t = clip.getItemAt(0).getText();
        String s = t == null ? "" : t.toString().trim();
        Matcher km = KEY_SHAPE.matcher(s);
        if (!km.matches()) return false;
        try {
            saveKey(c, s);
        } catch (Exception e) {
            return false;
        }
        try {
            cm.clearPrimaryClip(); // (as ElevenLabs' own tool does once it has the key)
        } catch (Exception ignored) {
        }
        try { // where clearing doesn't take (it didn't on a OnePlus 12), an empty text takes the key's place
            android.content.ClipData t2 = cm.getPrimaryClip();
            CharSequence left = t2 == null || t2.getItemCount() == 0 ? null : t2.getItemAt(0).getText();
            if (left != null && KEY_SHAPE.matcher(left.toString().trim()).matches()) {
                android.content.ClipData empty = android.content.ClipData.newPlainText("", "");
                android.os.PersistableBundle x = new android.os.PersistableBundle();
                x.putBoolean("android.content.extra.IS_SENSITIVE", true); // (kept out of the clipboard's preview)
                empty.getDescription().setExtras(x);
                cm.setPrimaryClip(empty);
            }
        } catch (Exception ignored) {
        }
        clipboardUntil = 0;
        cancelSignIn();
        return true;
    }

    /** The tap on Sign in, on the main thread: false when one is under way already (a second tap does nothing). */
    static boolean begin() {
        return busySigning.compareAndSet(false, true);
    }

    /** After begin(): the sign-in itself. Not the main thread. */
    static String signIn(Context c) {
        busySigning.set(true);
        try {
            return signInNow(c);
        } finally {
            busySigning.set(false);
        }
    }

    private static String signInNow(Context c) {
        clipboardUntil = System.currentTimeMillis() + 20 * 60_000;
        File host = new File(Linux.root(c), DIR.substring(1) + "/run/key.env");
        String out;
        try {
            // the tool itself (its binary for this phone's processor), once; then its sign-in, with the link printed
            String script = "set -e; mkdir -p " + DIR + "/run; cd " + DIR + "; case $(uname -m) in aarch64|arm64) a=arm64;; *) a=x64;; esac; "
                    + "b=" + DIR + "/node_modules/@elevenlabs/cli-linux-$a/elevenlabs; "
                    + "if [ ! -x \"$b\" ] || ! grep -q '\"version\": *\"" + CLI_VERSION + "\"' " + DIR + "/node_modules/@elevenlabs/cli-linux-$a/package.json 2>/dev/null; then "
                    + "npm install --no-save --no-package-lock --ignore-scripts --prefix " + DIR + " @elevenlabs/cli-linux-$a@" + CLI_VERSION + " >" + DIR + "/npm.log 2>&1 "
                    + "|| { tail -5 " + DIR + "/npm.log; exit 1; }; fi; "
                    // (the tool takes a Linux without DISPLAY for a remote machine that no browser can reach, and gives up on
                    // the approval page; the phone's browser does reach it, on localhost, where the page hands it the key)
                    + "cd run; rm -f key.env; export DISPLAY=:0; exec \"$b\" onboard init --no-browser --env-path " + DIR + "/run/key.env";
            Process p = Linux.builder(c, "/bin/sh", "-c", script).start();
            signing = p;
            p.getOutputStream().close();
            StringBuilder said = new StringBuilder();
            boolean opened = false;
            Pattern link = Pattern.compile("https://[^\\s\"'\\\\<>]+"); // (its lines are JSON: the address ends at a quote)
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    said.append(line).append('\n');
                    if (said.length() > 8000) said.delete(0, said.length() - 8000);
                    Matcher m = link.matcher(line.replace("\\u0026", "&").replace("\\/", "/")); // (JSON's escapes)
                    if (!opened && m.find()) { // the approval page, on ElevenLabs' site
                        String url = m.group().replaceAll("[)>.,]+$", "");
                        if (Uri.parse(url).getHost() != null && Uri.parse(url).getHost().endsWith("elevenlabs.io")) {
                            opened = true;
                            Background.startOnUserScreen(c, new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        }
                    }
                }
            }
            if (!p.waitFor(20, TimeUnit.MINUTES)) p.destroyForcibly();
            out = said.toString().trim();
            // the approval page was used and the tool is done: Buddy's Voice settings come back to the front by
            // themselves (the user isn't left on the browser's "You're signed in"), where the key the page copied is
            // taken from the clipboard
            if (opened && signing == p) {
                try {
                    Background.startOnUserScreen(c, new Intent(c, SetupActivity.class).putExtra("page", "voice")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        } finally {
            signing = null;
        }
        String key = null;
        try {
            if (host.isFile()) {
                for (String l : new String(java.nio.file.Files.readAllBytes(host.toPath()), StandardCharsets.UTF_8).split("\n")) {
                    l = l.trim();
                    if (l.startsWith("ELEVENLABS_API_KEY=")) key = l.substring(19).trim().replaceAll("^[\"']|[\"']$", "");
                }
            }
        } catch (Exception ignored) {
        } finally {
            host.delete(); // (the key lives in Buddy's encrypted store only)
        }
        if (key == null || key.isEmpty()) {
            if (signedIn(c)) return null; // (taken from the clipboard meanwhile)
        }
        if (key == null || key.isEmpty()) return out.isEmpty() ? "ElevenLabs' sign-in ended without a key." : toolSaid(out);
        try {
            saveKey(c, key);
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
        clipboardUntil = 0;
        return null;
    }

    /** What the tool said last, in its own words (its "say" in a JSON line), else all it printed. */
    private static String toolSaid(String out) {
        String[] lines = out.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String l = lines[i].trim();
            if (!l.startsWith("{")) continue;
            try {
                String say = new JSONObject(l).optString("say");
                if (!say.isEmpty()) return say;
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ voices

    /** The account's voices: {id, name}. Not the main thread. */
    static List<String[]> voices(Context c) throws Exception {
        JSONObject r = new JSONObject(new String(request(c, "GET", "/v1/voices", null), StandardCharsets.UTF_8));
        JSONArray a = r.optJSONArray("voices");
        List<String[]> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject v = a.getJSONObject(i);
            out.add(new String[]{v.optString("voice_id"), v.optString("name")});
        }
        return out;
    }

    private static byte[] request(Context c, String method, String path, JSONObject body) throws Exception {
        String key = Secrets.get(c, KEY);
        if (key == null) throw new Exception("not signed in to ElevenLabs");
        HttpURLConnection h = (HttpURLConnection) new URL(API + path).openConnection();
        h.setRequestMethod(method);
        h.setConnectTimeout(15_000);
        h.setReadTimeout(60_000);
        h.setRequestProperty("xi-api-key", key);
        if (body != null) {
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = h.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = h.getResponseCode();
        try (InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream()) {
            byte[] data = in == null ? new byte[0] : readAll(in);
            if (code >= 400) { // ElevenLabs' own words, as it said them
                String said = new String(data, StandardCharsets.UTF_8).trim();
                try {
                    JSONObject d = new JSONObject(said).optJSONObject("detail");
                    if (d != null && !d.optString("message").isEmpty()) said = d.optString("message");
                } catch (Exception ignored) {
                }
                throw new Exception("ElevenLabs " + code + ": " + (said.length() > 400 ? said.substring(0, 400) + "…" : said));
            }
            return data;
        } finally {
            h.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        return b.toByteArray();
    }

    // ------------------------------------------------------------------ speaking

    /** A reading: its text, what reads it if this voice can't, and the stop count it was asked under (generation). */
    private static final class Reading {
        final String text;
        final CodexSpeech.Fallback fallback;
        final int gen;

        Reading(String text, CodexSpeech.Fallback fallback, int gen) {
            this.text = text;
            this.fallback = fallback;
            this.gen = gen;
        }
    }

    private static final LinkedBlockingQueue<Reading> queue = new LinkedBlockingQueue<>();
    private static Thread worker;
    private static volatile MediaPlayer player;
    private static volatile boolean busy;
    private static volatile int generation;

    static boolean active() {
        return busy || !queue.isEmpty();
    }

    /** Read aloud in the chosen voice; what can't be (an error) goes to the fallback, with ElevenLabs' error shown. */
    static synchronized void speak(Context c, String text, CodexSpeech.Fallback fallback) {
        final Context app = c.getApplicationContext();
        queue.add(new Reading(text, fallback, generation));
        if (worker != null) return; // (it reads this too: it ends only under this lock, with nothing left)
        worker = new Thread(() -> {
            while (true) {
                Reading r = queue.poll();
                if (r == null) {
                    synchronized (ElevenLabs.class) {
                        if (queue.isEmpty()) {
                            worker = null;
                            return;
                        }
                    }
                    continue;
                }
                final String t = r.text;
                final int gen = r.gen;
                if (gen != generation) continue; // (asked before a Stop)
                busy = true;
                try {
                    String voice = Prefs.elevenVoiceId(app);
                    if (voice.isEmpty()) {
                        List<String[]> vs = voices(app);
                        if (vs.isEmpty()) throw new Exception("this ElevenLabs account has no voices");
                        voice = vs.get(0)[0];
                        Prefs.setElevenVoice(app, vs.get(0)[0], vs.get(0)[1]);
                    }
                    byte[] mp3 = request(app, "POST", "/v1/text-to-speech/" + Uri.encode(voice) + "?output_format=mp3_44100_128",
                            new JSONObject().put("text", t).put("model_id", MODEL));
                    if (gen != generation) continue; // stopped meanwhile
                    File f = new File(app.getCacheDir(), "elevenlabs.mp3");
                    try (FileOutputStream o = new FileOutputStream(f)) {
                        o.write(mp3);
                    }
                    play(f, gen);
                } catch (Exception e) {
                    final String why = e.getMessage(), said = t;
                    if (gen != generation) continue;
                    main.post(() -> {
                        if (gen != generation) return; // (stopped while this waited its turn: not read after all)
                        android.widget.Toast.makeText(app, app.getString(R.string.voice_elevenlabs_failed, why),
                                android.widget.Toast.LENGTH_LONG).show();
                        if (r.fallback != null) r.fallback.say(said);
                    });
                } finally {
                    busy = false;
                }
            }
        }, "elevenlabs-speech");
        worker.start();
    }

    /** Plays it and waits until it has been heard (or stopped). */
    private static void play(File f, int gen) throws Exception {
        final Object done = new Object();
        final boolean[] over = {false};
        main.post(() -> {
            try {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                mp.setDataSource(f.getAbsolutePath());
                mp.setOnCompletionListener(m -> finish(m, done, over));
                mp.setOnErrorListener((m, what, extra) -> {
                    finish(m, done, over);
                    return true;
                });
                mp.prepare();
                if (gen != generation) {
                    finish(mp, done, over);
                    return;
                }
                player = mp;
                mp.start();
            } catch (Exception e) {
                synchronized (done) {
                    over[0] = true;
                    done.notifyAll();
                }
            }
        });
        synchronized (done) {
            while (!over[0] && gen == generation) done.wait(500);
        }
    }

    private static void finish(MediaPlayer m, Object done, boolean[] over) {
        try {
            m.release();
        } catch (Exception ignored) {
        }
        if (player == m) player = null;
        synchronized (done) {
            over[0] = true;
            done.notifyAll();
        }
    }

    static void stop() {
        queue.clear();
        generation++;
        main.post(() -> {
            MediaPlayer p = player;
            player = null;
            if (p != null) try {
                p.stop();
                p.release();
            } catch (Exception ignored) {
            }
        });
    }
}
