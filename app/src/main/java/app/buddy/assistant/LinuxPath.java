package app.buddy.assistant;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The files of Buddy's Linux as the app itself reads and writes them. Agents can put links anywhere there, and outside
 * proot a link leads out of Buddy's Linux, into the app's own files: here no part of a path below the Linux folder may be
 * one. root is that folder (Linux.root), path what Linux calls the file ("/root/.buddy/live.log", with or without the
 * first slash). Everything the app reads, writes or deletes there goes through here, or is checked with file() first.
 */
final class LinuxPath {
    private static final int MAX_LINKS = 40;

    private LinuxPath() {
    }

    /** The place of this path on Android's side; an exception when a part of it is a link. It needn't be there yet. */
    static File file(File root, String path) throws IOException {
        at(root, path);
        return new File(root, String.join("/", parts(path)));
    }

    /** The same for a folder, made with those above it when it isn't there. */
    static File folder(File root, String path) throws IOException {
        Path p = at(root, path);
        Files.createDirectories(p);
        return file(root, path);
    }

    private static Path at(File root, String path) throws IOException {
        Path p = root.toPath().toRealPath();
        for (String part : parts(path)) {
            if (part.equals("..")) throw new IOException(path + ": not a plain path");
            p = p.resolve(part);
            if (Files.isSymbolicLink(p)) throw new IOException(path + ": a link is in its way");
        }
        return p;
    }

    private static List<String> parts(String path) {
        List<String> l = new ArrayList<>();
        for (String s : path.split("/")) if (!s.isEmpty() && !s.equals(".")) l.add(s);
        return l;
    }

    /**
     * For places the user may well have linked to another one in Buddy's Linux (~/bin, ~/.agents, ~/.npmrc): the path with
     * its links followed the way Linux does, "/" being Buddy's Linux, so it never leads out of there. Pass the
     * result on to the methods here.
     */
    static String followed(File root, String path) throws IOException {
        Path base = root.toPath().toRealPath();
        ArrayDeque<String> todo = new ArrayDeque<>(parts(path));
        List<String> done = new ArrayList<>();
        int links = 0;
        while (!todo.isEmpty()) {
            String part = todo.pop();
            if (part.equals("..")) {
                if (!done.isEmpty()) done.remove(done.size() - 1);
                continue;
            }
            done.add(part);
            Path p = base.resolve(String.join("/", done));
            if (!Files.isSymbolicLink(p)) continue;
            if (++links > MAX_LINKS) throw new IOException(path + ": too many links");
            String to = Files.readSymbolicLink(p).toString();
            done.remove(done.size() - 1);
            if (to.startsWith("/")) {
                done.clear();
                // (proot's stand-in for a hard link names the file by its place on Android's side)
                for (String own : new String[]{base.toString(), root.getPath()}) {
                    if (to.startsWith(own + "/")) to = to.substring(own.length());
                }
            }
            List<String> more = parts(to);
            for (int i = more.size() - 1; i >= 0; i--) todo.push(more.get(i));
        }
        return "/" + String.join("/", done);
    }

    /** Opens a plain file to read. FileNotFoundException when there is none; anything but a plain file is refused. */
    static InputStream open(File root, String path) throws IOException {
        return Channels.newInputStream(channel(root, path));
    }

    private static SeekableByteChannel channel(File root, String path) throws IOException {
        Path p = at(root, path);
        BasicFileAttributes a;
        try {
            a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            throw new FileNotFoundException(path);
        }
        if (!a.isRegularFile()) throw new IOException(path + ": not a plain file");
        SeekableByteChannel in = Files.newByteChannel(p, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try {
            at(root, path); // (still the way it was looked at)
        } catch (IOException e) {
            in.close();
            throw e;
        }
        return in;
    }

    /** What a file holds, up to max bytes (the rest is left out). */
    static byte[] read(File root, String path, int max) throws IOException {
        try (InputStream in = open(root, path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; out.size() < max && (n = in.read(buf, 0, Math.min(buf.length, max - out.size()))) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** The same as text; null when there is no such file, or one that isn't read (see open). */
    static String text(File root, String path, int max) {
        try {
            return new String(read(root, path, max), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /** The last bytes of a file as text; null as for text. */
    static String tail(File root, String path, int bytes) {
        try (SeekableByteChannel in = channel(root, path)) {
            long size = in.size(); // (asked once: a file being written anew may be shorter by the next line)
            ByteBuffer b = ByteBuffer.allocate((int) Math.min(size, bytes));
            in.position(size - b.capacity());
            while (b.hasRemaining() && in.read(b) >= 0) continue;
            return new String(b.array(), 0, b.position(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    interface Content {
        void to(OutputStream out) throws IOException;
    }

    static void write(File root, String path, String text, int mode) throws IOException {
        write(root, path, out -> out.write(text.getBytes(StandardCharsets.UTF_8)), mode);
    }

    /**
     * Writes a file whole beside its place and then puts it there, so nobody reads half of it; the folders above it are
     * made. A link in the file's own place is replaced, not followed. mode is octal, as in 0600.
     */
    static void write(File root, String path, Content content, int mode) throws IOException {
        synchronized (("LinuxPath " + path).intern()) { // (two runs that start together write some of the same files)
            put(root, parts(path), content, mode);
        }
    }

    private static void put(File root, List<String> parts, Content content, int mode) throws IOException {
        String name = parts.get(parts.size() - 1), dir = String.join("/", parts.subList(0, parts.size() - 1));
        Path in = folder(root, dir).toPath(), out = in.resolve(name), part = in.resolve("." + name + ".buddy-tmp");
        Files.deleteIfExists(part); // (one left by a write that was cut off; a link itself, not what it leads to)
        try {
            try (FileChannel o = FileChannel.open(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS)) {
                at(root, dir);
                content.to(Channels.newOutputStream(o));
                o.force(true);
            }
            Files.setPosixFilePermissions(part, permissions(mode));
            at(root, dir);
            Files.move(part, out, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(part);
            throw e;
        }
    }

    /** Adds to the end of a file, made when it isn't there. */
    static void append(File root, String path, String text) throws IOException {
        Path p = at(root, path);
        if (Files.exists(p, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
            throw new IOException(path + ": not a plain file");
        OpenOption[] how = {StandardOpenOption.CREATE, StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS};
        try (OutputStream o = Files.newOutputStream(p, how)) {
            at(root, path);
            o.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Deletes a file, or a link itself; false when it is still there (or its folder is reached through a link). */
    static boolean delete(File root, String path) {
        try {
            File f = new File(path);
            Files.deleteIfExists(at(root, f.getParent()).resolve(f.getName()));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static Set<PosixFilePermission> permissions(int mode) {
        // (the order of the names: owner, group, others, each read, write, execute)
        PosixFilePermission[] all = PosixFilePermission.values();
        Set<PosixFilePermission> s = EnumSet.noneOf(PosixFilePermission.class);
        for (int i = 0; i < all.length; i++) if ((mode >> (8 - i) & 1) != 0) s.add(all[i]);
        return s;
    }
}
