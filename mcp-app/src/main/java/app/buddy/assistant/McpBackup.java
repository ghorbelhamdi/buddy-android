package app.buddy.assistant;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * What the user set up in Buddy MCP as a file, and back: the apps' modes, the buttons that always or never ask, and the
 * routines. A backup of the full Buddy has these too, and nothing else of it is read. Never in the file: which app may
 * use the screen, and what agents did. A file can come from anyone, so what in it would let agents do more than now is
 * told apart (Plan), and the caller asks about it.
 */
final class McpBackup {
    private static final String MARK = "buddy_mcp_settings";
    /** The most that is read: of a file of this app's, of one part of a backup, and of the parts that come before it. */
    private static final int MAX_FILE = 8 << 20, MAX_PART = 4 << 20, MAX_SKIPPED = 64 << 20;
    private static final int MAX_LABEL = 200;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*");

    private McpBackup() {
    }

    /** What a file holds. */
    static final class Settings {
        /** Package → "trust", "smart" or "hard". */
        final Map<String, String> modes = new TreeMap<>();
        final List<Guard.Rule> ask = new ArrayList<>(), never = new ArrayList<>();
        final List<JSONObject> routines = new ArrayList<>();
    }

    // ------------------------------------------------------------------ export

    /** Writes the file to Downloads/Buddy and returns its name. */
    static String export(Context c) throws IOException, JSONException {
        JSONObject modes = new JSONObject();
        for (Map.Entry<String, String> e : Prefs.appSafetyAll(c).entrySet()) modes.put(e.getKey(), e.getValue());
        JSONArray routines = new JSONArray();
        for (JSONObject r : Routines.all(c)) // (without when it ran)
            routines.put(new JSONObject().put("name", r.optString("name")).put("about", r.optString("about")).put("steps", r.optJSONArray("steps")));
        byte[] file = new JSONObject().put(MARK, 1).put("version", BuildInfo.VERSION).put("apps", modes)
                .put("always_ask", json(Guard.rules(c, "ask"))).put("never_ask", json(Guard.rules(c, "allow")))
                .put("routines", routines).toString(2).getBytes(StandardCharsets.UTF_8);
        String name = "buddy-mcp-settings-" + new SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.ROOT).format(new Date()) + ".json";
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Buddy");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
        Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new IOException("Couldn't write to Downloads.");
        try (OutputStream o = c.getContentResolver().openOutputStream(u)) {
            if (o == null) throw new IOException("Couldn't write to Downloads.");
            o.write(file);
        }
        return name;
    }

    private static JSONArray json(List<Guard.Rule> rules) throws JSONException {
        JSONArray a = new JSONArray();
        for (Guard.Rule r : rules) a.put(r.json());
        return a;
    }

    // ------------------------------------------------------------------ reading a file

    /** What is in a file of this app's or in a full Buddy's backup; null when it is neither. */
    static Settings read(InputStream file) throws Exception {
        BufferedInputStream in = new BufferedInputStream(file);
        in.mark(2);
        boolean zip = in.read() == 'P' && in.read() == 'K';
        in.reset();
        if (zip) return backup(new ZipInputStream(in));
        byte[] all = some(in, MAX_FILE);
        JSONObject o;
        try {
            o = all == null ? null : new JSONObject(new String(all, StandardCharsets.UTF_8));
        } catch (JSONException e) {
            return null;
        }
        if (o == null || !o.has(MARK)) return null;
        Settings s = new Settings();
        JSONObject modes = o.optJSONObject("apps");
        if (modes != null) for (java.util.Iterator<String> it = modes.keys(); it.hasNext(); ) {
            String pkg = it.next();
            mode(s, pkg, modes.opt(pkg));
        }
        rules(s.ask, o.optJSONArray("always_ask"));
        rules(s.never, o.optJSONArray("never_ask"));
        routines(s, o.optJSONArray("routines"));
        return s;
    }

    /**
     * A full Buddy's backup: only the two settings files with what is wanted here are read, from the stream, and nothing
     * is unpacked. They are at its start, before what can be gigabytes.
     */
    private static Settings backup(ZipInputStream z) throws Exception {
        boolean marked = false, settings = false;
        long skipped = 0;
        Settings s = new Settings();
        for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
            String name = e.getName();
            if (name.equals("buddy-backup.txt")) marked = true;
            else if (name.equals("prefs/buddy.xml") || name.equals("prefs/routines.xml")) {
                byte[] xml = some(z, MAX_PART);
                if (xml == null) throw new IOException(name + " is too large.");
                Map<String, Object> prefs = Backup.readPrefs(new String(xml, StandardCharsets.UTF_8));
                settings = true;
                if (name.equals("prefs/routines.xml")) routines(s, array(prefs.get("all")));
                else {
                    for (Map.Entry<String, Object> p : prefs.entrySet())
                        if (p.getKey().startsWith("app_safety_")) mode(s, p.getKey().substring("app_safety_".length()), p.getValue());
                    rules(s.ask, array(prefs.get("guard_ask")));
                    rules(s.never, array(prefs.get("guard_allow")));
                }
                continue;
            } else if (settings && !name.startsWith("prefs/")) break;
            byte[] buf = new byte[8192];
            for (int n; (n = z.read(buf)) > 0; ) if ((skipped += n) > MAX_SKIPPED) return null; // (no backup is like that)
        }
        return marked && settings ? s : null;
    }

    /** What is left of the stream (of an archive: of the entry it is at); null when that is more than max. */
    private static byte[] some(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) {
            if (out.size() + n > max) return null;
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static JSONArray array(Object json) {
        try {
            return json instanceof String ? new JSONArray((String) json) : null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static void mode(Settings s, String pkg, Object mode) {
        // (none of Buddy's own apps: that they are off-limits, or on asking, isn't a file's to say)
        if (!("trust".equals(mode) || "smart".equals(mode) || "hard".equals(mode)) || Ids.ours(pkg) || !PACKAGE.matcher(pkg).matches()) return;
        s.modes.put(pkg, (String) mode);
    }

    private static void rules(List<Guard.Rule> out, JSONArray a) {
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Guard.Rule r = Guard.Rule.of(o);
            if (Guard.norm(r.label).isEmpty() || r.label.length() > MAX_LABEL || r.pkg != null && !PACKAGE.matcher(r.pkg).matches()) continue;
            if (!has(out, r)) out.add(r);
        }
    }

    private static boolean has(List<Guard.Rule> rules, Guard.Rule r) {
        for (Guard.Rule x : rules) if (Guard.norm(x.label).equals(Guard.norm(r.label)) && Objects.equals(x.pkg, r.pkg)) return true;
        return false;
    }

    private static void routines(Settings s, JSONArray a) {
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject r = a.optJSONObject(i);
            if (r != null && r.optJSONArray("steps") != null) s.routines.add(r);
        }
    }

    // ------------------------------------------------------------------ taking it

    /** What of a file differs from how it is here, with what lets agents do more kept apart. */
    static final class Plan {
        /** The modes that would change, and those of them that ask less than now. */
        final Map<String, String> modes = new TreeMap<>(), milder = new TreeMap<>();
        final List<Guard.Rule> ask = new ArrayList<>(), never = new ArrayList<>();
        final List<JSONObject> routines = new ArrayList<>();
        /** The routines here that one of the file's takes the place of, by name. */
        final List<String> replaced = new ArrayList<>();
        /** For the user: each app that would ask less, and each button that would never ask. */
        final List<String> looser = new ArrayList<>();

        int rules() {
            return ask.size() + never.size();
        }

        boolean empty() {
            return modes.isEmpty() && rules() == 0 && routines.isEmpty();
        }

        /**
         * Sets it. looser: also what lets agents do more; else the stricter mode of the two stays, and no button is added
         * that never asks. Returns the names of routines that can't be saved here.
         */
        List<String> take(Context c, boolean looser) throws JSONException {
            for (Map.Entry<String, String> e : modes.entrySet())
                if (looser || !milder.containsKey(e.getKey())) Prefs.setAppSafety(c, e.getKey(), e.getValue());
            // a button is on one list only, the one it was put on last, and each goes to the top of it
            if (looser) for (int i = never.size() - 1; i >= 0; i--) Guard.addRule(c, "allow", never.get(i));
            for (int i = ask.size() - 1; i >= 0; i--) Guard.addRule(c, "ask", ask.get(i));
            List<String> left = new ArrayList<>();
            for (JSONObject r : routines) {
                String name = r.optString("name").trim();
                if (Routines.save(c, name, r.optString("about"), r.getJSONArray("steps"), true) != null) left.add(cut(name));
            }
            return left;
        }
    }

    static Plan plan(Context c, Settings s) {
        Plan p = new Plan();
        String never = c.getString(R.string.perms_never_ask);
        for (Map.Entry<String, String> e : s.modes.entrySet()) {
            String pkg = e.getKey(), mode = e.getValue();
            if (mode.equals(Prefs.appSafety(c, pkg))) continue;
            p.modes.put(pkg, mode);
            String now = Guard.mode(c, pkg, null);
            if (strictness(mode) >= strictness(now)) continue;
            p.milder.put(pkg, mode);
            p.looser.add(name(c, pkg) + ": " + label(c, now) + " → " + label(c, mode));
        }
        List<Guard.Rule> ask = Guard.rules(c, "ask"), allow = Guard.rules(c, "allow");
        for (Guard.Rule r : s.ask) if (!has(ask, r)) p.ask.add(r);
        for (Guard.Rule r : s.never) {
            if (has(allow, r) || has(s.ask, r)) continue; // (on both lists it asks)
            p.never.add(r);
            p.looser.add(never + ": " + (r.pkg == null ? r.describe() : r.label + " · " + name(c, r.pkg)));
        }
        for (JSONObject r : s.routines) {
            JSONObject here = Routines.find(c, r.optString("name"));
            if (here != null && here.optString("about").equals(r.optString("about").trim())
                    && String.valueOf(here.opt("steps")).equals(String.valueOf(r.opt("steps")))) continue;
            p.routines.add(r);
            if (here != null) p.replaced.add(here.optString("name"));
        }
        return p;
    }

    /** How much a mode asks, as Backup counts it. */
    private static int strictness(String mode) {
        return "hard".equals(mode) ? 2 : "smart".equals(mode) ? 1 : 0;
    }

    private static String label(Context c, String mode) {
        return c.getString("hard".equals(mode) ? R.string.perms_mode_hard : "smart".equals(mode) ? R.string.perms_mode_smart : R.string.perms_mode_trust);
    }

    /** The app's name, or its package where it isn't installed; a file's own word for it isn't believed. */
    private static String name(Context c, String pkg) {
        try {
            return String.valueOf(c.getPackageManager().getApplicationLabel(c.getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private static String cut(String s) {
        return s.length() > 60 ? s.substring(0, 59) + "…" : s;
    }
}
