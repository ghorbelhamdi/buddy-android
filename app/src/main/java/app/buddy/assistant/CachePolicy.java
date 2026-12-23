package app.buddy.assistant;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

/**
 * What the automatic cleanup (Maintenance) removes in Buddy's Linux: only files of the layouts npm's, pip's and Node's
 * caches are known to have. Unknown names, links, files without an identity and Node's recent files are left alone.
 *
 * It may be stopped after any file, and npm and pip must work with what is left. npm fails (ENOENT, until "npm cache
 * verify") when its index names content that is gone, while content no index names does no harm. So npm's index goes
 * first, all of it, and its content after; pip's details of an answer go before the answer's body in the same way.
 * Emptied folders stay: npm and pip use them again, and a program that just made one must find it.
 *
 * Plain Java, tested by tools/maintenance-test.sh.
 */
final class CachePolicy {
    static final long DAY = 86400000L, GB = 1000000000L;
    static final String NODE = "tmp/node-compile-cache";
    static final String[] ROOTS = {"root/.npm/_cacache", "root/.cache/pip", NODE};

    /** npm's and pip's downloads are cleared when they take more than this together. */
    static final long CLEAR = 500000000L;
    /** What may be left of them after a cleanup before the user is told. */
    static final long LEFT = 250000000L;
    /** The full question is asked again after this many files, or this long. */
    static final int EVERY = 64;
    static final long EVERY_NS = 250_000_000L;

    static boolean warn(long size) {
        return size > LEFT;
    }

    static boolean over(long size, int limit) {
        return (limit == 5 || limit == 8 || limit == 10 || limit == 15) && size > GB * limit;
    }

    static boolean node(String path, long modified, long now) {
        return modified > 0 && now > modified && now - modified > 7 * DAY
                && path.matches("v[0-9]+[.][0-9]+[.][0-9]+-arm64-[0-9a-f]+-[0-9]+/[0-9a-f]{8}");
    }

    static boolean cache(int kind, String path) {
        if (kind == 0) return path.matches("(content-v2/sha512/[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f]{124}|index-v5/[0-9a-f]{2}/[0-9a-f]{2}/[0-9a-f]{60})");
        return kind == 1 && path.matches("http-v2/([a-f0-9]/){5}[0-9a-f]{56}(\\.body)?");
    }

    /** May the cleanup go on? Both throw when it may not. */
    interface Guard {
        /** What costs nothing to look at: before every file. */
        void quick() throws IOException;

        /** Everything, also what only the main thread knows: every now and then (EVERY, EVERY_NS). */
        void full() throws IOException;
    }

    /** Something uses the caches, or may: it goes on another time. */
    static class Busy extends IOException {
        Busy(String why) {
            super(why);
        }
    }

    static final class Entry {
        final Path path;
        final BasicFileAttributes info;
        final boolean node;
        /** Its turn: npm's index, what pip knows of its answers, then all the rest (see the class). */
        final int turn;

        Entry(Path p, BasicFileAttributes a, int kind, String name) {
            path = p;
            info = a;
            node = kind == 2;
            turn = kind == 0 && name.startsWith("index-v5/") ? 0 : kind == 1 && !name.endsWith(".body") ? 1 : 2;
        }
    }

    /** The app's own folder, its links resolved: everything from here down must be a real folder (safe). */
    final Path top;
    final Path base;
    final Guard guard;
    final List<Entry> files = new ArrayList<>();
    long bytes, freed;

    private int since = EVERY;
    private long askedAt;

    /**
     * files: the app's folder, linux: Buddy's Linux in it. Android may reach the app's folder through a link of its own
     * (/data/user/0, adopted storage), so that one is resolved, once; none is followed inside it.
     */
    CachePolicy(Path files, String linux, Guard g) throws IOException {
        top = files.toRealPath();
        base = top.resolve(linux);
        guard = g;
    }

    private void check() throws IOException {
        guard.quick();
        if (++since < EVERY && System.nanoTime() - askedAt < EVERY_NS) return;
        guard.full();
        since = 0;
        askedAt = System.nanoTime();
    }

    static BasicFileAttributes stat(Path p) throws IOException {
        return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    boolean safe(Path p) throws IOException {
        if (!p.normalize().equals(p) || !p.startsWith(base) || !p.isAbsolute()) return false;
        Path dir = top;
        for (Path name : top.relativize(p)) {
            dir = dir.resolve(name);
            if (!stat(dir).isDirectory()) return false;
        }
        return true;
    }

    void scan(boolean collect) throws IOException {
        check();
        bytes = 0;
        files.clear();
        long now = System.currentTimeMillis();
        for (int i = 0; i < ROOTS.length; i++) {
            final int kind = i;
            final Path root = base.resolve(ROOTS[i]);
            if (!collect && kind == 2) continue;
            try {
                if (!safe(root)) continue;
            } catch (NoSuchFileException absent) {
                continue;
            }
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
                    check();
                    return dir.getNameCount() - root.getNameCount() > 6
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path p, BasicFileAttributes a) throws IOException {
                    check();
                    if (a.isRegularFile()) {
                        String r = root.relativize(p).toString();
                        boolean known = kind == 2 ? node(r, a.lastModifiedTime().toMillis(), now) : cache(kind, r);
                        if (known && kind != 2) bytes = Math.addExact(bytes, a.size());
                        if (collect && known && a.fileKey() != null) files.add(new Entry(p, a, kind, r));
                    }
                    return FileVisitResult.CONTINUE;
                }

                // (gone meanwhile, or not to be read: left alone, as all it doesn't know)
                @Override
                public FileVisitResult visitFileFailed(Path p, IOException e) {
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        files.sort((a, b) -> a.turn - b.turn);
    }

    interface Remove {
        void file(Path path) throws IOException;
    }

    void clean(Remove remove) throws IOException {
        freed = 0;
        scan(true);
        boolean downloads = bytes > CLEAR;
        for (Entry e : files) if (e.node || downloads) remove(e, remove);
        scan(downloads);
        // an npm that nothing here sees (over SSH, say) may have written to the index meanwhile, about content that was
        // then removed: that goes too, or npm would fail from then on
        if (downloads) for (Entry e : files) if (e.turn == 0) bytes -= remove(e, remove);
    }

    /** Removes the file if it is still the one that was found, and returns its size (0: it is gone already). */
    private long remove(Entry e, Remove remove) throws IOException {
        check();
        try {
            if (!safe(e.path.getParent())) throw new IOException("path");
            BasicFileAttributes a = stat(e.path);
            if (!a.isRegularFile() || !e.info.fileKey().equals(a.fileKey())
                    || a.size() != e.info.size() || !a.lastModifiedTime().equals(e.info.lastModifiedTime()))
                throw new Busy("changed");
            remove.file(e.path);
            freed += a.size();
            return a.size();
        } catch (NoSuchFileException gone) {
            return 0;
        }
    }
}
