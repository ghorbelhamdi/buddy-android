package app.buddy.assistant;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.*;
import java.util.*;
import java.security.MessageDigest;
import static app.buddy.assistant.ReviewPolicy.*;

/** Read-only. Paths stay in memory and only the user can request a copy of the report. */
final class ReviewScan {
    static final class Hit {
        final String path, copy;
        final long size, disk;
        final int type;

        Hit(String p, String c, StructStat a, int t) {
            path = p;
            copy = c;
            type = t;
            size = a.st_size;
            disk = a.st_blocks * 512L;
        }
    }

    final ArrayList<Hit> hits = new ArrayList<>();
    final HashSet<String> folders = new HashSet<>();
    final Map<Long, List<File>> backups = new HashMap<>();
    final Map<File, byte[]> digests = new HashMap<>();
    final Context app;
    File root;
    final long now = System.currentTimeMillis();
    long disk, logical, budget = 512 * MB;
    int visited, tmpFiles, chatFiles, chatDirs, tmpLarge, tmpOld;
    boolean tmpRead, chatsRead;
    boolean partial;
    volatile boolean cancelled;

    // Called on the main thread. A shared, private or unowned folder is never eligible.
    ReviewScan(Context c) {
        app = c.getApplicationContext();
        Set<String> blocked = new HashSet<>();
        for (Sessions.Session s : ChatHub.get(app).sessions.all) {
            if (s.folder == null || !s.folder.startsWith("chats/")) continue;
            String folder = s.folder.split("/", -1)[1];
            if (s.running || s.incognito || !s.ownFolder || !FilePlaces.isOwnPath(s.folder)
                    || !folders.add(folder)) blocked.add(folder);
        }
        folders.removeAll(blocked);
    }

    boolean idle() {
        return !cancelled && !StorageActivity.clearing && !Maintenance.cleaning.get()
                && !InstallGuard.openingInstaller(app) && !Storage.busyNow(app, true);
    }

    boolean directory(File f) {
        try {
            if (!f.getAbsoluteFile().equals(f.getCanonicalFile())) return false;
            return OsConstants.S_ISDIR(Os.lstat(f.getPath()).st_mode);
        } catch (Exception e) {
            return false;
        }
    }

    boolean run() {
        if (!idle()) return false;
        // Resolve aliases of the Android app directory once. Do not accept links within Alpine.
        try {
            root = Linux.root(app).getCanonicalFile();
            if (!OsConstants.S_ISDIR(Os.lstat(Linux.root(app).getPath()).st_mode)) return false;
        } catch (Exception e) {
            return false;
        }
        File tmp = new File(root, "tmp");
        File work = new File(root, FilePlaces.WORK.substring(1));
        if (directory(work)) {
            File[] dirs = work.listFiles();
            if (dirs == null) partial = true;
            if (dirs != null) for (File d : dirs) {
                String n = d.getName().toLowerCase(Locale.ROOT);
                if (n.matches("backup|backups|z[aá]lohy|buddy(-cz)?") && directory(d)) index(d);
            }
        }
        if (directory(tmp)) visit(tmp, true, 0);
        if (!tmpRead) partial = true;
        if (cancelled) return false;
        if (directory(work)) {
            File chats = new File(work, "chats");
            chatsRead = directory(chats);
            if (chatsRead) for (String name : folders) {
                File d = new File(chats, name);
                if (protectedName(name) || name.isEmpty()) continue;
                if (directory(d)) visit(d, false, 0);
                else if (d.exists()) partial = true;
                if (cancelled) return false;
            }
        }
        if (!chatsRead || (chatDirs == 0 && !folders.isEmpty())) partial = true;
        if (!tmpRead && chatDirs == 0) return false;
        hits.sort((x, y) -> Long.compare(y.disk, x.disk));
        return idle();
    }

