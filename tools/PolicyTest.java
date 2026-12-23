package app.buddy.assistant;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

import static app.buddy.assistant.CachePolicy.*;

/** What the automatic cleanup may remove, in which order, and when it stops: tools/maintenance-test.sh. */
class PolicyTest {
    static int checks;

    static void ok(boolean b) {
        if (!b) throw new AssertionError(checks);
        checks++;
    }

    public static void main(String[] args) throws Exception {
        long t = 20 * DAY;
        String valid = "v24.24.0-arm64-964aae3f-0/1234abcd";
        ok(cache(1, "http-v2/a/b/c/d/e/" + "a".repeat(56) + ".body"));
        ok(!cache(1, "http-v2/a/b/c/d/e/" + "a".repeat(56) + ".txt"));
        ok(!cache(0, "../../project"));
        ok(!node("v...-arm64-1234-0/1234abcd", 1, t));
        ok(!node(valid, t - 7 * DAY, t));
        ok(!node(valid, t - 6 * DAY, t));
        ok(node(valid, t - 7 * DAY - 1, t));
        ok(!node(valid, 0, t));
        ok(!node(valid, t + 1, t));
        ok(!node("../" + valid, 1, t));
        ok(!node(valid + "a", 1, t));
        ok(!node(valid.replace("arm64", "x86"), 1, t));
        ok(!warn(250000000) && warn(250000001));
        for (int l : new int[]{5, 8, 10, 15}) ok(!over(l * GB, l) && over(l * GB + 1, l));
        ok(!over(20 * GB, 0));
        Path files = Files.createDirectory(Paths.get(args[0]).toAbsolutePath().normalize()).toRealPath();
        Path base = files.resolve("linux/alpine");
        Path cache = base.resolve(ROOTS[0] + "/index-v5/01/02/" + "a".repeat(60));
        sized(cache, CLEAR);
        Path old = base.resolve(NODE + "/" + valid);
        Files.createDirectories(old.getParent());
        Files.createFile(old);
        Files.write(cache.resolveSibling("unknown"), new byte[]{1, 2, 3});
        Files.createSymbolicLink(old.resolveSibling("aaaaaaaa"), cache);
        Files.createFile(old.resolveSibling("readme"));
        Files.createDirectories(base.resolve("root/.cache"));
        Files.createSymbolicLink(base.resolve(ROOTS[1]), cache.getParent());
        CachePolicy task = policy(files, FREE);
        ok(!task.safe(base.resolve("../outside")));
        ok(!task.safe(base.resolve(ROOTS[1])));
        List<Path> gone = new ArrayList<>();
        task.clean(gone::add);
        ok(task.bytes == CLEAR && gone.isEmpty());

        sized(cache, CLEAR + 1);
        Files.setLastModifiedTime(old, FileTime.fromMillis(System.currentTimeMillis() - 8 * DAY));
        // Android may reach the app's folder through a link: that one is resolved, one inside Linux still isn't followed
        Path link = files.resolveSibling(files.getFileName() + "-link");
        Files.createSymbolicLink(link, files);
        task = policy(link, FREE);
        ok(task.base.equals(base) && task.safe(cache.getParent()) && !task.safe(base.resolve(ROOTS[1])));
        // it changed between the look and its turn
        try {
            policy(files, FREE).clean(p -> {
                if (p.equals(cache)) Files.write(old, new byte[]{1}, StandardOpenOption.APPEND);
            });
            throw new AssertionError("changed file accepted");
        } catch (Busy e) {
            ok("changed".equals(e.getMessage()) && Files.exists(old));
        }
        Files.write(old, new byte[0]);
        Files.setLastModifiedTime(old, FileTime.fromMillis(System.currentTimeMillis() - 8 * DAY));
        // it went by itself: no harm
        policy(files, FREE).clean(p -> {
            if (p.equals(cache)) Files.delete(old);
            Files.delete(p);
        });
        ok(Files.notExists(old) && Files.notExists(cache) && Files.exists(cache.resolveSibling("unknown"))
                && Files.isSymbolicLink(old.resolveSibling("aaaaaaaa")));

        // stopped after any number of files: npm's index never names content that is gone, pip's neither
        Files.delete(base.resolve(ROOTS[1]));
        int all = 0;
        for (int stop = 0; ; stop++) {
            fill(base);
            final int at = stop;
            final int[] done = {0};
            boolean stopped = false;
            try {
                policy(files, new Guard() {
                    @Override
                    public void quick() throws IOException {
                        if (done[0] > at) throw new Busy("busy");
                    }

                    @Override
                    public void full() {
                    }
                }).clean(p -> {
                    Files.delete(p);
                    done[0]++;
                });
            } catch (Busy e) {
                stopped = true;
            }
            ok(!stopped || done[0] == at + 1); // (not one more file after the stop)
            for (int i = 0; i < FILES; i++) {
                ok(Files.notExists(index(base, i)) || Files.exists(content(base, i)));
                ok(Files.notExists(answer(base, i)) || Files.exists(body(base, i)));
            }
            if (!stopped) {
                all = done[0];
                break;
            }
        }
        ok(all == 4 * FILES);

        // an npm nothing sees writes to the index while its content goes: that goes too
        fill(base);
        policy(files, FREE).clean(p -> {
            Files.delete(p);
            if (p.equals(content(base, 0))) Files.write(index(base, 1), new byte[]{1});
        });
        ok(Files.notExists(index(base, 1)) && Files.notExists(content(base, 1)));

        // the main thread is asked now and then, the flags before every file, and a no from it ends it too
        for (int i = 0; i < 1000; i++) sized(index(base, i), 1);
        sized(content(base, 0), CLEAR);
        final int[] asked = {0, 0};
        task = policy(files, new Guard() {
            @Override
            public void quick() {
                asked[0]++;
            }

            @Override
            public void full() {
                asked[1]++;
            }
        });
        long began = System.nanoTime();
        task.clean(Files::delete);
        long most = asked[0] / EVERY + 1 + (System.nanoTime() - began) / EVERY_NS + 1;
        ok(asked[0] > 2000 && asked[1] > 0 && asked[1] <= most && task.bytes == 0 && task.freed == CLEAR + 1000);
        fill(base);
        try {
            policy(files, new Guard() {
                @Override
                public void quick() {
                }

                @Override
                public void full() throws IOException {
                    throw new Busy("busy");
                }
            }).clean(Files::delete);
            throw new AssertionError("went on");
        } catch (Busy e) {
            ok(Files.exists(index(base, 0)));
        }
        System.out.println("OK " + checks);
    }

