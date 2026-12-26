package app.buddy.assistant;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/** Buddy's Linux as the app reads and writes it (LinuxPath), with links an agent could have put there. */
public class LinuxPathTest {
    private static int failed, n;

    private static void check(String what, Object got, Object want) {
        n++;
        if (String.valueOf(got).equals(String.valueOf(want))) return;
        failed++;
        System.out.println("FAIL " + what + ": got " + got + ", want " + want);
    }

    interface Try {
        void run() throws IOException;
    }

    private static boolean refused(Try t) {
        try {
            t.run();
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static String cat(Path p) throws IOException {
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    public static void main(String[] a) throws Exception {
        Path top = new File(a[0]).toPath(), real = top.resolve("files/linux"), priv = top.resolve("private");
        Files.createDirectories(real);
        Files.createDirectories(priv);
        Files.write(priv.resolve("secret"), "SECRET".getBytes());
        // (the way to Buddy's own files may go through a link, as /data/user/0 does)
        Files.createSymbolicLink(top.resolve("user0"), top.resolve("files"));
        File root = top.resolve("user0/linux").toFile();

        LinuxPath.write(root, "root/.buddy/tips/a.md", "one", 0600);
        LinuxPath.write(root, "/root/.buddy/tips/a.md", "two", 0600);
        Path tips = real.resolve("root/.buddy/tips");
        check("written and read", LinuxPath.text(root, "root/.buddy/tips/a.md", 100), "two");
        check("its mode", PosixFilePermissions.toString(Files.getPosixFilePermissions(tips.resolve("a.md"))), "rw-------");
        LinuxPath.write(root, "root/bin/run", "x", 0755);
        check("a program's mode", PosixFilePermissions.toString(Files.getPosixFilePermissions(real.resolve("root/bin/run"))), "rwxr-xr-x");
        check("nothing left beside it", tips.toFile().list().length, 1);
        check("cut at max", LinuxPath.text(root, "root/.buddy/tips/a.md", 2), "tw");
        check("none", LinuxPath.text(root, "root/.buddy/tips/b.md", 100), null);
        check("a folder isn't read", LinuxPath.text(root, "root/.buddy", 100), null);
        check("no way up", refused(() -> LinuxPath.file(root, "root/../../private/secret")), true);

        // the file itself is a link out of Linux
        Files.createSymbolicLink(tips.resolve("link.md"), priv.resolve("secret"));
        check("a link isn't read", LinuxPath.text(root, "root/.buddy/tips/link.md", 100), null);
        check("nor added to", refused(() -> LinuxPath.append(root, "root/.buddy/tips/link.md", "x")), true);
        LinuxPath.write(root, "root/.buddy/tips/link.md", "mine", 0600);
        check("written: in its place", cat(tips.resolve("link.md")), "mine");
        check("not where it led", cat(priv.resolve("secret")), "SECRET");
        Files.createSymbolicLink(tips.resolve(".a.md.buddy-tmp"), priv.resolve("secret"));
        LinuxPath.write(root, "root/.buddy/tips/a.md", "three", 0600);
        check("a link where it is written first", cat(tips.resolve("a.md")) + cat(priv.resolve("secret")), "threeSECRET");

        // a folder on the way is one
        Files.createSymbolicLink(real.resolve("root/.buddy/sessions"), priv);
        check("a linked folder: not read", LinuxPath.text(root, "root/.buddy/sessions/secret", 100), null);
        check("not written", refused(() -> LinuxPath.write(root, "root/.buddy/sessions/new", "x", 0600)), true);
        check("not even deeper", refused(() -> LinuxPath.write(root, "root/.buddy/sessions/c/new", "x", 0600)), true);
        check("not added to", refused(() -> LinuxPath.append(root, "root/.buddy/sessions/secret", "x")), true);
        check("not deleted", LinuxPath.delete(root, "root/.buddy/sessions/secret"), false);
        check("not given out", refused(() -> LinuxPath.file(root, "root/.buddy/sessions/secret")), true);
        check("the private folder is as it was", priv.toFile().list().length + cat(priv.resolve("secret")), "1SECRET");
        check("a link itself goes", LinuxPath.delete(root, "root/.buddy/sessions") && Files.exists(priv.resolve("secret")), true);
        check("one that isn't there", LinuxPath.delete(root, "root/.buddy/none/x"), true);

        LinuxPath.append(root, "root/.buddy/live.log", "a");
        LinuxPath.append(root, "root/.buddy/live.log", "b");
        check("added to", LinuxPath.text(root, "root/.buddy/live.log", 100), "ab");

        check("its end", LinuxPath.tail(root, "root/.buddy/live.log", 1), "b");
        check("all of a short one", LinuxPath.tail(root, "root/.buddy/live.log", 100), "ab");
        // one that is written anew over and over while its end is read
        byte[] many = new byte[20_000];
        java.util.Arrays.fill(many, (byte) 'x');
        Path busy = real.resolve("root/.buddy/busy.log");
        Files.write(busy, many);
        Thread writer = new Thread(() -> {
            try {
                while (!Thread.interrupted()) Files.write(busy, many);
            } catch (IOException ignored) { // (interrupted while writing)
            }
        });
        writer.start();
        String thrown = "nothing";
        try {
            for (int i = 0; i < 20_000; i++) LinuxPath.tail(root, "root/.buddy/busy.log", 131072);
        } catch (RuntimeException e) {
            thrown = e.toString();
        }
        writer.interrupt();
        writer.join();
        check("its end while it is written anew", thrown, "nothing");

        // the user's own links, as Linux sees them
        LinuxPath.write(root, "root/dotfiles/agents/skills/x/SKILL.md", "skill", 0600);
        Files.createSymbolicLink(real.resolve("root/.agents"), new File("dotfiles/agents").toPath());
        Files.createSymbolicLink(real.resolve("root/abs"), new File("/root/dotfiles").toPath());
        Files.createSymbolicLink(real.resolve("root/up"), new File("../../../../private").toPath());
        Files.createSymbolicLink(real.resolve("root/out"), priv);
        Files.createSymbolicLink(real.resolve("root/hard"), real.resolve("root/bin/run"));
        Files.createSymbolicLink(real.resolve("root/loop"), new File("loop").toPath());
        check("a link of the user's", LinuxPath.followed(root, "root/.agents/skills/x"), "/root/dotfiles/agents/skills/x");
        check("an absolute one", LinuxPath.followed(root, "/root/abs/agents"), "/root/dotfiles/agents");
        check("one up and out stays in", LinuxPath.followed(root, "root/up/secret"), "/private/secret");
        check("one to a place of Android's too", LinuxPath.text(root, LinuxPath.followed(root, "root/out/secret"), 100), null);
        check("proot's hard link", LinuxPath.followed(root, "root/hard"), "/root/bin/run");
        check("a circle ends", refused(() -> LinuxPath.followed(root, "root/loop")), true);

        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