    void index(File d) {
        File[] files = d.listFiles();
        if (files == null) {
            partial = true;
            return;
        }
        for (File f : files) try {
            if (!f.getName().toLowerCase(Locale.ROOT).matches(".*[.](apk|zip|gz|xz|aar|jar|7z|whl)")) continue;
            StructStat s = Os.lstat(f.getPath());
            if (OsConstants.S_ISREG(s.st_mode) && s.st_size > 0 && s.st_nlink == 1)
                backups.computeIfAbsent(s.st_size, x -> new ArrayList<>()).add(f);
        } catch (Exception ignored) {
            partial = true;
        }
    }

    byte[] digest(File f, StructStat before) throws Exception {
        if (before.st_size > budget || !f.equals(f.getCanonicalFile())) {
            partial = true;
            return null;
        }
        budget -= before.st_size;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(f)) {
            StructStat opened = Os.fstat(in.getFD());
            if (opened.st_ino != before.st_ino || opened.st_dev != before.st_dev
                    || !OsConstants.S_ISREG(opened.st_mode)) return null;
            byte[] buf = new byte[65536];
            long total = 0;
            for (int n; (n = in.read(buf)) != -1; ) {
                if (cancelled || (total += n) > before.st_size) return null;
                md.update(buf, 0, n);
            }
            StructStat end = Os.fstat(in.getFD());
            if (total != before.st_size || end.st_mtime != before.st_mtime
                    || end.st_ctime != before.st_ctime) return null;
        }
        return md.digest();
    }

    String copy(File f, StructStat s) throws Exception {
        List<File> options = backups.get(s.st_size);
        if (options == null || !f.getName().toLowerCase(Locale.ROOT)
                .matches(".*[.](apk|zip|gz|xz|aar|jar|7z|whl)")) return null;
        byte[] hash = digest(f, s);
        if (hash != null) for (File b : options) {
            StructStat bs = Os.lstat(b.getPath());
            if (bs.st_size != s.st_size || !OsConstants.S_ISREG(bs.st_mode) || bs.st_ino == s.st_ino) continue;
            if (!digests.containsKey(b)) digests.put(b, digest(b, bs));
            if (Arrays.equals(hash, digests.get(b))) return FilePlaces.linuxPath(app, b);
        }
        return null;
    }

    void visit(File dir, boolean tmp, int depth) {
        if (depth > 32) {
            partial = true;
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            partial = true;
            return;
        }
        if (depth == 0) {
            if (tmp) tmpRead = true;
            else chatDirs++;
        }
        for (File f : files) {
            if (cancelled) return;
            if (++visited > 150000 || hits.size() >= 5000) {
                partial = true;
                return;
            }
            if ((visited & 511) == 0 && !idle()) {
                cancelled = true;
                return;
            }
            boolean fixtureCache = f.getName().equals(".npm") && f.getPath().contains("/fixtures/");
            if (!fixtureCache && protectedName(f.getName())) continue;
            try {
                StructStat a = Os.lstat(f.getPath());
                if (OsConstants.S_ISDIR(a.st_mode)) {
                    if (directory(f)) visit(f, tmp, depth + 1);
                    else partial = true;
                    continue;
                }
                if (!OsConstants.S_ISREG(a.st_mode)) continue;
                if (tmp) tmpFiles++;
                else chatFiles++;
                long modified = f.lastModified();
                long age = now - modified;
                if (tmp && a.st_size >= 50 * MB) {
                    tmpLarge++;
                    if (modified > 0 && age >= 7 * DAY) tmpOld++;
                }
                if (a.st_nlink != 1 || modified <= 0 || age < 7 * DAY || a.st_size <= 0) continue;
                String path = f.getPath().substring(root.getPath().length());
                int type = classify(path, tmp, a.st_size, a.st_blocks * 512L, age);
                String backup = copy(f, a);
                if (backup != null) type = COPY;
                if (type == 0) continue;
                Hit hit = new Hit(path, backup, a, type);
                hits.add(hit);
                disk += hit.disk;
                logical += hit.size;
            } catch (Exception changed) {
                partial = true;
            }
        }
    }
}
