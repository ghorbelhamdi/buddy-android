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
    private static final String[] PREFS = Edition.FULL ? new String[]{"buddy", "buddy_sessions", "browser", "routines"}
            : new String[]{"buddy", "buddy_sessions", "browser"};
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
    /**
     * Settings that never leave this phone in a backup and are never taken from one: the tokens that open Buddy's
     * phone tools and its background helper (anyone holding the file would hold them), and what belongs to this
     * phone's own set-up (its pairing, its services).
     */
    private static final java.util.Set<String> OWN = new java.util.HashSet<>(java.util.Arrays.asList(
            "token", "bg_token", "bg_paired", "bg_adb_port", "providers", "tailnet_devices",
            "speech_server", // (where replies go to be read aloud: a backup file can't send them to someone else)
            // (what this phone did after its last restart, and whether its accessibility service is on)
            "bg_restart_boot", "bg_restart_tries", "a11y_wanted", "phone_control_off", "a11y_consent_v3", "a11y_restored_at",
            "bg_why", "bg_why_at", "bg_why_pair", // (why this phone's background mode didn't start)
            "bg_shared_power", // (how this phone's hidden screens are powered)
            "bg_mute_repaired", // (this phone's apps an older Buddy left silent have been mended, see HiddenMute)
            // what this phone's OpenCode is signed in to, and the models that brings (its sign-ins stay this phone's)
            "opencode_account", "opencode_go", "opencode_models", "opencode_free_only",
            // the user's yes to what notification access is for: said on this phone, for this phone (RulesActivity)
            "notice_consent", "notice_consent_v2",
            // which app on this phone lends its screen (Buddy Code's McpLink): the user's yes is that app's, for this phone
            "tool_provider", "tool_provider_cert", "tool_provider_label",
            // incognito chats' leftovers still being removed (their ids and folder names: PrivateLeft)
            "private_left"));

    /** Never in a backup's settings: this phone's own (OWN, with each paired computer's key in tailnet_devices). */
    static boolean ownKey(String k) {
        // (Buddy Code's switch for the user's own terminals: a restored phone has a new token, which none of them knows)
        if (Edition.ON_DEMAND_SERVICE && "terminal_tools".equals(k)) return true;
        return OWN.contains(k) || k.startsWith("agent_default_");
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
    /**
     * Settings a backup can't loosen: on restore this phone's own values stay. A backup is a file from outside, and
     * one made to harm (or just made on a phone set up differently) shouldn't switch on phone commands, Linux tools
     * or Trust for everything, add an MCP server or a "never ask" button.
     */
    private static final java.util.Set<String> SAFETY = new java.util.HashSet<>(java.util.Arrays.asList(
            "bg_shell", "bg_shell_ask", "agents_tap_buddy", "dev", "autonomous_default", "guard_builtin", "guard_allow",
            "ssh_server", "remote_session", "codex_remote", "mcp_servers", "ask_new_apps", "tailnet_tools", "outside_background",
            "outside_screen", // (the phone's screen for sessions outside Buddy)
            "notice_reply", // (what other apps with notification access can write to Buddy)
            "sms_codes", // (whether sms_list shows codes in messages)
            "bg_fixed", // (the phone's debugging on a port other devices on the network can reach)
            "bg_restart", // (Buddy switching Wireless debugging on by itself after a restart)
            "bg_install")); // (installing apps without Android's dialog)

    private Backup() {
    }

    /** Backups and restores under way (the Storage page clears nothing meanwhile): a count, as two can overlap. */
    private static final java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();

    static boolean running() {
        return runs.get() > 0;
    }

    /** Writes the backup to Downloads/Buddy and returns its name. */
    static String create(Context c) throws Exception {
        return create(c, null);
    }

    /** As above, reporting phase progress for the manual storage review. */
    static String create(Context c, BackupProgress progress) throws Exception {
        runs.incrementAndGet();
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(c, CoreService.Why.BACKUP,
                "backup " + Thread.currentThread().getId(), c.getString(R.string.core_why_backup));
        boolean ok = false;
        try {
            String name = make(c, progress);
            ok = true;
            return name;
        } finally {
            if (progress != null) progress.finish(ok);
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
     * What a backup must leave out, as one text: the incognito chats (and their members), their folders, attachments
     * and agents' records, and what deleted ones left (PrivateLeft). Read from the chats on the main thread.
     */
    private static String privateNow(Context c) throws Exception {
        final StringBuilder b = new StringBuilder();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                java.util.List<Sessions.Session> chats = new java.util.ArrayList<>(ChatHub.get(c).sessions.all);
                java.util.List<String> rows = new java.util.ArrayList<>();
                for (Sessions.Session s : chats) {
                    boolean hidden = s.incognito;
                    for (Sessions.Session p : chats) hidden |= p.incognito && p.id.equals(s.parent);
                    if (!hidden) continue;
                    StringBuilder r = new StringBuilder(s.id).append('|').append(s.folder).append('|').append(s.madeFolder)
                            .append('|').append(s.ownFolder);
                    for (Sessions.Msg m : s.messages) for (String f : m.files) r.append(',').append(f);
                    rows.add(r.toString());
                }
                for (PrivateLeft.Entry e : PrivateLeft.all(c)) rows.add("left|" + e.id + "|" + e.folders);
                java.util.Collections.sort(rows);
                for (String r : rows) b.append(r).append('\n');
            } finally {
                done.countDown();
            }
        });
        if (!done.await(10, java.util.concurrent.TimeUnit.SECONDS)) throw new Exception(c.getString(R.string.backup_private_changed));
        StringBuilder ids = new StringBuilder(b);
        for (String line : b.toString().split("\n")) { // (and the ids its agents' records are found by: a new conversation)
            String id = line.startsWith("left|") ? line.substring(5).split("\\|")[0] : line.split("\\|")[0];
            if (id.isEmpty()) continue;
            File ses = new File(Linux.root(c), "root/.buddy/sessions/" + id);
            for (String n : new String[]{"claude-session", "codex-thread", "copilot-session", "pi-session", "vibe-session",
                    "muse-session", "grok-session", "agy-conversation", "opencode-session", "hermes-session"})
                ids.append(id).append(':').append(n).append('=').append(Storage.allIds(ses, n, ".+")).append('\n');
        }
        return ids.toString();
    }

    /**
     * A private chat's folder in Linux left out, and its agents' own records of it: files and folders named by the
     * conversation's id (OpenCode's in its database, cleaned by id).
     */
    private static void records(Context c, String chat, StringBuilder without, StringBuilder ocWithout) throws Exception {
        without.append(exclude("root/.buddy/sessions/" + chat));
        File ses = new File(Linux.root(c), "root/.buddy/sessions/" + chat);
        // (every id, however long the list: a Lite chat adds one each turn; one that can't be read stops the backup)
        for (String n : new String[]{"claude-session", "codex-thread", "copilot-session", "pi-session", "vibe-session",
                "muse-session", "grok-session", "agy-conversation"}) {
            List<String> l = Storage.allIds(ses, n, "[A-Za-z0-9._-]{8,}");
            if (l == null) throw new Exception(c.getString(R.string.backup_private_unsafe, "root/.buddy/sessions/" + chat + "/" + n));
            for (String id : l) without.append("--exclude='*").append(id).append("*' ");
        }
        List<String> oc = Storage.allIds(ses, "opencode-session", "[A-Za-z0-9_-]{8,}");
        if (oc == null) throw new Exception(c.getString(R.string.backup_private_unsafe, "root/.buddy/sessions/" + chat + "/opencode-session"));
        for (String id : oc) ocWithout.append(' ').append(id);
    }

    private static String make(Context c, BackupProgress progress) throws Exception {
        String name = "buddy-backup-" + new SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(new Date()) + ".zip";
        File tmp = new File(c.getCacheDir(), "backup.zip");
        File linux = new File(c.getCacheDir(), "linux.tar.gz"), ocLinux = new File(c.getCacheDir(), "linux-opencode.tar.gz");
        linux.delete();
        ocLinux.delete();
        opencodeLeftOut = false;
        // an incognito chat isn't in a backup: neither its file, nor what was attached to it, nor its folder in Linux.
        // What is private is looked at again at the end: one made or used meanwhile stops the backup (privateNow)
        final String privateAtStart = privateNow(c);
        java.util.Set<String> private_ = new java.util.HashSet<>();
        StringBuilder without = new StringBuilder(), ocWithout = new StringBuilder();
        java.util.List<Sessions.Session> chats = new java.util.ArrayList<>(ChatHub.get(c).sessions.all);
        // what goes in of Buddy's own files: the saved files of the chats in it, and only what those chats show
        java.util.List<String> chatFiles = new java.util.ArrayList<>();
        java.util.Set<String> shown = new java.util.HashSet<>();
        for (Sessions.Session s : chats) {
            boolean hidden = s.incognito;
            for (Sessions.Session p : chats) hidden |= p.incognito && p.id.equals(s.parent); // (its team and its helpers)
            if (!hidden) {
                chatFiles.add(s.id + ".json"); // (its attachments: from its saved file, below)
                continue;
            }
            private_.add(s.id + ".json");
            for (Sessions.Msg m : new java.util.ArrayList<>(s.messages)) private_.addAll(m.files);
            records(c, s.id, without, ocWithout);
            // (a helper's or a look-up member's own folder, Helpers.folder: named by its id, in no chat's folder)
            without.append(exclude("root/.buddy/work/sub-agents/" + s.id));
            // (its name keeps letters of any language, FilePlaces.ownName, and Files can rename it to anything)
            if (s.ownFolder && !s.folder.isEmpty()) without.append(exclude("root/.buddy/work/" + s.folder));
            // (and the folder it made for itself, when it moved to a project since: that one is its own still)
            if (!s.madeFolder.isEmpty() && !s.madeFolder.equals(s.folder)) without.append(exclude("root/.buddy/work/" + s.madeFolder));
        }
        // what deleted incognito chats left in Linux, until its removal is confirmed (PrivateLeft)
        for (PrivateLeft.Entry e : PrivateLeft.all(c)) {
            records(c, e.id, without, ocWithout); // (its folder is kept until its records are gone: their ids are in it)
            without.append(exclude("root/.buddy/work/sub-agents/" + e.id)); // (a deleted helper's, while it goes)
            for (String f : e.folders) without.append(exclude("root/.buddy/work/" + f));
        }
        if (Linux.installed(c)) {
            if (progress != null) progress.phase(R.string.backup_phase_linux,
                    new File(Linux.root(c), "tmp/buddy-backup.tar.gz"), 0);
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
            File made = new File(Linux.root(c), "tmp/buddy-backup.tar.gz");
            if (!out.contains("DONE")) throw new Exception(out);
            if (made.isFile()) {
                if (!made.renameTo(linux)) copyFile(made, linux);
                made.delete();
            }
            // OpenCode's database, without its sign-ins, in an archive of its own (busybox tar takes no -C between
            // files). It can't be made (an old Node without node:sqlite): it stays out, never the file as it is
            writeScript(c);
            if (progress != null) progress.phase(R.string.backup_phase_opencode,
                    new File(Linux.root(c), "tmp/buddy-oc.tar.gz"), 0);
            String oc = Linux.exec(c, "o=/tmp/buddy-oc; rm -rf $o /tmp/buddy-oc.tar.gz; if [ -f /" + OC_DB + " ]; then "
                    + "mkdir -p $o/" + OC_DB.substring(0, OC_DB.lastIndexOf('/')) + " && r=$(node --no-warnings " + OC_SCRIPT
                    + " copy /" + OC_DB + " $o/" + OC_DB + ocWithout + " 2>&1) && [ \"$(printf '%s\\n' \"$r\" | tail -1)\" = OK ] "
                    + "&& (cd $o && tar czf /tmp/buddy-oc.tar.gz " + OC_DB + ") && echo OC_DONE || { echo OC_LEFT_OUT; printf '%s\\n' \"$r\"; }; "
                    + "fi; rm -rf $o", 1800);
            File ocMade = new File(Linux.root(c), "tmp/buddy-oc.tar.gz");
            if (oc.contains("OC_DONE") && ocMade.isFile()) {
                if (!ocMade.renameTo(ocLinux)) copyFile(ocMade, ocLinux);
            } else if (oc.contains("OC_LEFT_OUT") || oc.contains("[timed out")) {
                opencodeLeftOut = true;
                android.util.Log.w("Buddy", "backup: OpenCode's database left out: " + oc);
            }
            ocMade.delete();
        }
        File prefsDir = new File(c.getApplicationInfo().dataDir, "shared_prefs");
        if (progress != null) progress.phase(R.string.backup_phase_chats, tmp, 0);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            z.putNextEntry(new ZipEntry("buddy-backup.txt"));
            z.write(("Buddy " + BuildInfo.VERSION + " backup\n").getBytes());
            for (String p : PREFS) {
                File f = new File(prefsDir, p + ".xml");
                if (!f.isFile()) continue;
                String xml = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
                // services and their choices only make sense with their keys, which stay on this phone, nor the tokens,
                // the paired computers' keys and this phone's pairing: the one list the restore keeps out too (OWN)
                if (p.equals("buddy")) xml = withoutOwn(xml);
                z.putNextEntry(new ZipEntry("prefs/" + p + ".xml"));
                z.write(xml.getBytes("UTF-8"));
            }
            // (a chat's file as saved, never one half written, ".tmp", nor what was taken out of a message before it went;
            // read once, and its attachments taken from those very bytes: a message saved meanwhile brings its own)
            for (String n : chatFiles) {
                File f = new File(new File(c.getFilesDir(), "chats"), n);
                if (!f.isFile() || private_.contains(n)) continue;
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
            if (progress != null) progress.phase(R.string.backup_phase_archives, null,
                    linux.length() + ocLinux.length());
            if (linux.isFile()) addFile(z, linux, "linux.tar.gz", progress);
            if (ocLinux.isFile()) addFile(z, ocLinux, "linux-opencode.tar.gz", progress);
        } finally {
            linux.delete();
            ocLinux.delete();
        }
        // something became private while the backup was made (an incognito chat begun or used, a chat switched to it):
        // it may be in the backup, which goes
        if (!privateAtStart.equals(privateNow(c))) {
            tmp.delete();
            throw new Exception(c.getString(R.string.backup_private_changed));
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Buddy");
        v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
        Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new Exception("Couldn't write to Downloads.");
        try (OutputStream o = c.getContentResolver().openOutputStream(u); InputStream in = new FileInputStream(tmp)) {
            if (progress != null) progress.phase(R.string.backup_phase_saving, null, tmp.length());
            pump(in, o, progress);
        } finally {
            tmp.delete();
        }
        return name;
    }

    /**
     * Puts a backup's chats, settings and files in place of this phone's, then restarts Buddy so they're read fresh.
     * Its Linux part needs Buddy's Linux set up first: false when it was skipped for that.
     */
    static boolean restore(Context c, Uri uri) throws Exception {
        // the backup's chats take the place of this phone's: an incognito chat would go without its own clean-up (its
        // folder and its agents' records left behind, then in the next backup). Closed first, it cleans up after itself
        for (Sessions.Session s : new java.util.ArrayList<>(ChatHub.get(c).sessions.all))
            if (s.incognito) throw new IllegalArgumentException(c.getString(R.string.backup_restore_incognito));
        runs.incrementAndGet();
        if (Edition.ON_DEMAND_SERVICE) CoreService.need(c, CoreService.Why.BACKUP,
                "backup " + Thread.currentThread().getId(), c.getString(R.string.core_why_restore));
        try {
            return restoreNow(c, uri);
        } finally {
            runs.decrementAndGet();
            if (Edition.ON_DEMAND_SERVICE) CoreService.release(c, CoreService.Why.BACKUP, "backup " + Thread.currentThread().getId());
        }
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
            File in = new File(Linux.root(c), "tmp/buddy-restore.tar.gz"), ocIn = new File(Linux.root(c), "tmp/buddy-restore-oc.tar.gz");
            in.delete();
            ocIn.delete();
            if (linux.isFile()) copyFile(linux, in);
            if (ocLinux.isFile()) copyFile(ocLinux, ocIn);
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
        // the chats are the backup's: its chat files (2.2.26 on), or none, and then the chats in its settings (before);
        // the chats in memory save nothing more until the restart, so they can't write over them
        ChatHub.get(c).sessions.freeze();
        File chats = new File(c.getFilesDir(), "chats");
        Linux.deleteTree(chats);
        chats.mkdirs();
        File savedChats = new File(staging, "files/chats");
        File[] cs = savedChats.listFiles();
        if (cs != null) for (File f : cs) if (f.isFile() && f.getName().endsWith(".json")) {
            File to = new File(chats, f.getName());
            try { // every restored chat asks as App permissions say: "Routine allowed" is chosen on this phone, by hand
                org.json.JSONObject o = new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
                o.remove("approvals");
                o.remove("shell_ask"); // (nor does it run phone commands without cards: chosen on this phone, by hand)
                if (!Edition.FULL) { // what the full Buddy's Chat options set about other apps' screens, which nothing here shows
                    o.remove("background");
                    o.remove("allowed");
                }
                // nor does a chat switch on a tool for itself that this phone has off (say, reading SMS): only its
                // "off" choices come along (Chat options → Tools)
                org.json.JSONObject tl = o.optJSONObject("tools");
                if (tl != null) {
                    org.json.JSONObject off = new org.json.JSONObject();
                    for (java.util.Iterator<String> k = tl.keys(); k.hasNext(); ) {
                        String n = k.next();
                        if (!tl.optBoolean(n, true)) off.put(n, false);
                    }
                    o.put("tools", off);
                }
                // nor does a chat bring Linux tools along onto a phone that starts chats without them: a chat with a
                // scheduled task would run with a shell there unseen. The user switches them on again in the chat
                if (!Prefs.devMode(c)) o.put("dev", false);
                try (OutputStream w = new FileOutputStream(to)) {
                    w.write(o.toString().getBytes("UTF-8"));
                }
            } catch (org.json.JSONException notAChat) {
                copyFile(f, to);
            }
        }
        for (String p : PREFS) {
            File f = new File(staging, "prefs/" + p + ".xml");
            if (!f.isFile()) continue;
            String xml = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
            if (p.equals("buddy")) { // Buddy's settings: the backup's, except what stays this phone's (see merge)
                android.content.SharedPreferences sp = c.getSharedPreferences(p, Context.MODE_PRIVATE);
                java.util.Map<String, Object> merged = merge(c, readPrefs(xml), sp.getAll());
                android.content.SharedPreferences.Editor e = sp.edit().clear();
                for (java.util.Map.Entry<String, Object> v : merged.entrySet()) put(e, v.getKey(), v.getValue());
                e.commit();
                continue;
            }
            c.getSharedPreferences(p, Context.MODE_PRIVATE); // loaded, so nothing pending writes over the new file later
            try (OutputStream o = new FileOutputStream(new File(prefsDir, p + ".xml"))) {
                o.write(xml.getBytes("UTF-8"));
            }
        }
        boolean skipped = hasLinux && !linuxDone;
        Linux.deleteTree(staging);
        return !skipped;
    }

    /** Starts Buddy again in a new process, so the restored settings and chats are what it reads. */
    static void restart(Context c) {
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        android.app.PendingIntent pi = android.app.PendingIntent.getActivity(c, 0, i,
                android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_CANCEL_CURRENT);
        android.app.AlarmManager am = (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 800, pi);
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    /**
     * A backup's settings as they go onto this phone. This phone's own stay for its tokens, pairing and API key
     * services (OWN), for every switch that decides what an agent may do (SAFETY) and for where downloads and requests go
     * (see stays). An app gets the stricter of the two modes, so Trust only if this phone trusts it already, and
     * notification rules that differ from this phone's arrive paused: both act without asking, so they start with
     * the user's own OK here.
     */
    private static java.util.Map<String, Object> merge(Context c, java.util.Map<String, Object> backup, java.util.Map<String, ?> mine) {
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, Object> e : backup.entrySet()) {
            String k = e.getKey();
            if (stays(k)) continue;
            if (!Edition.FULL && Edition.restoreSkips(k, e.getValue())) continue; // (a setting of the full Buddy's alone)
            if (k.startsWith("app_safety_")) { // the stricter of the two; Trust only where this phone trusts already
                // (an app with no setting here has the mode Buddy gives it by default: Hard for a bank or a
                // messenger, which a backup's Smart must not undo)
                Object here = mine.get(k);
                if (here == null) here = Guard.mode(c, k.substring("app_safety_".length()), null);
                if (strictness(here) >= strictness(e.getValue())) continue;
            }
            out.put(k, e.getValue());
        }
        for (java.util.Map.Entry<String, ?> e : mine.entrySet()) {
            String k = e.getKey();
            // this phone's own choice for an app stays where the backup has none, or a looser one
            if (stays(k) || k.startsWith("app_safety_") && !out.containsKey(k)) out.put(k, e.getValue());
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

    /** A setting that is never taken from a backup: this phone's own value stays (or none). */
    private static boolean stays(String k) {
        return ownKey(k) || SAFETY.contains(k)
                // where Buddy's Linux downloads from, where an agent's requests go, and who reviews its steps
                || k.startsWith("mirror") || k.startsWith("api_base_") || k.startsWith("reviewer")
                // which phone tools agents get (Settings → Tools and connections → Tools)
                || k.startsWith("tool_on:");
    }

    /** An app's mode by how much it asks: none or Trust 0, Smart 1, Hard 2. */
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
        File out = new File(Linux.root(c), OC_SCRIPT.substring(1));
        out.getParentFile().mkdirs();
        try (InputStream in = c.getAssets().open("linux/opencode-db.js"); OutputStream o = new FileOutputStream(out)) {
            pump(in, o);
        }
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
        addFile(z, f, name, null);
    }

    private static void addFile(ZipOutputStream z, File f, String name, BackupProgress progress) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            pump(in, z, progress);
        }
        z.closeEntry();
    }

    /** in to out; neither is closed. */
    private static void pump(InputStream in, OutputStream out) throws Exception {
        pump(in, out, null);
    }

    private static void pump(InputStream in, OutputStream out, BackupProgress progress) throws Exception {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (progress != null) progress.add(n);
        }
    }

    private static void copyFile(File from, File to) throws Exception {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            pump(in, out);
        }
    }
}