    static final int FILES = 5;
    static final Guard FREE = new Guard() {
        @Override
        public void quick() {
        }

        @Override
        public void full() {
        }
    };

    static CachePolicy policy(Path files, Guard g) throws IOException {
        return new CachePolicy(files, "linux/alpine", g);
    }

    /** npm's and pip's caches with a few downloads each, enough to be cleared. */
    static void fill(Path base) throws IOException {
        for (int i = 0; i < FILES; i++) {
            sized(content(base, i), CLEAR / FILES + 1);
            sized(index(base, i), 10);
            sized(body(base, i), 10);
            sized(answer(base, i), 10);
        }
    }

    static Path index(Path base, int i) {
        return base.resolve(ROOTS[0] + String.format("/index-v5/%02x/00/%060x", i & 255, i));
    }

    static Path content(Path base, int i) {
        return base.resolve(ROOTS[0] + String.format("/content-v2/sha512/%02x/00/%0124x", i & 255, i));
    }

    static Path answer(Path base, int i) {
        return base.resolve(ROOTS[1] + String.format("/http-v2/%x/0/0/0/0/%056x", i & 15, i));
    }

    static Path body(Path base, int i) {
        Path a = answer(base, i);
        return a.resolveSibling(a.getFileName() + ".body");
    }

    /** A file of this size (sparse: it takes no room). */
    static void sized(Path p, long size) throws IOException {
        Files.createDirectories(p.getParent());
        try (RandomAccessFile r = new RandomAccessFile(p.toFile(), "rw")) {
            r.setLength(size);
        }
    }
}
