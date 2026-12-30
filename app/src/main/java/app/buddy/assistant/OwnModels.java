package app.buddy.assistant;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.PowerManager;
import android.text.format.Formatter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * Models the user adds (issue #190), from a GGUF file on the phone or with a link to Hugging Face. Of a file Buddy makes a
 * copy among its own models, as the engine is another process and can't open a file of another app; what a link leads to
 * (HfLink) is downloaded there as Buddy's own are, and is in the list from the start, so a download that stopped can go on
 * or be removed. From there on it is a model like those of OnPhone's list, run by the same engine. Which ones there are is
 * kept in Buddy's own settings, not in its Linux, where agents could write it. What is in the file is Gguf's to say.
 * Not in Buddy Code, which has no engine for them (Edition.DOWNLOADED_NATIVE).
 */
final class OwnModels {
    /** OnPhonePanel's name for the file on its way in, until it has an id. */
    static final String NEW = "own";
    private static final String KEY = "own_models";
    /** Room left on the phone after the copy, as after a download. */
    private static final long SPARE = 500L << 20;
    /** A file's header is within its first bytes: real ones are 6 to 16 MB. */
    private static final long HEADER = 64L << 20;

    /** The added ones; replaced as a whole, as several threads read it. */
    private static volatile List<OnPhone.Model> list;
    /** The one being copied (null: none), and how much of it is here. */
    static volatile OnPhone.Model coming;
    static volatile long copied;
    /** The app it comes from, and what tells that app that nobody waits for the file any more. */
    private static volatile OtherApp from;
    private static volatile CancellationSignal unwanted;

    private OwnModels() {
    }

    static List<OnPhone.Model> list() {
        List<OnPhone.Model> now = list;
        if (now != null) return now;
        Context c = BuddyApp.context();
        if (c == null || !Edition.DOWNLOADED_NATIVE) return Collections.emptyList();
        synchronized (OwnModels.class) {
            List<OnPhone.Model> l = new ArrayList<>();
            JSONArray a = saved(c);
            long ram = OnPhone.ram(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                // (its context is worked out each time: another rule in a later Buddy goes for the ones added before too)
                if (o == null) continue;
                int context = Gguf.context(o.optLong("trained"), o.optLong("per_token"), o.optLong("size"), ram);
                JSONArray p = o.optJSONArray("parts");
                String[] parts = new String[p == null ? 0 : p.length()];
                for (int j = 0; j < parts.length; j++) parts[j] = p.optString(j);
                OnPhone.Model m = o.has("url") ? new OnPhone.Model(o.optString("id"), o.optString("name"), o.optString("file"), o.optString("url"),
                        o.optLong("size"), o.optString("sha256"), o.optString("license"), context, parts)
                        : new OnPhone.Model(o.optString("id"), o.optString("name"), o.optLong("size"), o.optString("sha256"), context);
                m.ready = o.optBoolean("ready", true);
                l.add(m);
            }
            return list = Collections.unmodifiableList(l);
        }
    }

    private static JSONArray saved(Context c) {
        try {
            return new JSONArray(OnPhone.sp(c).getString(KEY, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    /** Takes one out of the list, or puts one in (null: none); an entry whose file is gone leaves with it. */
    private static synchronized void change(Context c, String out, JSONObject in) {
        JSONArray was = saved(c), a = new JSONArray();
        for (int i = 0; i < was.length(); i++) {
            JSONObject o = was.optJSONObject(i);
            if (o != null && !o.optString("id").equals(out) && there(c, o.optString("id"), o.optString("url"))) a.put(o);
        }
        if (in != null) a.put(in);
        android.content.SharedPreferences.Editor e = OnPhone.sp(c).edit().putString(KEY, a.toString());
        if (in != null) e.commit(); // (written before the file is in its place: see add)
        else e.apply();
        list = null;
    }

    /**
     * False only when its file is known to be gone, as an entry that leaves the list doesn't come back. A read error doesn't
     * say so, nor does a missing Linux: a new one gets the home folder of the last, with the models (Linux.install). One
     * with a link stays: it can be downloaded (again).
     */
    private static boolean there(Context c, String id, String url) {
        if (!url.isEmpty()) return true;
        OnPhone.Model m = coming;
        if (m != null && m.id.equals(id)) return true; // (its file is about to be)
        if (!Linux.installed(c)) return true;
        try {
            return !Files.notExists(LinuxPath.file(Linux.root(c), OnPhone.DIR + "/models/" + id + ".gguf").toPath());
        } catch (IOException e) { // (a link in the way: not to tell)
            return true;
        }
    }

    static void remove(Context c, String id) {
        change(c, id, null);
    }

    /** A file was picked: from here on it has its row, with Cancel, however long the other app takes. Then call add. */
    static void expect() {
        copied = 0;
        from = new OtherApp();
        unwanted = new CancellationSignal();
        coming = new OnPhone.Model(NEW, Gguf.title(null), 0, "", 0); // (its name is still to be asked)
    }

    /** Ends the copy at once, whatever the other app does. */
    static void cancel() {
        OtherApp app = from;
        CancellationSignal s = unwanted;
        if (app != null) app.close();
        if (s != null) s.cancel();
    }

    /**
     * Copies the picked file and lists it. Null when it is there, OnPhone.CANCELLED, or why not, in words (the file's name
     * first). The picker's leave to read it lasts as long as its stream: call at once. Not on the main thread.
     */
    static String add(Context c, Uri u) {
        final String[] file = {null};
        String err = add(c, u, file);
        return err == null || OnPhone.CANCELLED.equals(err) ? err : Gguf.title(file[0]) + "\n" + err;
    }

    private static String add(Context c, Uri u, String[] called) {
        final String[] why = {null};
        // (the screen may go off during a long copy: the CPU stays up until it ends)
        PowerManager.WakeLock wake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buddy:own-model");
        try (OtherApp app = from) {
            Object[] about = app.ask(() -> LinuxFiles.about(c, u));
            final String file = called[0] = (String) about[0];
            final long size = Math.max(0, Math.min((Long) about[1], 1L << 50)); // (the other app can say anything)
            coming = new OnPhone.Model(NEW, Gguf.title(file), size, "", 0);
            final CancellationSignal s = unwanted;
            InputStream in = app.open(() -> { // (as openInputStream, which takes no signal)
                AssetFileDescriptor f = c.getContentResolver().openAssetFileDescriptor(u, "r", s);
                return f == null ? null : f.createInputStream();
            });
            if (in == null) return c.getString(R.string.attach_cant_open, Gguf.title(file));
            synchronized (OnPhone.DOWNLOADS) {
                sweep(c);
                final File root = Linux.root(c), models = LinuxPath.folder(root, OnPhone.DIR + "/models");
                final String id = freeId(models, file, 1), name = freeName(file);
                coming = new OnPhone.Model(id, name, size, "", 0);
                OnPhonePanel.busy = id;
                long need = size + (OnPhone.engineReady(c) ? 0 : 300L << 20) + SPARE, room = models.getUsableSpace();
                if (room < need) return noRoom(c, need, room);
                wake.acquire(12L * 3600 * 1000);
                // (written beside its place and put there whole: LinuxPath)
                LinuxPath.write(root, OnPhone.DIR + "/models/" + id + ".gguf", out -> {
                    long[] looked = {0};
                    Gguf g = Gguf.take(in, out, size, n -> {
                        copied = n;
                        if (n - looked[0] < 64L << 20) return;
                        looked[0] = n; // (the size is what the other app said, if it did: never until the phone is full)
                        long left = models.getUsableSpace();
                        if (left >= SPARE) return;
                        why[0] = noRoom(c, Math.max(size, n) + SPARE, n + left);
                        throw new CancellationException();
                    });
                    for (OnPhone.Model m : OnPhone.downloaded(c)) {
                        if (m.parts.length > 0 || !m.sha256.equals(g.sha256)) continue;
                        why[0] = c.getString(R.string.onphone_add_same, m.name);
                        throw new CancellationException();
                    }
                    // listed before it is in its place: closed in between, Buddy has an entry without a file, which shows
                    // nowhere, and not a file of gigabytes that nobody knows of
                    try {
                        change(c, id, new JSONObject().put("id", id).put("name", name).put("size", g.size).put("sha256", g.sha256)
                                .put("trained", g.trained).put("per_token", g.perToken));
                    } catch (JSONException e) {
                        throw new IOException(e);
                    }
                }, 0600);
                coming = null; // (what Cancel stops from here on is the engine's download)
                OnPhone.sync(c);
                // (it was asked about with the file; without it, the first chat fetches it)
                if (!OnPhone.engineReady(c)) OnPhone.getEngine(c, true, null);
                return null;
            }
        } catch (Gguf.Refused e) {
            return said(c, e);
        } catch (CancellationException e) {
            return why[0] != null ? why[0] : OnPhone.CANCELLED;
        } catch (Exception e) { // (the file went away, or can't be written: in the system's words)
            return c.getString(R.string.onphone_failed, FilePlaces.why(e));
        } finally {
            coming = null;
            if (wake.isHeld()) wake.release();
        }
    }

    /** An id for a model of that many files that no other one has, nor the names of its files. */
    private static String freeId(File models, String file, int parts) {
        java.util.Set<String> taken = new java.util.HashSet<>();
        for (OnPhone.Model m : OnPhone.all()) if (m != coming) taken.addAll(m.files());
        return Gguf.id(file, id -> {
            if (OnPhone.model(id) != null) return true;
            for (int i = 1; i <= parts; i++) if (taken.contains(Gguf.file(id, i, parts)) || new File(models, Gguf.file(id, i, parts)).exists()) return true;
            return false;
        });
    }

    private static String freeName(String file) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (OnPhone.Model m : OnPhone.all()) if (m != coming) names.add(m.name);
        String title = Gguf.title(file), free = title;
        for (int i = 2; names.contains(free); i++) free = title + " (" + i + ")";
        return free;
    }

    // ------------------------------------------------------------------ with a link

    /** The model in the list that is the same as this one (null: none), so it isn't downloaded twice. */
    static OnPhone.Model same(Context c, HfLink.Entry e) {
        for (OnPhone.Model m : OnPhone.all()) if (OnPhone.offered(c, m) && m.sha256.equals(e.parts.get(0)[0])) return m;
        return null;
    }

    /** What such a one becomes here: a model that isn't ready, and is in the list once it is kept. */
    static OnPhone.Model of(Context c, HfLink.Found found, HfLink.Entry e) {
        final int n = e.parts.size();
        String id = freeId(new File(Linux.root(c), OnPhone.DIR + "/models"), e.file, n);
        String[] parts = new String[n - 1];
        for (int i = 1; i < n; i++) parts[i - 1] = Gguf.file(id, i + 1, n) + " " + String.join(" ", e.parts.get(i));
        OnPhone.Model m = new OnPhone.Model(id, freeName(e.file), Gguf.file(id, 1, n), e.parts.get(0)[1], e.size, e.parts.get(0)[0],
                found.license, 0, parts);
        m.ready = false;
        return m;
    }

    /** Puts it in the list, as its download begins. */
    static void keep(Context c, OnPhone.Model m) {
        change(c, null, entry(m, null, m.size));
    }

    /** read: what its header says (null: not read yet, so it isn't ready). */
    private static JSONObject entry(OnPhone.Model m, Gguf read, long size) {
        try {
            JSONObject o = new JSONObject().put("id", m.id).put("name", m.name).put("file", m.file).put("url", m.url).put("size", size)
                    .put("sha256", m.sha256).put("license", m.license).put("parts", new JSONArray(java.util.Arrays.asList(m.parts)))
                    .put("ready", read != null);
            return read == null ? o : o.put("trained", read.trained).put("per_token", read.perToken);
        } catch (JSONException e) { // (texts and numbers: all of them can be put)
            throw new IllegalStateException(e);
        }
    }

    /**
     * What the headers say once a download is over. err null: all of it is here, and with nothing wrong in it the model is
     * ready. Else it stopped (err says why), perhaps because of what watch saw. Null, or why not, in words: a model that
     * isn't taken is gone again, from the list too.
     */
    static String look(Context c, OnPhone.Model m, String err) {
        try {
            if (err != null) {
                begun(c, m);
                return err;
            }
            Gguf first = null;
            long size = 0;
            List<String> files = m.files();
            for (int i = 0; i < files.size(); i++) {
                String path = OnPhone.DIR + "/models/" + files.get(i);
                long n = LinuxPath.file(Linux.root(c), path).length();
                try (InputStream in = LinuxPath.open(Linux.root(c), path)) {
                    Gguf g = Gguf.read(in, n, i + 1, files.size());
                    if (i == 0) first = g;
                }
                size += n;
            }
            change(c, m.id, entry(m, first, size));
            m.ready = true;
            return null;
        } catch (Gguf.Refused e) {
            OnPhone.delete(c, m);
            return said(c, e);
        } catch (IOException e) {
            return err != null ? err : FilePlaces.why(e);
        }
    }

    /**
     * Ends this download as soon as its first bytes say that it isn't a model to chat with, and not after gigabytes of it:
     * look then says why.
     */
    static void watch(Context c, OnPhone.Model m, Process p) {
        new Thread(() -> {
            try {
                File whole = LinuxPath.file(Linux.root(c), OnPhone.DIR + "/models/" + m.file), part = new File(whole.getPath() + ".part");
                while (p.isAlive() && !whole.isFile() && part.length() < HEADER) Thread.sleep(1000);
                begun(c, m);
            } catch (Gguf.Refused e) {
                if (p.isAlive()) Linux.stop(p);
            } catch (IOException | InterruptedException ignored) { // (look reads it again)
            }
        }, "own-model-look").start();
    }

    /** Reads the header as far as the download has come. Throws Refused for what is wrong for sure (Gguf.begun). */
    private static void begun(Context c, OnPhone.Model m) throws IOException {
        String path = OnPhone.DIR + "/models/" + m.file;
        if (!LinuxPath.file(Linux.root(c), path).isFile()) path += ".part";
        if (LinuxPath.file(Linux.root(c), path).length() < 1 << 20) return;
        try (InputStream in = LinuxPath.open(Linux.root(c), path)) {
            Gguf.begun(in, m.files().size());
        }
    }

    /** Why a link gives no list of files, in words. */
    static String said(Context c, HfLink.Refused e) {
        return c.getString(e.why == HfLink.No.NONE ? R.string.onphone_link_none : e.why == HfLink.No.GATED ? R.string.onphone_link_gated
                : e.why == HfLink.No.EXTRA ? R.string.onphone_add_extra : R.string.onphone_link_no_files);
    }

    // ------------------------------------------------------------------

    private static String noRoom(Context c, long need, long free) {
        return c.getString(R.string.onphone_no_space, Formatter.formatShortFileSize(c, need), Formatter.formatShortFileSize(c, free));
    }

    private static String said(Context c, Gguf.Refused e) {
        switch (e.why) {
            case NOT_GGUF: return c.getString(R.string.onphone_add_not_gguf);
            case PART: return c.getString(R.string.onphone_add_part);
            case EXTRA: return c.getString(R.string.onphone_add_extra);
            case NO_CHAT: return c.getString(R.string.onphone_add_no_chat);
            case SMALL: return c.getString(R.string.onphone_add_small, Models.tokens(e.trained), Models.tokens(Gguf.MIN_CONTEXT));
            default: return c.getString(R.string.onphone_add_damaged);
        }
    }

    /**
     * Removes what a copy left that Buddy was closed in the middle of (gigabytes, perhaps), and entries without a file.
     * Call holding OnPhone.DOWNLOADS.
     */
    private static void sweep(Context c) {
        try {
            File[] left = LinuxPath.file(Linux.root(c), OnPhone.DIR + "/models").listFiles((d, n) -> n.startsWith("." + Gguf.OWN)
                    && n.endsWith(".gguf.buddy-tmp")); // (LinuxPath's name for a file it is writing)
            if (left != null) for (File f : left) f.delete();
        } catch (IOException ignored) { // (a link in the folder's place)
        }
        for (OnPhone.Model m : list()) {
            if (there(c, m.id, m.url)) continue;
            change(c, null, null); // (all whose file is gone, so its name is free again)
            break;
        }
    }

    /** At Buddy's start (off the main thread). */
    static void start(Context c) {
        if (!Edition.DOWNLOADED_NATIVE) return;
        synchronized (OnPhone.DOWNLOADS) {
            sweep(c);
        }
    }
}
