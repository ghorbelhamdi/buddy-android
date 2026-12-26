package app.buddy.assistant;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The phone's time zone in Buddy's Linux, which comes without one and so ran on UTC: /etc/localtime, a link to the
 * zone's file as on any Linux. Not the TZ variable: a program keeps that for as long as it runs, and so would the SSH
 * server for every session it opens after the phone changed zone. The zone keeps its name (it has the daylight saving
 * changes to come, which a fixed offset hasn't), and its file is Android's own.
 */
final class LinuxZone {
    /** Android's zones, all in one file: its module's copy, then the one the system came with. */
    private static final File[] TZDATA = {new File("/apex/com.android.tzdata/etc/tz/tzdata"),
            new File("/system/usr/share/zoneinfo/tzdata")};
    private static final String ZONES = "/usr/share/zoneinfo/";
    /** What Buddy last linked: a link to anything else is the user's own, and stays. */
    private static final String MARK = "etc/buddy/timezone";
    /** The zone last set by this process, with its offset (see fixed). */
    private static String done;

    private LinuxZone() {
    }

    /** Before anything starts in the Linux at root, and when the phone's zone changes: cheap when nothing changed. */
    static void follow(File root) {
        try {
            follow(root, TimeZone.getDefault(), System.currentTimeMillis(), TZDATA);
        } catch (IOException | RuntimeException e) { // (the Linux works without it, on UTC)
            android.util.Log.w("Buddy", "time zone of the Linux", e);
        }
    }

    static synchronized void follow(File root, TimeZone tz, long now, File... tzdata) throws IOException {
        String id = tz.getID(), zone = root + " " + id + " " + tz.getOffset(now);
        if (!id.matches("[A-Za-z0-9_+:-]+(/[A-Za-z0-9_+:-]+)*")) throw new IOException("zone " + id);
        Path link = new File(root, "etc/localtime").toPath(), file = new File(root, ZONES.substring(1) + id).toPath();
        String target = ZONES + id, was = target(link);
        if (!Files.isDirectory(link.getParent())) return; // (no Linux there: nothing is begun in its place)
        LinuxPath.file(root, "etc"); // (not a link: its files are written below)
        if (zone.equals(done) && target.equals(was) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
        Path mark = new File(root, MARK).toPath();
        String ours = Files.isRegularFile(mark, LinkOption.NOFOLLOW_LINKS)
                ? new String(Files.readAllBytes(mark), StandardCharsets.UTF_8).trim() : "";
        // (marked before it is linked: stopped in between, a link of Buddy's never passes for the user's)
        if (Files.exists(link, LinkOption.NOFOLLOW_LINKS) && !Arrays.asList(ours.split("\n")).contains(was)) return;
        // Alpine's own zones, if the user installed them, are left as they are
        if (!Files.exists(file) || !Files.exists(new File(root, ZONES.substring(1) + "zone.tab").toPath())) {
            byte[] b = null;
            for (File f : tzdata) if (b == null) b = zone(f, id);
            if (b == null) b = fixed(tz.getOffset(now));
            if (!Files.isRegularFile(file) || !Arrays.equals(b, Files.readAllBytes(file))) replace(root, file, b);
        }
        if (!target.equals(was)) {
            replace(root, mark, ((was == null ? "" : was + "\n") + target + "\n").getBytes(StandardCharsets.UTF_8));
            Path tmp = link.resolveSibling("localtime.new");
            Files.deleteIfExists(tmp);
            Files.createSymbolicLink(tmp, Paths.get(target));
            Files.move(tmp, link, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        done = zone;
    }

    /** Where a link leads, null when it isn't one. */
    private static String target(Path link) throws IOException {
        return Files.isSymbolicLink(link) ? Files.readSymbolicLink(link).toString() : null;
    }

    /** Whole or not at all: programs read it meanwhile. A folder that is a link out of the Linux is not followed. */
    private static void replace(File root, Path to, byte[] b) throws IOException {
        Files.createDirectories(to.getParent());
        if (!to.getParent().toRealPath().startsWith(root.toPath().toRealPath())) throw new IOException(to + " leads elsewhere");
        Path tmp = to.resolveSibling(to.getFileName() + ".new");
        Files.deleteIfExists(tmp);
        Files.write(tmp, b);
        Files.move(tmp, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * The zone's file out of Android's: "tzdata2026e", then where the index, the data and the end are; the index has 52
     * bytes a zone (its name in 40, where its file starts in the data, its length, one unused). Null when it isn't there,
     * or in the oldest format, which musl misreads.
     */
    static byte[] zone(File tzdata, String id) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(tzdata, "r")) {
            byte[] h = new byte[24];
            f.readFully(h);
            int index = ByteBuffer.wrap(h).getInt(12), data = ByteBuffer.wrap(h).getInt(16);
            if (!new String(h, 0, 6, StandardCharsets.US_ASCII).equals("tzdata") || index < 24 || data < index
                    || data > f.length()) return null;
            byte[] all = new byte[data - index];
            f.seek(index);
            f.readFully(all);
            byte[] name = Arrays.copyOf(id.getBytes(StandardCharsets.US_ASCII), 40);
            for (int at = 0; at + 52 <= all.length; at += 52) {
                if (!Arrays.equals(Arrays.copyOfRange(all, at, at + 40), name)) continue;
                int start = ByteBuffer.wrap(all).getInt(at + 40), length = ByteBuffer.wrap(all).getInt(at + 44);
                if (start < 0 || length < 44 || (long) data + start + length > f.length()) return null;
                byte[] b = new byte[length];
                f.seek((long) data + start);
                f.readFully(b);
                return new String(b, 0, 4, StandardCharsets.US_ASCII).equals("TZif") && b[4] >= '2' ? b : null;
            }
            return null;
        } catch (FileNotFoundException | java.io.EOFException e) {
            return null;
        }
    }

    /** A zone file for a zone Android's file doesn't have: today's offset, all year (made again when that changes). */
    static byte[] fixed(int offsetMs) {
        int s = offsetMs / 1000, a = Math.abs(s);
        String name = String.format(Locale.ROOT, "%s%02d%02d", s < 0 ? "-" : "+", a / 3600, a / 60 % 60);
        // (a rule counts the other way round: hours to add to get to UTC)
        String rule = String.format(Locale.ROOT, "\n<%s>%s%02d:%02d:%02d\n", name, s < 0 ? "" : "-", a / 3600, a / 60 % 60, a % 60);
        ByteBuffer b = ByteBuffer.allocate(256);
        for (int i = 0; i < 2; i++) { // (the same twice: the format's old half, then its new one)
            b.put("TZif2".getBytes(StandardCharsets.US_ASCII)).put(new byte[15]);
            b.putInt(0).putInt(0).putInt(0).putInt(0).putInt(1).putInt(name.length() + 1); // one offset, no changes
            b.putInt(s).put((byte) 0).put((byte) 0).put(name.getBytes(StandardCharsets.US_ASCII)).put((byte) 0);
        }
        b.put(rule.getBytes(StandardCharsets.US_ASCII));
        return Arrays.copyOf(b.array(), b.position());
    }
}
