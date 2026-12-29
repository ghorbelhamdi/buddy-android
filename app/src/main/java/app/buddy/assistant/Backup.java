package app.buddy.assistant;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Backup and move (Settings): chats, settings, rules, pictures, skills, projects and what the agents keep of each
 * conversation, in one file in Downloads/Buddy, to restore on this phone or another. Sign-ins and API keys stay out:
 * they're secrets, and the keys can't leave this phone's keystore anyway.
 *
 * OpenCode 2 keeps its conversations and its sign-ins (keys, an OpenCode account's tokens, the OpenCode Go key) in
 * one database, the sign-ins in plain text: it goes into a backup as a copy without them, made by Node's SQLite
 * (linux/opencode-db.js), as an archive of its own (linux-opencode.tar.gz). On restore the backup's copy is cleaned
 * again (backups from before 2.6.3 hold the file as it was) and this phone's own sign-ins are put into it, before it
 * goes into place. Where that can't be done, OpenCode's database stays out (backup) or stays this phone's (restore).
 */
final class Backup {
    /**
     * Buddy's settings and chats (the services' list and choices stay out, as their keys do). Only the full Buddy has
     * routines: the other apps neither save them nor take them from one of its backups.
     */
    private static final String[] PREFS = Edition.FULL ? new String[]{"buddy", "buddy_sessions", "routines"}
            : new String[]{"buddy", "buddy_sessions"};
    /** OpenCode 2's database: conversations and sign-ins in one file (see the class comment). */
    private static final String OC_DB = "root/.local/share/opencode/opencode.db";
    /** In Buddy's Linux, what to keep (no sign-ins): projects without their builds, skills, the agents' conversations. */
    private static final String TAR_PARTS = "root/.buddy/sessions root/.buddy/work root/.agents/skills root/.claude/projects "
            + "root/.codex/sessions "
            // Grok's, Copilot's, Antigravity's and Pi's records of each conversation: only those folders, their
            // sign-ins lie beside them (auth.json, config.json, antigravity-oauth-token) and stay out. Without them a
            // restored chat of these agents had its messages, but its agent remembered nothing of them
            + "root/.grok/sessions root/.copilot/session-state root/.gemini/antigravity-cli/conversations "
            + "root/.pi/agent/sessions "
            // Mistral Vibe's and Muse Code's too (their keys and sign-ins are in ~/.vibe/.env and ~/.config/muse)
            // (Vibe's per-chat data beside its records: the folders buddy-run's forget removes with them)
            + "root/.vibe/logs/session/unified root/.vibe/logs/session/plugins root/.local/share/muse/sessions";
    /** What a restore may put in place: those, and OpenCode's database (cleaned first). */
    private static final String LINUX_PARTS = TAR_PARTS + " " + OC_DB;
    /** Where Buddy puts linux/opencode-db.js in Buddy's Linux, each time it's needed. */
    private static final String OC_SCRIPT = "/root/bin/opencode-db.js";
    /** The last backup left OpenCode's database out, or the last restore kept this phone's: the screen says so. */
    static volatile boolean opencodeLeftOut;
    /** ...and that restore found no Node in Buddy's Linux to do it with (OpenCode's install brings it). */
    static volatile boolean opencodeNoNode;
    /** Never in a backup's settings: this phone's own (BackupKeys, with each paired computer's key in tailnet_devices). */
    static boolean ownKey(String k) {
        // (Buddy Code's switch for the user's own terminals: a restored phone has a new token, which none of them knows)
        if (Edition.ON_DEMAND_SERVICE && "terminal_tools".equals(k)) return true;
        return BackupKeys.own(k);
    }

    /** A settings file without this phone's own keys (ownKey), whatever their type. */
    static String withoutOwn(String xml) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "\\s*<(string|set)\\s+name=\"([^\"]+)\"[^>]*?(?:/>|>.*?</\\1>)|\\s*<(boolean|int|long|float)\\s+name=\"([^\"]+)\"[^>]*/>",
                java.util.regex.Pattern.DOTALL).matcher(xml);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String k = m.group(2) != null ? m.group(2) : m.group(4);
            m.appendReplacement(b, ownKey(k) ? "" : java.util.regex.Matcher.quoteReplacement(m.group()));
        }
        m.appendTail(b);
        return b.toString();
    }

    private Backup() {
    }

    /** Backups and restores under way (the Storage page clears nothing meanwhile): a count, as two can overlap. */
    private static final java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();

    static boolean running() {
        return runs.get() > 0;
    }

    /** Writes the backup to Downloads/Buddy and returns its name. */
    static String create(Context c) throws Exception {
        runs.incrementAndGet();
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(c, CoreService.Why.BACKUP,
                "backup " + Thread.currentThread().getId(), c.getString(R.string.core_why_backup));
        PrivateSeen.begin(); // (before the first look at the chats: nothing comes between the two)
        try {
            return make(c);
        } finally {
            PrivateSeen.end();
            runs.decrementAndGet();
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.BACKUP, "backup " + Thread.currentThread().getId());
        }
    }

    /**
     * tar's argument that leaves out exactly this path (relative to /), whatever its name: the pattern's own special
     * characters escaped, then quoted for the shell. A path that can't be named safely stops the backup: an incognito
     * chat's files must never go into one because their name was odd.
     */
    static String exclude(String path) throws Exception {
        boolean bad = path.isEmpty() || path.startsWith("/") || path.indexOf('\0') >= 0;
        for (String part : path.split("/", -1)) bad |= part.isEmpty() || part.equals("..") || part.equals(".");
        if (bad) throw new Exception(BuddyApp.str(R.string.backup_private_unsafe, path));
        String pattern = path.replaceAll("([\\\\*?\\[\\]])", "\\\\$1");
        return "--exclude='" + pattern.replace("'", "'\\''") + "' ";
    }

    /**
     * Runs this on the main thread, where the chats are, and gives its answer. No answer in 10 seconds: it isn't run
     * any more, and the text late is thrown.
     */
    static <T> T onMain(Context c, int late, java.util.concurrent.Callable<T> what) throws Exception {
        final java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(what);
        final java.util.concurrent.atomic.AtomicBoolean settled = new java.util.concurrent.atomic.AtomicBoolean();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (settled.compareAndSet(false, true)) task.run();
        });
        try {
            try {
                return task.get(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                if (settled.compareAndSet(false, true)) throw new Exception(c.getString(late));
                return task.get(); // (it began just now: what it does counts)
            }
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
    }

    /** One look at the chats and at what deleted incognito ones left (see BackupPlan). */
    private static BackupPlan plan(Context c) throws Exception {
        return onMain(c, R.string.backup_private_changed, () -> {
            List<BackupPlan.Chat> chats = new java.util.ArrayList<>();
            for (Sessions.Session s : ChatHub.get(c).sessions.all) chats.add(row(s));
            java.util.Map<String, List<String>> left = new java.util.HashMap<>();
            for (PrivateLeft.Entry e : PrivateLeft.all(c)) left.put(e.id, e.folders);
            return new BackupPlan(chats, left);
        });
    }

    private static BackupPlan.Chat row(Sessions.Session s) {
        java.util.Set<String> files = new java.util.HashSet<>();
        for (Sessions.Msg m : new java.util.ArrayList<>(s.messages)) files.addAll(m.files);
        return new BackupPlan.Chat(s.id, s.parent, s.incognito, s.folder, s.ownFolder, s.madeFolder, files);
    }

    /**
     * A chat changed (Sessions.write; also a new one, its first folder, a renamed one, a member's): a backup under way
     * hears what an incognito one has, or a member or helper of one.
     */
    static void changed(Sessions chats, Sessions.Session s) {
        if (!PrivateSeen.on()) return;
        Sessions.Session p = s;
        for (int i = 0; p != null && !p.incognito && i < 9; i++) p = p.parent.isEmpty() ? null : chats.find(p.parent);
        if (p != null && p.incognito) PrivateSeen.add(BackupPlan.names(row(s)));
    }

    /**
     * An incognito chat (or a member or helper of one) is deleted: a backup under way hears the ids of its agents'
     * records now, as they go with its folder. One that is working may still begin another: that backup stops.
     */
    static void goes(Context c, Sessions.Session s) {
        if (!PrivateSeen.on()) return;
        java.util.Set<String> ids = recordIds(c, s.id);
        PrivateSeen.add(ids == null || s.running ? java.util.Collections.singleton("unknown:" + s.id) : ids);
    }

    /** The files in a chat's folder in Linux that hold the ids its agents' records are found by. */
    private static final String[] RECORDS = {"claude-session", "codex-thread", "copilot-session", "pi-session", "vibe-session",
            "muse-session", "grok-session", "agy-conversation", "opencode-session", "hermes-session"};

    /** Every id in them, as "file=id"; null when one can't be read. */
    private static java.util.Set<String> recordIds(Context c, String chat) {
        java.util.Set<String> out = new java.util.HashSet<>();
        File ses = new File(Linux.root(c), "root/.buddy/sessions/" + chat);
        for (String n : RECORDS) {
            List<String> l = Storage.allIds(ses, n, ".+");
            if (l == null) return null;
            for (String id : l) out.add(n + "=" + id);
        }
        return out;
    }

    /**
     * A private chat's folder in Linux left out, and its agents' own records of it: files and folders named by the
     * conversation's id (OpenCode's in its database, cleaned by id). What was left out is added to ids.
     */
    private static void records(Context c, String chat, StringBuilder without, StringBuilder ocWithout, java.util.Set<String> ids)
            throws Exception {
        without.append(exclude("root/.buddy/sessions/" + chat));
        // (every id, however long the list: a Lite chat adds one each turn; one that can't be read stops the backup)
        java.util.Set<String> mine = recordIds(c, chat);
        if (mine == null) throw new Exception(c.getString(R.string.backup_private_unsafe, "root/.buddy/sessions/" + chat));
        for (String r : mine) {
            String n = r.substring(0, r.indexOf('=')), id = r.substring(r.indexOf('=') + 1);
            if (n.equals("hermes-session")) continue; // (Hermes' records aren't in a backup)
            if (n.equals("opencode-session")) {
                if (id.matches("[A-Za-z0-9_-]{8,}")) ocWithout.append(' ').append(id);
            } else if (id.matches("[A-Za-z0-9._-]{8,}")) without.append("--exclude='*").append(id).append("*' ");
        }
        ids.addAll(mine);
    }

    /** Is something private by now that this backup didn't leave out (also if it is gone again)? */
    private static boolean becamePrivate(Context c, BackupPlan plan, java.util.Set<String> records) throws Exception {
        BackupPlan now = plan(c);
        PrivateSeen.add(now.leftOut()); // (what was private at the start and isn't any more takes nothing away)
        java.util.Set<String> chats = new java.util.HashSet<>(plan.hidden);
        chats.addAll(now.hidden);
        for (String id : chats) { // (a new conversation of an agent, in a chat that was there at the start too)
            java.util.Set<String> ids = recordIds(c, id);
            if (ids == null) return true;
            PrivateSeen.add(ids);
        }
        return plan.missed(PrivateSeen.added(), records);
    }

    private static String make(Context c) throws Exception {
        String name = "buddy-backup-" + new SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(new Date()) + ".zip";
        File tmp = new File(c.getCacheDir(), "backup.zip");
        File linux = new File(c.getCacheDir(), "linux.tar.gz"), ocLinux = new File(c.getCacheDir(), "linux-opencode.tar.gz");
        linux.delete();
        ocLinux.delete();
        opencodeLeftOut = false;
        // an incognito chat isn't in a backup: neither its file, nor what was attached to it, nor its folder in Linux.
        // Decided from one look at the chats, and at the end nothing else may have become private (becamePrivate)
        final BackupPlan plan = plan(c);
        final java.util.Set<String> records = new java.util.HashSet<>();
        StringBuilder without = new StringBuilder(), ocWithout = new StringBuilder();
        // (a deleted one's session folder is kept until its agents' records are gone: their ids are in it)
        for (String id : plan.hidden) records(c, id, without, ocWithout, records);
        // (a name keeps letters of any language, FilePlaces.ownName, and Files can rename it to anything)
        for (String f : plan.folders) without.append(exclude("root/.buddy/work/" + f));
        // the attachments that go in: only what the saved chats show
        java.util.Set<String> shown = new java.util.HashSet<>();
        if (Linux.installed(c)) {
            String out = Linux.exec(c, "cd / && rm -f /tmp/buddy-backup.tar.gz; p=$(ls -d " + TAR_PARTS + " 2>/dev/null); "
                    + "[ -z \"$p\" ] || tar czf /tmp/buddy-backup.tar.gz --exclude=node_modules --exclude=build "
                    + "--exclude=.gradle --exclude=.cxx "
                    // files sent to Linux tools (LinuxFiles): copies of the phone's own, and often gigabytes
                    + "--exclude='root/.buddy/sessions/*/incoming' --exclude=root/.buddy/work/incoming "
                    // Pi's folder of a chat: made again at every run, and its models.json can be a copy of the
                    // user's own, keys included
                    + "--exclude='root/.buddy/sessions/*/pi-home' "
                    // the files Codex changed, as they were (for showing the next change): copies, any file's
                    + "--exclude='root/.buddy/sessions/*/codex-files' " + without
                    // Vibe's and Muse Code's folders of a chat, made again at every run: links to their sign-ins, or
                    // the sign-in itself when one was refreshed during a run
                    + "--exclude='root/.buddy/sessions/*/vibe-home' --exclude='root/.buddy/sessions/*/muse-config' "
                    // Antigravity's and Grok's alike, Copilot's (a run's token in its settings), and the hook file of
                    // 2.9.x's that held Claude Code's run token
                    + "--exclude='root/.buddy/sessions/*/agy-home' --exclude='root/.buddy/sessions/*/grok-home' "
                    + "--exclude='root/.buddy/sessions/*/copilot' --exclude='root/.buddy/sessions/*/claude-notes' "
                    + "$p 2>&1 && echo DONE", 1800);
            if (!out.contains("DONE")) throw new Exception(out);
            File made = LinuxPath.file(Linux.root(c), "tmp/buddy-backup.tar.gz");
            if (made.isFile()) {
                if (!made.renameTo(linux)) copyFile(made, linux);
                made.delete();
            }
            // OpenCode's database, without its sign-ins, in an archive of its own (busybox tar takes no -C between
            // files). It can't be made (an old Node without node:sqlite): it stays out, never the file as it is
            writeScript(c);
            String oc = Linux.exec(c, "o=/tmp/buddy-oc; rm -rf $o /tmp/buddy-oc.tar.gz; if [ -f /" + OC_DB + " ]; then "
                    + "mkdir -p $o/" + OC_DB.substring(0, OC_DB.lastIndexOf('/')) + " && r=$(node --no-warnings " + OC_SCRIPT
                    + " copy /" + OC_DB + " $o/" + OC_DB + ocWithout + " 2>&1) && [ \"$(printf '%s\\n' \"$r\" | tail -1)\" = OK ] "
                    + "&& (cd $o && tar czf /tmp/buddy-oc.tar.gz " + OC_DB + ") && echo OC_DONE || { echo OC_LEFT_OUT; printf '%s\\n' \"$r\"; }; "
                    + "fi; rm -rf $o", 1800);
            File ocMade = LinuxPath.file(Linux.root(c), "tmp/buddy-oc.tar.gz");
            if (oc.contains("OC_DONE") && ocMade.isFile()) {
                if (!ocMade.renameTo(ocLinux)) copyFile(ocMade, ocLinux);
            } else if (oc.contains("OC_LEFT_OUT") || oc.contains("[timed out")) {
                opencodeLeftOut = true;
                android.util.Log.w("Buddy", "backup: OpenCode's database left out: " + oc);
            }
            ocMade.delete();
        }
        File prefsDir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            z.putNextEntry(new ZipEntry("buddy-backup.txt"));
            z.write(("Buddy " + BuildInfo.VERSION + " backup\n").getBytes());
            for (String p : PREFS) {
                // (what waited to be written is, first: the file could still hold what an incognito chat has just taken out)
                c.getSharedPreferences(p, Context.MODE_PRIVATE).edit().commit();
                File f = new File(prefsDir, p + ".xml");
                if (!f.isFile()) continue;
                String xml = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
                // services and their choices only make sense with their keys, which stay on this phone, nor the tokens,
                // the paired computers' keys and this phone's pairing: the one list the restore keeps out too (BackupKeys)
                if (p.equals("buddy")) {
                    xml = withoutOwn(xml);
                    java.util.Map<String, Object> has; // (nor others' words to an incognito chat's rule)
                    try {
                        has = readPrefs(xml);
                    } catch (Exception odd) { // (then neither goes in at all)
                        has = java.util.Collections.emptyMap();
                    }
                    xml = BackupWords.put(xml, "waiting", BackupWords.waiting(String.valueOf(has.get("waiting")), plan.saved));
                    xml = BackupWords.put(xml, "rule_chats", BackupWords.ruleChats(String.valueOf(has.get("rule_chats")), plan.saved));
                    xml = BackupWords.put(xml, "rule_known", BackupWords.ruleChats(String.valueOf(has.get("rule_known")), plan.saved));
                }
                z.putNextEntry(new ZipEntry("prefs/" + p + ".xml"));
                z.write(xml.getBytes("UTF-8"));
            }
            // (a chat's file as saved, never one half written, ".tmp", nor what was taken out of a message before it went;
            // read once, and its attachments taken from those very bytes: a message saved meanwhile brings its own)
            for (String id : plan.saved) {
                String n = id + ".json";
                File f = new File(new File(c.getFilesDir(), "chats"), n);
                if (!f.isFile()) continue;
                byte[] bytes = java.nio.file.Files.readAllBytes(f.toPath());
                try {
                    org.json.JSONArray ms = new org.json.JSONObject(new String(bytes, "UTF-8")).optJSONArray("messages");
                    for (int i = 0; ms != null && i < ms.length(); i++) {
                        org.json.JSONArray fs = ms.getJSONObject(i).optJSONArray("f");
                        for (int k = 0; fs != null && k < fs.length(); k++) shown.add(fs.getString(k));
                    }
                } catch (org.json.JSONException e) {
                    continue; // (not a whole chat file: left out)
                }
                z.putNextEntry(new ZipEntry("files/chats/" + n));
                z.write(bytes);
                z.closeEntry();
            }
            // conversation-organisation Projects: only memberships of chats this backup saves (never incognito ones)
            byte[] projectsJson = ChatProjects.forBackup(new File(c.getFilesDir(), ChatProjects.FILE_NAME), plan.saved);
            if (projectsJson != null) {
                z.putNextEntry(new ZipEntry("files/" + ChatProjects.FILE_NAME));
                z.write(projectsJson);
                z.closeEntry();
            }
            for (String n : shown) {
                // (one a private fork shows too is this chat's still: it goes in, or the restored chat lacks it)
                if (n.contains("/") || n.contains("..")) continue;
                File f = new File(Attachments.dir(c), n);
                if (f.isFile()) addFile(z, f, "files/attachments/" + n);
            }
            File face = new File(c.getFilesDir(), "face.png");
            if (face.isFile()) addFile(z, face, "files/face.png");
            File anim = new File(c.getFilesDir(), "face.anim"); // an animated face, as picked (issue #68)
            if (anim.isFile()) addFile(z, anim, "files/face.anim");
            File animCrop = new File(c.getFilesDir(), "face.anim.crop"); // (where the bubble crops it)
            if (animCrop.isFile()) addFile(z, animCrop, "files/face.anim.crop");
            if (linux.isFile()) addFile(z, linux, "linux.tar.gz");
            if (ocLinux.isFile()) addFile(z, ocLinux, "linux-opencode.tar.gz");
        } finally {
            linux.delete();
            ocLinux.delete();
        }
        // something became private while the backup was made (an incognito chat begun or used, a chat switched to it):
        // it may be in the backup, which goes; also when that can't be said
        boolean safe = false;
        try {
            safe = !becamePrivate(c, plan, records);
        } finally {
            if (!safe) tmp.delete();
        }
        if (!safe) throw new Exception(c.getString(R.string.backup_private_changed));
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Buddy");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
        Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new Exception("Couldn't write to Downloads.");
        try (OutputStream o = c.getContentResolver().openOutputStream(u); InputStream in = new FileInputStream(tmp)) {
            pump(in, o);
        } finally {
            tmp.delete();
        }
        return name;
    }

    /**
     * Puts a backup's chats, settings and files in place of this phone's, then restarts Buddy so they're read fresh.
     * Its Linux part needs Buddy's Linux set up first: false when it was skipped for that. The restart is asked for here,
     * for whoever called: the page can be gone by the end, and until the restart no chat is saved any more.
     */
    static boolean restore(Context c, Uri uri) throws Exception {
        runs.incrementAndGet();
        restores.incrementAndGet();
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(c, CoreService.Why.BACKUP,
                "backup " + Thread.currentThread().getId(), c.getString(R.string.core_why_restore));
        try {
            synchronized (RESTORES) {
                final boolean before = ChatHub.restoring; // (one that worked, with Buddy about to start again)
                boolean done = false;
                try {
                    onMain(c, R.string.hub_something_wrong, () -> { // (in one step: none can be begun in between)
                        noIncognito(c);
                        ChatHub.restoring = true;
                        return null;
                    });
                    boolean all = restoreNow(c, uri);
                    done = true;
                    // (longer when there is more to read than that it's done)
                    restartIn(c.getApplicationContext(), all && !opencodeLeftOut ? 2500 : 6000);
                    return all;
                } finally {
                    if (!done) ChatHub.restoring = before;
                }
            }
        } finally {
            restores.decrementAndGet();
            runs.decrementAndGet();
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.BACKUP, "backup " + Thread.currentThread().getId());
        }
    }

    /** Restores go one after the other: they share their folders. */
    private static final Object RESTORES = new Object();
    /** Those under way or waiting for their turn. */
    private static final java.util.concurrent.atomic.AtomicInteger restores = new java.util.concurrent.atomic.AtomicInteger();

    /** Starts Buddy again after this long, and not in the middle of another restore. */
    private static void restartIn(Context app, long ms) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (restores.get() > 0) restartIn(app, 1000);
            else restart(app);
        }, ms);
    }

    /**
     * The backup's chats take the place of this phone's: an incognito chat would go without its own clean-up (its
     * folder and its agents' records left behind, then in the next backup). Closed first, it cleans up after itself.
     */
    private static void noIncognito(Context c) {
        for (Sessions.Session s : ChatHub.get(c).sessions.all)
            if (s.incognito) throw new IllegalArgumentException(c.getString(R.string.backup_restore_incognito));
    }

    private static boolean restoreNow(Context c, Uri uri) throws Exception {
        File prefsDir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        File staging = new File(c.getCacheDir(), "restore");
        Linux.deleteTree(staging);
        staging.mkdirs();
        boolean ok = false, linuxDone = false;
        String root = staging.getCanonicalPath() + File.separator;
        try (InputStream in = c.getContentResolver().openInputStream(uri); ZipInputStream z = new ZipInputStream(in)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                File out = new File(staging, e.getName());
                if (!out.getCanonicalPath().startsWith(root)) continue;
                out.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(out)) {
                    pump(z, o);
                }
                if (e.getName().equals("buddy-backup.txt")) ok = true;
            }
        }
        if (!ok) throw new IllegalArgumentException(c.getString(R.string.backup_not_one));
        opencodeLeftOut = false;
        opencodeNoNode = false;
        File linux = new File(staging, "linux.tar.gz"), ocLinux = new File(staging, "linux-opencode.tar.gz");
        boolean hasLinux = linux.isFile() || ocLinux.isFile();
        if (hasLinux && Linux.installed(c)) {
            for (File f : new File[]{linux, ocLinux}) {
                String to = "tmp/" + (f == linux ? "buddy-restore.tar.gz" : "buddy-restore-oc.tar.gz");
                LinuxPath.delete(Linux.root(c), to);
                if (f.isFile()) LinuxPath.write(Linux.root(c), to, o -> {
                    try (InputStream in = new FileInputStream(f)) {
                        pump(in, o);
                    }
                }, 0600);
            }
            writeScript(c);
            // only the parts a backup holds, and nothing that reaches outside them: the archive is a file from
            // outside, and unpacked as it is at / it could write over Buddy's own scripts. So: every name must sit
            // under one of the parts, it is unpacked into a folder of its own first, links that end outside the
            // parts are dropped there, and only then it goes into place
            // OpenCode's archive holds its database and nothing else
            String allowed = "^(\\./)?(" + LINUX_PARTS.replace(".", "\\.").replace(" ", "|") + ")(/|$)";
            String ocAllowed = "^(\\./)?" + OC_DB.replace(".", "\\.") + "$";
            String x = "$d/" + OC_DB, live = "/" + OC_DB;
            String out = Linux.exec(c, "cd / && d=/tmp/buddy-restore.d && rm -rf $d && mkdir -p $d && f=/tmp/buddy-restore.tar.gz && "
                    + "g=/tmp/buddy-restore-oc.tar.gz && "
                    + "if { [ -f $f ] && { tar tzf $f | grep -Ev '" + allowed + "' | grep -q . || tar tzf $f | grep -Eq '(^|/)\\.\\.(/|$)'; }; } "
                    + "|| { [ -f $g ] && tar tzf $g | grep -Ev '" + ocAllowed + "' | grep -q .; }; "
                    + "then echo UNSAFE; else { [ ! -f $f ] || tar xzf $f -C $d; } && { [ ! -f $g ] || tar xzf $g -C $d; } && "
                    // a link stays when it ends inside one of the parts (a project's "current -> ../releases/v2")
                    + "D=$(readlink -f $d); find $d -type l | while IFS= read -r l; do t=$(readlink \"$l\"); "
                    + "case \"$t\" in /*) rm -f \"$l\"; continue;; esac; "
                    + "r=$(cd \"$(dirname \"$l\")\" && readlink -f \"$t\" 2>/dev/null); "
                    + "k=; for q in " + LINUX_PARTS + "; do case \"$r\" in \"$D/$q\"|\"$D/$q\"/*) k=1;; esac; done; "
                    + "[ -n \"$k\" ] || rm -f \"$l\"; done; "
                    // OpenCode's database, before it goes into place: no sign-ins from the file, this phone's put in.
                    // Can't be done: this phone's stays. Done: OpenCode stopped, and this phone's write-ahead log goes
                    // (SQLite would apply it to the backup's file)
                    + "if [ -L " + x + " ]; then rm -f " + x + "; elif [ -f " + x + " ]; then "
                    + "if r=$(node --no-warnings " + OC_SCRIPT + " restore " + x + " " + live + " 2>&1) "
                    + "&& [ \"$(printf '%s\\n' \"$r\" | tail -1)\" = OK ]; then "
                    + "ps=; for q in /proc/[0-9]*; do case ${q#/proc/} in *[!0-9]*) continue;; esac; [ -r $q/cmdline ] || continue; "
                    + "a=$(tr '\\0' '\\n' < $q/cmdline 2>/dev/null | head -1); "
                    + "case \"${a##*/}\" in opencode|opencode.exe|opencode2) kill ${q#/proc/} 2>/dev/null && ps=\"$ps ${q#/proc/}\";; esac; done; "
                    // (gone before its files are touched: one still shutting down could write a new -wal that SQLite
                    // would then apply to the restored file; 10 s, then KILL)
                    + "n=0; while [ -n \"$ps\" ] && [ $n -lt 20 ]; do s=; for i in $ps; do [ -d /proc/$i ] && s=\"$s $i\"; done; "
                    + "ps=$s; [ -n \"$ps\" ] && sleep 0.5; n=$((n+1)); done; "
                    + "for i in $ps; do kill -9 $i 2>/dev/null; done; [ -n \"$ps\" ] && sleep 0.5; "
                    + "rm -f " + live + "-wal " + live + "-shm " + x + "-journal " + x + "-wal " + x + "-shm; "
                    + "else rm -f " + x + " " + x + "-journal " + x + "-wal " + x + "-shm; echo OC_KEPT; command -v node >/dev/null || echo OC_NO_NODE; printf '%s\\n' \"$r\"; fi; fi; "
                    // the parts only, so the folders above them (/, /root) keep their own modes
                    // (none left, when OpenCode's database was all it had and it stayed out: nothing to put in place)
                    + "p=$(cd $d && ls -d " + LINUX_PARTS + " 2>/dev/null); { [ -z \"$p\" ] || (cd $d && tar cf - $p) | tar xf - -C /; } && echo DONE; fi; "
                    + "rm -rf $d $f $g", 1800);
            if (out.contains("UNSAFE")) throw new IllegalArgumentException(c.getString(R.string.backup_not_one));
            linuxDone = out.contains("DONE");
            if (out.contains("OC_KEPT")) {
                opencodeLeftOut = true;
                opencodeNoNode = out.contains("OC_NO_NODE");
                android.util.Log.w("Buddy", "restore: OpenCode's database stayed this phone's: " + out);
            }
        }
        File att = new File(staging, "files/attachments");
        if (att.isDirectory()) {
            File dest = new File(c.getFilesDir(), "attachments");
            dest.mkdirs();
            File[] fs = att.listFiles();
            if (fs != null) for (File f : fs) if (f.isFile()) copyFile(f, new File(dest, f.getName()));
        }
        File face = new File(staging, "files/face.png");
        if (face.isFile()) copyFile(face, new File(c.getFilesDir(), "face.png"));
        // the backup's animation with its picture, or none: this phone's old one mustn't play over the backup's picture
        File anim = new File(staging, "files/face.anim"), myAnim = new File(c.getFilesDir(), "face.anim");
        if (anim.isFile()) copyFile(anim, myAnim);
        else if (face.isFile()) myAnim.delete();
        File crop = new File(staging, "files/face.anim.crop"), myCrop = new File(c.getFilesDir(), "face.anim.crop");
        if (crop.isFile()) copyFile(crop, myCrop);
        else if (face.isFile()) myCrop.delete();
        // the chats are the backup's: its chat files (2.2.26 on), or those in its settings (before), a file each as well.
        // Chats and settings are written whole beside this phone's first, and only then take their place (ChatsSwap):
        // a restore cut off before that leaves the old ones
        final Sessions sessions = ChatHub.get(c).sessions;
        ChatsSwap swap = new ChatsSwap(c.getFilesDir());
        java.util.Map<String, File> settings = new java.util.LinkedHashMap<>();
        java.util.Map<String, Object> buddy = null;
        boolean swapped = false, placed = false, frozen = false;
        final File projectsFile = new File(c.getFilesDir(), ChatProjects.FILE_NAME);
        byte[] prevProjects = null, nextProjects = null;
        try {
            File fresh = swap.begin();
            File[] cs = new File(staging, "files/chats").listFiles();
            if (cs != null) for (File f : cs) {
                String n = f.getName();
                if (!f.isFile() || !n.endsWith(".json")) continue;
                String chat = BackupChats.restored(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"),
                        n.substring(0, n.length() - 5), Edition.FULL, Prefs.devMode(c));
                if (chat != null) ChatsSwap.write(new File(fresh, n), chat.getBytes("UTF-8"));
            }
            for (String p : PREFS) {
                File f = new File(staging, "prefs/" + p + ".xml");
                if (!f.isFile()) continue;
                java.util.Map<String, Object> has = readPrefs(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
                String xml;
                if (p.equals("buddy")) {
                    buddy = has;
                    continue;
                } else if (p.equals("buddy_sessions")) {
                    java.util.Map<String, String> before = BackupChats.before(has.get("all"), Edition.FULL, Prefs.devMode(c));
                    if (before != null) { // (where both are there, the setting holds the whole list: Sessions.load)
                        fresh = swap.begin();
                        for (java.util.Map.Entry<String, String> e : before.entrySet())
                            ChatsSwap.write(new File(fresh, e.getKey() + ".json"), e.getValue().getBytes("UTF-8"));
                        has.put("order", new org.json.JSONArray(before.keySet()).toString());
                    }
                    xml = BackupChats.settings(has, "order", "current");
                } else xml = BackupChats.settings(has, "all"); // (the routines)
                File to = new File(prefsDir, p + ".xml.new");
                settings.put(p, to);
                ChatsSwap.write(to, xml.getBytes("UTF-8"));
            }
            // the chats in memory save nothing more until the restart, so they can't write over the backup's
            // (frozen: by this restore, not by one before it that worked: only then may they save again when this fails)
            frozen = onMain(c, R.string.hub_something_wrong, () -> {
                noIncognito(c); // (none can have come: looked at once more before a chat is touched)
                return sessions.freeze();
            });
            // Projects of the backup's chats only (dangling or unrestored chat memberships dropped; a backup made
            // before Projects clears this phone's memberships so none point at replaced chats). Put back on failure.
            java.util.Set<String> restoredIds = new java.util.HashSet<>();
            File[] freshFiles = fresh.listFiles();
            for (File ff : freshFiles != null ? freshFiles : new File[0])
                if (ff.isFile() && ff.getName().endsWith(".json")) restoredIds.add(ff.getName().substring(0, ff.getName().length() - 5));
            File stagedProjects = new File(staging, "files/" + ChatProjects.FILE_NAME);
            nextProjects = ChatProjects.sanitisedForRestore(
                    stagedProjects.isFile() ? java.nio.file.Files.readAllBytes(stagedProjects.toPath()) : null, restoredIds);
            prevProjects = projectsFile.isFile() ? java.nio.file.Files.readAllBytes(projectsFile.toPath()) : null;
            if (!sessions.flush()) throw new Exception(c.getString(R.string.hub_something_wrong)); // (a save under way ends first)
            swap.swap();
            swapped = true;
            if (nextProjects != null) ChatProjects.writeAtomic(projectsFile, nextProjects);
            else projectsFile.delete();
            if (buddy != null) { // Buddy's settings: the backup's, except what stays this phone's (see merge)
                android.content.SharedPreferences sp = c.getSharedPreferences("buddy", Context.MODE_PRIVATE);
                java.util.Map<String, Object> merged = merge(c, buddy, sp.getAll());
                android.content.SharedPreferences.Editor e = sp.edit().clear();
                for (java.util.Map.Entry<String, Object> v : merged.entrySet()) put(e, v.getKey(), v.getValue());
                e.commit();
            }
            for (java.util.Map.Entry<String, File> e : settings.entrySet()) {
                // (loaded, and what waited to be written is: nothing pending writes over the new file later)
                c.getSharedPreferences(e.getKey(), Context.MODE_PRIVATE).edit().commit();
                File to = new File(prefsDir, e.getKey() + ".xml");
                if (!e.getValue().renameTo(to)) throw new java.io.IOException(to.getName());
            }
            placed = true;
        } finally {
            if (!placed) {
                swap.undo(swapped);
                try {
                    if (prevProjects != null) ChatProjects.writeAtomic(projectsFile, prevProjects);
                    else projectsFile.delete();
                } catch (Exception ignored) {
                }
                for (File f : settings.values()) f.delete();
                if (frozen) new android.os.Handler(android.os.Looper.getMainLooper()).post(sessions::thaw);
            }
        }
        boolean skipped = hasLinux && !linuxDone;
        Linux.deleteTree(staging);
        return !skipped;
    }

    /** Starts Buddy again in a new process, so the restored settings and chats are what it reads. */
    private static void restart(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        android.app.PendingIntent pi = android.app.PendingIntent.getActivity(c, 0, i,
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_CANCEL_CURRENT);
        android.app.AlarmManager am = (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 800, pi);
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    /**
     * A backup's settings as they go onto this phone. This phone's own stay for its tokens, pairing and API key
     * services, for every switch that decides what an agent may do and for where downloads and requests go (see
     * BackupKeys, which also says what is taken at all). An app gets the stricter of the two modes, so Trust only if
     * this phone trusts it already, and
     * notification rules that differ from this phone's arrive paused: both act without asking, so they start with
     * the user's own OK here.
     */
    private static java.util.Map<String, Object> merge(Context c, java.util.Map<String, Object> backup, java.util.Map<String, ?> mine) {
        backup = BackupKeys.known(backup);
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, Object> e : backup.entrySet()) {
            String k = e.getKey();
            if (BackupKeys.looser(k, e.getValue())) continue;
            if (!Edition.FULL && Edition.restoreSkips(k, e.getValue())) continue; // (a setting of the full Buddy's alone)
            if (k.startsWith("app_safety_")) { // the stricter of the two; Trust only where this phone trusts already
                // (an app with no setting here has the mode Buddy gives it by default: Ask first for a bank or a
                // messenger, which a backup's Smart must not undo)
                Object here = mine.get(k);
                if (here == null) here = Guard.mode(c, k.substring("app_safety_".length()), null);
                if (strictness(here) >= strictness(e.getValue())) continue;
            }
            out.put(k, e.getValue());
        }
        for (java.util.Map.Entry<String, ?> e : mine.entrySet()) {
            String k = e.getKey();
            // this phone's own choice for an app, or for a switch that protects, stays where the backup has none, or a looser one
            if (BackupKeys.stays(k) || !out.containsKey(k) && (k.startsWith("app_safety_") || BackupKeys.looser(k, backup.get(k))))
                out.put(k, e.getValue());
            if (!Edition.FULL && !out.containsKey(k) && Edition.restoreSkips(k, backup.get(k))) out.put(k, e.getValue());
        }
        // "always ask" buttons: this phone's and the backup's, both
        Object ask = backup.get("guard_ask"), myAsk = mine.get("guard_ask");
        if (ask instanceof String && myAsk instanceof String) {
            try {
                org.json.JSONArray both = new org.json.JSONArray((String) ask), more = new org.json.JSONArray((String) myAsk);
                java.util.Set<String> have = new java.util.HashSet<>();
                for (int i = 0; i < both.length(); i++) have.add(String.valueOf(both.get(i)));
                for (int i = 0; i < more.length(); i++) if (have.add(String.valueOf(more.get(i)))) both.put(more.get(i));
                out.put("guard_ask", both.toString());
            } catch (org.json.JSONException odd) {
                out.put("guard_ask", myAsk);
            }
        } else if (myAsk != null && ask == null) out.put("guard_ask", myAsk);
        if (!Edition.FULL && out.get("guard_ask") instanceof String) { // a rule for one app's button: only the full Buddy taps in apps
            try {
                org.json.JSONArray all = new org.json.JSONArray((String) out.get("guard_ask")), pages = new org.json.JSONArray();
                for (int i = 0; i < all.length(); i++) {
                    if (Guard.Rule.of(all.getJSONObject(i)).pkg == null) pages.put(all.get(i));
                }
                out.put("guard_ask", pages.toString());
            } catch (org.json.JSONException odd) { // (it stays as it is: Guard reads what it can)
            }
        }
        Object rules = backup.get("rules");
        if (rules != null && !rules.equals(mine.get("rules")) && !"[]".equals(rules)) out.put("rules_on", false);
        return out;
    }

    /** An app's mode by how much it asks: none or Trust 0, Smart 1, Ask first 2. */
    private static int strictness(Object mode) {
        return "hard".equals(mode) ? 2 : "smart".equals(mode) ? 1 : 0;
    }

    /** A shared-preferences file's values by name (strings, booleans, numbers, sets of strings). */
    static java.util.Map<String, Object> readPrefs(String xml) throws Exception {
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        org.xmlpull.v1.XmlPullParser p = android.util.Xml.newPullParser();
        p.setInput(new java.io.StringReader(xml));
        String name = null;
        java.util.Set<String> set = null;
        for (int t = p.getEventType(); t != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; t = p.next()) {
            if (t == org.xmlpull.v1.XmlPullParser.END_TAG && "set".equals(p.getName())) {
                if (name != null && set != null) out.put(name, set);
                set = null;
                continue;
            }
            if (t != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
            String tag = p.getName(), n = p.getAttributeValue(null, "name"), v = p.getAttributeValue(null, "value");
            if ("set".equals(tag)) {
                name = n;
                set = new java.util.HashSet<>();
            } else if ("string".equals(tag)) {
                String text = p.nextText();
                if (set != null) set.add(text);
                else if (n != null) out.put(n, text);
            } else if (n == null || v == null) {
                continue;
            } else if ("boolean".equals(tag)) out.put(n, Boolean.parseBoolean(v));
            else if ("int".equals(tag)) out.put(n, Integer.parseInt(v));
            else if ("long".equals(tag)) out.put(n, Long.parseLong(v));
            else if ("float".equals(tag)) out.put(n, Float.parseFloat(v));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void put(android.content.SharedPreferences.Editor e, String k, Object v) {
        if (v instanceof String) e.putString(k, (String) v);
        else if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
        else if (v instanceof Integer) e.putInt(k, (Integer) v);
        else if (v instanceof Long) e.putLong(k, (Long) v);
        else if (v instanceof Float) e.putFloat(k, (Float) v);
        else if (v instanceof java.util.Set) e.putStringSet(k, (java.util.Set<String>) v);
    }

    /** Puts linux/opencode-db.js (in the app) where the backup and restore run it, as this version has it. */
    private static void writeScript(Context c) throws Exception {
        LinuxPath.write(Linux.root(c), LinuxPath.followed(Linux.root(c), "/root/bin") + "/opencode-db.js", o -> {
            try (InputStream in = c.getAssets().open("linux/opencode-db.js")) {
                pump(in, o);
            }
        }, 0600);
    }

    private static void addTree(ZipOutputStream z, File dir, String prefix, java.util.Set<String> without) throws Exception {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (without.contains(f.getName())) continue;
            if (f.isDirectory()) addTree(z, f, prefix + f.getName() + "/", without);
            else addFile(z, f, prefix + f.getName());
        }
    }

    private static void addFile(ZipOutputStream z, File f, String name) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            pump(in, z);
        }
        z.closeEntry();
    }

    /** in to out; neither is closed. */
    private static void pump(InputStream in, OutputStream out) throws java.io.IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private static void copyFile(File from, File to) throws Exception {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            pump(in, out);
        }
    }
}
