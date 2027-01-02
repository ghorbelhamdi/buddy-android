package app.buddy.assistant;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What Buddy keeps on the phone, measured for the Storage page (issue #85), and the few things it can free. No UI.
 * <p>
 * Each part is measured on its own known folders (FilePlaces.tally: links are never followed). The header's total comes
 * from Android (StorageStatsManager, as App info shows it); "Buddy's Linux and the rest" is that total minus what the
 * rows measured, so nothing is walked twice. A chat's parts are found from what Buddy knows of it (snapshot, taken on
 * the main thread) and the ids its agent's records go by (sessions/&lt;id&gt;/*-session, read here, checked as the
 * helper checks them). Agent records and step pictures sit in shared rows too: a chat's "counted" bytes leave them
 * out, so the rest isn't short by them twice.
 */
final class Storage {
    private Storage() {
    }

    /** The agents' own folders, relative to Linux's root (generic paths only). */
    static final String[][] AGENT_DIRS = {
            {"claude", "root/.local/share/claude", "root/.claude", "root/.claude.json", "root/.cache/claude-cli-nodejs"},
            {"codex", "root/.codex", "usr/local/lib/node_modules/@openai"},
            {"opencode", "root/.local/share/opencode", "root/.cache/opencode", "root/.config/opencode",
                    "usr/local/lib/node_modules/@opencode", "usr/local/lib/node_modules/opencode-ai"},
            {"agy", "root/.gemini", "root/.local/bin/agy"},
            {"grok", "root/.grok"},
            {"copilot", "root/.copilot", "root/.cache/copilot", "usr/local/lib/node_modules/@github"},
            {"pi", "root/.pi", "usr/local/lib/node_modules/@earendil-works"},
            // Vibe's Python environment, its glibc and gcompat (linux/buddy-vibe), and its own folder
            {"vibe", "root/.vibe", "root/.local/share/buddy-vibe"},
            // Muse Code's launcher and binary (Account.MUSE_DIR), its sessions and its settings
            {"muse", "root/.local/share/muse-code", "root/.local/share/muse", "root/.config/muse"},
            // Hermes and its packages (linux/buddy-hermes), its own folder, and the one of Buddy's chats
            {"hermes", "root/.hermes", "root/.local/share/buddy-hermes", "root/.buddy/hermes"},
    };

    /**
     * The download caches Clear empties (inside Linux's root). Of Gradle's folder only what it downloads and makes again,
     * not the folder itself: the user's own settings and keys for signing can be in it (gradle.properties).
     */
    static final String[] CACHES = {"root/.npm/_cacache", "root/.cache/pip", "root/.gradle/caches", "root/.gradle/wrapper/dists"};

    /** The Android build tools' folder (linux/android-app/setup-toolchain.sh), also a place for the user's own SDK files. */
    private static final String ANDROID = "root/android-sdk";
    /**
     * What that script puts there: d8, apksigner and what its zip of the platform holds. android.jar first: a build
     * looks for that one, and says to run the script again when it's gone.
     */
    private static final String[] ANDROID_TOOLS = {"android-36/android.jar", "build-tools/lib/d8.jar", "build-tools/lib/apksigner.jar",
            "android-36/android-stubs-src.jar", "android-36/build.prop", "android-36/core-for-system-modules.jar",
            "android-36/data", "android-36/framework.aidl", "android-36/optional", "android-36/sdk.properties",
            "android-36/skins", "android-36/source.properties", "android-36/templates", "android-36/uiautomator.jar"};

    // ------------------------------------------------------------------ what Buddy knows of a chat (main thread)

    /** One chat, as read on the main thread: the measuring never touches Sessions. */
    static final class Chat {
        String id, label, agent, backend, folder;
        boolean archived, running, incognito, keepFiles;
        /** Its own folder (only its own: what deleting it may take along), or null. */
        File own;
        /** It works in a project folder, or in its own folder that another chat now works in too. */
        boolean sharedFolder;
        /** The attachment ids its messages name. */
        final List<String> attachments = new ArrayList<>();
        /** Its helpers and team members. */
        final List<Chat> members = new ArrayList<>();
    }

    static Chat snapshot(ChatHub hub, Sessions.Session s) {
        Chat ch = one(s);
        ch.own = hub.ownFolderOf(s);
        boolean ownPath = s.ownFolder && FilePlaces.isOwnPath(s.folder);
        ch.sharedFolder = !s.folder.isEmpty() && ch.own == null && (!ownPath || hub.folderUsers(s) > 0);
        if (s.parent.isEmpty()) {
            for (Sessions.Session o : hub.sessions.all) if (o.parent.equals(s.id)) ch.members.add(one(o));
        }
        return ch;
    }

