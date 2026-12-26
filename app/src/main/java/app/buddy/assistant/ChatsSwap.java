package app.buddy.assistant;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;

/**
 * A restore puts the backup's chats in the place of this phone's without a moment in which neither is there: they are
 * written whole into chats.new, then the folders change names (chats to chats.old, chats.new to chats). A restore cut
 * off at any point leaves one whole set, which the next start finds (atStart). Plain Java: tools/backup-plan-test.sh.
 */
final class ChatsSwap {
    private final File dir, chats, fresh, old;

    /** files: Buddy's own folder, with chats in it. */
    ChatsSwap(File files) {
        dir = files;
        chats = new File(files, "chats");
        fresh = new File(files, "chats.new");
        old = new File(files, "chats.old");
    }

    /**
     * Before the chats are read. No chats, but the ones set aside: the restore was cut off between the two, so they
     * come back. inSettings: the chats are in the settings (from before 2.2.26), and an empty folder is right.
     */
    void atStart(boolean inSettings) {
        if (old.isDirectory() && !inSettings && none(chats)) {
            clear(chats);
            //noinspection ResultOfMethodCallIgnored
            old.renameTo(chats);
        }
        clear(fresh); // (never finished, or never put in place)
    }

    /** An empty chats.new to write the backup's chats into. */
    File begin() throws IOException {
        clear(fresh);
        if (!fresh.mkdirs()) throw new IOException(fresh.getName());
        return fresh;
    }

    /** chats.new, whole by now, takes the place of chats. When it can't, all is as before. */
    void swap() throws IOException {
        sync(fresh);
        clear(old); // (an earlier restore's, whose chats are in place)
        if (old.exists() || chats.exists() && !chats.renameTo(old)) throw new IOException(old.getName());
        if (!fresh.renameTo(chats)) {
            //noinspection ResultOfMethodCallIgnored
            old.renameTo(chats);
            throw new IOException(chats.getName());
        }
        sync(dir);
    }

    /** The restore failed: chats that swap() set aside are in place again, and nothing of the new ones is left. */
    void undo(boolean swapped) {
        if (swapped && old.isDirectory() && chats.renameTo(fresh)) {
            //noinspection ResultOfMethodCallIgnored
            old.renameTo(chats);
        }
        clear(fresh);
    }

    /** Buddy started and read every chat: the ones from before the restore go. */
    void done() {
        clear(old);
    }

    /** A new file, on the storage before this returns. */
    static void write(File f, byte[] bytes) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(bytes);
            o.getFD().sync();
        }
    }

    /** No chat in it? (One that is there but can't be listed isn't taken for empty.) */
    private static boolean none(File d) {
        String[] names = d.list();
        if (names == null) return !d.exists();
        for (String n : names) if (n.endsWith(".json")) return false;
        return true;
    }

    /** These folders hold files only. */
    private static void clear(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        //noinspection ResultOfMethodCallIgnored
        d.delete();
    }

    /** The names in a folder, on the storage too (where the system can't do that, they get there by themselves). */
    private static void sync(File d) {
        try (FileChannel c = FileChannel.open(d.toPath(), StandardOpenOption.READ)) {
            c.force(true);
        } catch (IOException ignored) {
        }
    }
}