    private static Chat one(Sessions.Session s) {
        Chat ch = new Chat();
        ch.id = s.id;
        ch.label = s.label();
        ch.agent = s.brainName();
        ch.backend = s.backend;
        ch.folder = s.folder;
        ch.archived = s.archived;
        ch.running = s.running;
        ch.incognito = s.incognito;
        ch.keepFiles = s.keepFiles;
        for (Sessions.Msg m : s.messages) for (String f : m.files) if (Attachments.validId(f) && !ch.attachments.contains(f)) ch.attachments.add(f);
        return ch;
    }

    /** Every chat with a row of its own (its helpers and team members are counted inside it). */
    static List<Chat> snapshot(ChatHub hub) {
        List<Chat> l = new ArrayList<>();
        for (Sessions.Session s : hub.sessions.all) if (s.parent.isEmpty()) l.add(snapshot(hub, s));
        return l;
    }

    // ------------------------------------------------------------------ measuring (off the main thread)

    /** The size of a file or folder, links not followed (0 when it isn't there); stops with stop.stop. */
    static long size(File f, FilePlaces.Tally stop) {
        FilePlaces.Tally t = new FilePlaces.Tally();
        tallyInto(f, t, stop);
        return t.bytes;
    }

    private static void tallyInto(File f, FilePlaces.Tally t, FilePlaces.Tally stop) {
        if (stop != null && stop.stop) return;
        FilePlaces.Entry e = FilePlaces.stat(f);
        if (e == null) return;
        t.items++;
        t.bytes += e.size;
        if (!e.dir) return;
        String[] kids = f.list();
        if (kids != null) for (String k : kids) tallyInto(new File(f, k), t, stop);
    }

    static long size(File base, String[] rels, FilePlaces.Tally stop) {
        long n = 0;
        for (String r : rels) n += size(new File(base, r), stop);
        return n;
    }

    /** What a folder holds, in bytes (links aren't followed; it stops counting at 50,000 files). */
    static long folderSize(File dir) {
        final long[] sum = {0, 0};
        try {
            java.nio.file.Files.walkFileTree(dir.toPath(), new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(java.nio.file.Path f, java.nio.file.attribute.BasicFileAttributes a) {
                    sum[0] += a.size();
                    return ++sum[1] > 50_000 ? java.nio.file.FileVisitResult.TERMINATE : java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(java.nio.file.Path f, java.io.IOException e) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } catch (Exception ignored) {
        }
        return sum[1] == 0 ? 0 : Math.max(1, sum[0]);
    }

    /** Buddy's size as Android counts it (the app and its data), or -1 when Android doesn't say. */
    static long total(Context c) {
        try {
            android.app.usage.StorageStatsManager m = c.getSystemService(android.app.usage.StorageStatsManager.class);
            android.app.usage.StorageStats st = m.queryStatsForPackage(android.os.storage.StorageManager.UUID_DEFAULT,
                    c.getPackageName(), android.os.Process.myUserHandle());
            return st.getAppBytes() + st.getDataBytes(); // (data includes the cache)
        } catch (Exception e) {
            return -1;
        }
    }

    static long free(Context c) {
        try {
            return new android.os.StatFs(c.getFilesDir().getPath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    /** The shared rows, in the order they're measured: key → its folders. Linux's only when it is installed. */
    static LinkedHashMap<String, File[]> sharedParts(Context c) {
        LinkedHashMap<String, File[]> m = new LinkedHashMap<>();
        File files = c.getFilesDir();
        m.put("steps", new File[]{new File(files, "steps")});
        if (!Linux.installed(c)) return m;
        File r = Linux.root(c);
        m.put("models", new File[]{new File(r, "root/.buddy/onphone"), new File(c.getNoBackupFilesDir(), "onphone"),
                new File(c.getNoBackupFilesDir(), "parakeet")});
        m.put("browser", new File[]{new File(r, "root/.buddy/browser")});
        File[] caches = new File[CACHES.length];
        for (int i = 0; i < CACHES.length; i++) caches[i] = new File(r, CACHES[i]);
        m.put("caches", caches);
        m.put("tmp", new File[]{new File(r, "tmp")});
        m.put("projects", new File[]{new File(r, "root/.buddy/work")});
        File android = new File(r, ANDROID);
        if (FilePlaces.stat(android) != null) m.put("android", new File[]{android});
        for (String[] a : AGENT_DIRS) {
            if (!SetupState.installed(c, a[0])) continue;
            File[] l = new File[a.length - 1];
            for (int i = 1; i < a.length; i++) l[i - 1] = new File(r, a[i]);
            m.put("agent:" + a[0], l);
        }
        return m;
    }

    /** A chat's parts. counted(): what isn't in any shared row (steps, agent records and the workspace are). */
    static final class Parts {
        /** Its own folder (-1: none of its own). */
        long folder = -1;
        long incoming, linuxAttachments, attachments, steps, record, working, messages, team;
        /** Its team's and helpers' bytes that sit in shared rows (their steps, records and workspace folders). */
        long teamShared;
        /** OpenCode and Hermes keep their records in a database: not measured per chat. */
        boolean recordInDb;
        /** The agents whose records record and recordInDb stand for (its earlier agents too). */
        final java.util.Set<String> recordAgents = new java.util.LinkedHashSet<>();

        /** Everything except the attachments Android keeps (forks share those): for sorting the chats. */
        long total() {
            return Math.max(0, folder) + incoming + linuxAttachments + steps + record + working + messages + team;
        }

        long all() {
            return total() + attachments;
        }

        /** What no shared row measures. */
        long counted() {
            return incoming + linuxAttachments + working + messages + team - teamShared;
        }
    }

    /** The agents' records, found by the ids chats name; built once per measuring. */
    static final class Records {
        private final File root;
        private final FilePlaces.Tally stop;
        private List<File> claudeProjects;
        private Map<String, Long> codex, pi;

        Records(Context c, FilePlaces.Tally stop) {
            root = Linux.root(c);
            this.stop = stop;
        }

        /** The bytes of the records forget removes for this chat (as buddy-run delete … forget does). */
        long of(File ses, boolean[] inDb) {
            return of(ses, inDb, null);
        }

        /**
         * As of(ses, inDb); agents (may be null) gets the agents whose records were found: forget removes every
         * agent's, the chat's earlier agents' too (.old), not only its agent's now.
         */
        long of(File ses, boolean[] inDb, java.util.Set<String> agents) {
            long n = 0, k = 0;
            for (String id : ids(ses, "claude-session", "[A-Za-z0-9-]+")) {
                for (File p : claudeProjects()) {
                    k += size(new File(p, id + ".jsonl"), stop);
                    if (id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) k += size(new File(p, id), stop);
                }
            }
            n += found(agents, "claude", k);
            k = 0;
            for (String t : ids(ses, "codex-thread", "[A-Za-z0-9-]+")) {
                Long b = codex().get(t);
                if (b != null) k += b;
                k += size(new File(root, "root/.codex/generated_images/" + t), stop);
            }
            n += found(agents, "codex", k);
            k = 0;
            for (String p : ids(ses, "copilot-session", "[A-Za-z0-9-]+")) k += size(new File(root, "root/.copilot/session-state/" + p), stop);
            n += found(agents, "copilot", k);
            k = 0;
            for (String p : ids(ses, "pi-session", "[A-Za-z0-9._-]+")) {
                for (Map.Entry<String, Long> f : pi().entrySet()) if (f.getKey().endsWith("_" + p + ".jsonl")) k += f.getValue();
            }
            n += found(agents, "pi", k);
            // Mistral Vibe's folders named by the session (unified/<id>, plugins/data/<id>); Muse Code's under its
            // dated folders (sessions/<year>/<month>/<day>/<id>)
            k = 0;
            for (String v : ids(ses, "vibe-session", "[A-Za-z0-9-]{8,}")) {
                k += size(new File(root, "root/.vibe/logs/session/unified/" + v), stop);
                k += size(new File(root, "root/.vibe/logs/session/plugins/data/" + v), stop);
            }
            n += found(agents, "vibe", k);
            k = 0;
            for (String m : ids(ses, "muse-session", "[A-Za-z0-9-]{8,}")) {
                File[] days = museDays();
                for (File d : days) k += size(new File(d, m), stop);
            }
            n += found(agents, "muse", k);
            // Grok's folder per session under the folder of where it ran; Antigravity's database per conversation, with
            // its notes (brain): as buddy-run's forget removes them
            k = 0;
            for (String g : ids(ses, "grok-session", "[A-Za-z0-9-]{8,}")) {
                File[] places = new File(root, "root/.grok/sessions").listFiles();
                if (places != null) for (File p : places) {
                    FilePlaces.Entry e = FilePlaces.stat(p);
                    if (e != null && e.dir) k += size(new File(p, g), stop);
                }
            }
            n += found(agents, "grok", k);
            k = 0;
            for (String a : ids(ses, "agy-conversation", "[A-Za-z0-9-]{8,}")) {
                for (String x : new String[]{".db", ".db-shm", ".db-wal"})
                    k += size(new File(root, "root/.gemini/antigravity-cli/conversations/" + a + x), stop);
                k += size(new File(root, "root/.gemini/antigravity-cli/brain/" + a), stop);
            }
            n += found(agents, "agy", k);
            if (!ids(ses, "opencode-session", "[A-Za-z0-9_-]+").isEmpty()) {
                if (inDb != null) inDb[0] = true;
                if (agents != null) agents.add("opencode");
            }
            // (its file names the tools and the model too, beside the session's id)
            if (!ids(ses, "hermes-session", "[A-Za-z0-9_-]{8,}").isEmpty()) {
                if (inDb != null) inDb[0] = true;
                if (agents != null) agents.add("hermes");
            }
            return n;
        }

        private static long found(java.util.Set<String> agents, String agent, long bytes) {
            if (bytes > 0 && agents != null) agents.add(agent);
            return bytes;
        }

        private List<File> claudeProjects() {
            if (claudeProjects == null) {
                claudeProjects = new ArrayList<>();
                File[] l = new File(root, "root/.claude/projects").listFiles();
                if (l != null) for (File f : l) {
                    FilePlaces.Entry e = FilePlaces.stat(f);
                    if (e != null && e.dir) claudeProjects.add(f);
                }
            }
            return claudeProjects;
        }

        /** Codex's conversations: thread id (the end of rollout-<time>-<id>.jsonl) → bytes. */
        private Map<String, Long> codex() {
            if (codex == null) {
                codex = new HashMap<>();
                walk(new File(root, "root/.codex/sessions"), 0, (name, bytes) -> {
                    if (!name.startsWith("rollout-") || !name.endsWith(".jsonl") || name.length() < 50) return;
                    String id = name.substring(name.length() - 42, name.length() - 6);
                    Long was = codex.get(id);
                    codex.put(id, (was == null ? 0 : was) + bytes);
                });
            }
            return codex;
        }

        private File[] museDays;

        /** Muse Code's day folders (sessions/<year>/<month>/<day>), where each session has a folder named by its id. */
        private File[] museDays() {
            if (museDays == null) {
                List<File> l = new ArrayList<>();
                File[] years = new File(root, "root/.local/share/muse/sessions").listFiles();
                if (years != null) for (File y : years) {
                    File[] months = y.listFiles();
                    if (months != null) for (File m : months) {
                        File[] days = m.listFiles();
                        if (days != null) for (File d : days) if (d.isDirectory()) l.add(d);
                    }
                }
                museDays = l.toArray(new File[0]);
            }
            return museDays;
        }

        /** Pi's conversations (<time>_<id>.jsonl): file name → bytes. */
        private Map<String, Long> pi() {
            if (pi == null) {
                pi = new HashMap<>();
                walk(new File(root, "root/.pi/agent/sessions"), 0, (name, bytes) -> {
                    if (name.endsWith(".jsonl")) {
                        Long was = pi.get(name);
                        pi.put(name, (was == null ? 0 : was) + bytes);
                    }
                });
            }
            return pi;
        }

        private interface Found {
            void file(String name, long bytes);
        }

        private void walk(File dir, int depth, Found f) {
            if (stop.stop || depth > 6) return;
            String[] kids = dir.list();
            if (kids == null) return;
            for (String k : kids) {
                File x = new File(dir, k);
                FilePlaces.Entry e = FilePlaces.stat(x);
                if (e == null) continue;
                if (e.dir) walk(x, depth + 1, f);
                else if (e.regular) f.file(k, e.size);
            }
        }
    }

    /** The ids in sessions/<id>/<name> and <name>.old, each one checked as the helper checks it. */
    /**
     * As ids, all of them whatever the files' size (read a line at a time), for what must be complete: a backup's
     * exclusions. null when a file is there but can't be read through.
     */
    static List<String> allIds(File ses, String name, String valid) {
        List<String> l = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String n : new String[]{name, name + ".old"}) {
            File f = new File(ses, n);
            FilePlaces.Entry e;
            try {
                e = new FilePlaces.Entry(f, android.system.Os.lstat(f.getPath()));
            } catch (android.system.ErrnoException x) {
                if (x.errno == android.system.OsConstants.ENOENT) continue; // (none)
                return null; // (there, perhaps, but it can't be looked at: never taken for none)
            } catch (RuntimeException x) {
                return null;
            }
            if (!e.regular) return null; // (a link or a folder in its place: not read, not trusted)
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(f), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; )
                    for (String id : line.trim().split("\\s+")) if (id.matches(valid) && seen.add(id)) l.add(id);
            } catch (Exception x) {
                return null;
            }
        }
        return l;
    }

    static List<String> ids(File ses, String name, String valid) {
        List<String> l = new ArrayList<>();
        for (String n : new String[]{name, name + ".old"}) {
            File f = new File(ses, n);
            FilePlaces.Entry e = FilePlaces.stat(f);
            if (e == null || !e.regular || e.size > 64_000) continue;
            try {
                String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                for (String id : text.trim().split("\\s+")) if (id.matches(valid) && !l.contains(id)) l.add(id);
            } catch (Exception ignored) {
            }
        }
        return l;
    }

    /** One chat's parts, its helpers' and team members' with it. records may be null (no Linux). */
    static Parts measure(Context c, Chat ch, Records records, FilePlaces.Tally stop, boolean withAttachments) {
        Parts p = new Parts();
        File files = c.getFilesDir();
        p.steps = size(StepLog.dir(c, ch.id), stop);
        p.messages = size(new File(files, "chats/" + ch.id + ".json"), stop);
        if (withAttachments) for (String a : ch.attachments) p.attachments += size(new File(files, "attachments/" + a), stop);
        if (records == null || !FilePlaces.validChat(ch.id)) return p;
        File root = Linux.root(c);
        File ses = new File(root, "root/.buddy/sessions/" + ch.id);
        p.incoming = size(new File(ses, "incoming"), stop);
        p.linuxAttachments = size(new File(ses, "files"), stop);
        p.working = Math.max(0, size(ses, stop) - p.incoming - p.linuxAttachments);
        boolean[] inDb = {false};
        p.record = records.of(ses, inDb, p.recordAgents);
        p.recordInDb = inDb[0];
        if (ch.own != null) p.folder = size(ch.own, stop);
        for (Chat m : ch.members) {
            if (!FilePlaces.validChat(m.id)) continue;
            long steps = size(StepLog.dir(c, m.id), stop);
            long rec = records.of(new File(root, "root/.buddy/sessions/" + m.id), null);
            long sub = size(new File(root, "root/.buddy/work/sub-agents/" + m.id), stop);
            p.team += steps + rec + sub + size(new File(root, "root/.buddy/sessions/" + m.id), stop)
                    + size(new File(files, "chats/" + m.id + ".json"), stop);
            p.teamShared += steps + rec + sub;
        }
        if (ch.folder.isEmpty()) { // (with a folder, its team works in <folder>/team: counted with that folder)
            long t = size(new File(root, "root/.buddy/work/team-" + ch.id), stop);
            p.team += t;
            p.teamShared += t;
        }
        return p;
    }

    // ------------------------------------------------------------------ freeing

    /**
     * Something else may be using what Clear and Wipe remove: a chat works, an agent installs or updates, a terminal is
     * open (npm could be running in it), or a backup or restore runs. Main thread.
     */
    static boolean busy(ChatHub hub) {
        for (Sessions.Session s : hub.sessions.all) if (s.running) return true;
        for (Account a : Account.ALL) if (a.busy() || a.updating) return true;
        return !TermSession.all.isEmpty() || Backup.running();
    }

    /**
     * Claude Code or Codex runs outside a chat (Remote Control, Claude Code's dictation): it may keep files in /tmp.
     * Only /tmp waits for it (a Remote Control session stays up as long as its switch is on).
     */
    static boolean remoteBusy() {
        return RemoteSession.running() || CodexRemote.running() || ClaudeDictation.running();
    }

    /**
     * busy (and for /tmp, remoteBusy), asked from a worker thread (it reads the chats on the main thread); true when the
     * answer doesn't come.
     */
    /** The chats running now, read on the main thread (from a worker); null if that didn't answer in time. */
    static java.util.Set<String> runningNow(Context c) {
        final java.util.Set<String> out = new java.util.HashSet<>();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                for (Sessions.Session s : ChatHub.get(c).sessions.all) if (s.running) out.add(s.id);
            } finally {
                done.countDown();
            }
        });
        try {
            return done.await(5, java.util.concurrent.TimeUnit.SECONDS) ? out : null;
        } catch (InterruptedException e) {
            return null;
        }
    }

    static boolean busyNow(Context c, boolean tmp) {
        final boolean[] b = {true};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                b[0] = busy(ChatHub.get(c)) || tmp && remoteBusy();
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(5, java.util.concurrent.TimeUnit.SECONDS)) return true;
        } catch (InterruptedException e) {
            return true;
        }
        return b[0];
    }

    /** Empties npm's, pip's and Gradle's download caches (links in them are removed, never followed). Null, or what is left. */
    static String clearCaches(Context c) {
        File r = Linux.root(c);
        StringBuilder left = new StringBuilder();
        for (String rel : CACHES) {
            boolean gone = false;
            try {
                int slash = rel.lastIndexOf('/');
                File f = new File(LinuxPath.file(r, LinuxPath.followed(r, rel.substring(0, slash))), rel.substring(slash + 1));
                Linux.deleteTree(f);
                gone = FilePlaces.stat(f) == null;
            } catch (java.io.IOException ignored) {
            }
            if (!gone) left.append(left.length() == 0 ? "" : ", ").append('/').append(rel);
        }
        return left.length() == 0 ? null : left.toString();
    }

    /** What the setup of the Android build tools put there and is still there: never through a link, which leads elsewhere. */
    private static List<File> androidFiles(Context c) {
        List<File> l = new ArrayList<>();
        File sdk = new File(Linux.root(c), ANDROID);
        for (String rel : ANDROID_TOOLS) {
            File f = new File(sdk, rel);
            boolean real = FilePlaces.stat(f) != null;
            for (File d = f.getParentFile(); real && !d.equals(sdk.getParentFile()); d = d.getParentFile()) {
                FilePlaces.Entry e = FilePlaces.stat(d);
                real = e != null && e.dir;
            }
            if (real) l.add(f);
        }
        return l;
    }

    static boolean hasAndroidTools(Context c) {
        return Linux.installed(c) && !androidFiles(c).isEmpty();
    }

    /**
     * Removes the Android build tools; the user's own files beside them stay, and so do Java and aapt2, which are Alpine's
     * packages. The next app build downloads them again. Null, or what is left.
     */
    static String clearAndroid(Context c) {
        for (File f : androidFiles(c)) Linux.deleteTree(f);
        File sdk = new File(Linux.root(c), ANDROID);
        // (the folders the script made go only when nothing is in them any more: delete() takes no other)
        for (File d : new File[]{new File(sdk, "build-tools/lib"), new File(sdk, "build-tools"), new File(sdk, "android-36"), sdk}) {
            FilePlaces.Entry e = FilePlaces.stat(d);
            if (e != null && e.dir) d.delete();
        }
        StringBuilder left = new StringBuilder();
        for (File f : androidFiles(c)) left.append(left.length() == 0 ? "" : ", ").append(f.getName());
        return left.length() == 0 ? null : left.toString();
    }

    /**
     * Removes what in Linux's /tmp nothing changed in for a day (an entry with anything newer in it stays). Null, or
     * the shell's own output when it didn't finish.
     */
    static String clearTmp(Context c) throws Exception {
        // (each name with ./ in front: one starting with "-" is never read as an option by find, [ or rm)
        String out = Linux.exec(c, "cd /tmp && for e in ./* ./.[!.]* ./..?*; do [ -e \"$e\" ] || [ -L \"$e\" ] || continue; "
                + "[ -z \"$(find \"$e\" -mmin -1440 2>/dev/null | head -n 1)\" ] || continue; rm -rf -- \"$e\" || exit 1; "
                + "done && echo CLEARED", 900);
        String t = out.trim();
        return t.endsWith("[exit 0]") && t.contains("CLEARED") ? null : t;
    }

    /** Deletes the step folders of every chat that isn't working (and of chats that are gone). */
    static void deleteSteps(Context c, java.util.Set<String> working) {
        String[] l = new File(c.getFilesDir(), "steps").list();
        if (l != null) for (String id : l) if (!working.contains(id)) StepLog.deleteChat(c, id);
    }
}
