package app.buddy.assistant;

import android.os.Parcel;
import android.os.SharedMemory;
import android.system.ErrnoException;
import android.system.OsConstants;

import java.io.Closeable;
import java.nio.ByteBuffer;

/**
 * A message's bytes: in the message itself up to 16 KB, above that in a SharedMemory made for it and passed read-only.
 * The end that receives one maps the memory only in read(), on the thread that uses the bytes, and copies them before
 * anything looks at them.
 */
final class McpBody implements Closeable {
    private final int size;
    private final byte[] inline;
    private final SharedMemory shared;
    private final boolean tooLong;

    private McpBody(int size, byte[] inline, SharedMemory shared, boolean tooLong) {
        this.size = size;
        this.inline = inline;
        this.shared = shared;
        this.tooLong = tooLong;
    }

    /** To send. null counts as no bytes. */
    static McpBody of(byte[] bytes) throws ErrnoException {
        if (bytes == null) bytes = new byte[0];
        if (bytes.length <= McpProtocol.MAX_INLINE) return new McpBody(bytes.length, bytes, null, false);
        SharedMemory m = SharedMemory.create(null, bytes.length);
        try {
            ByteBuffer to = m.mapReadWrite();
            try {
                to.put(bytes);
            } finally {
                SharedMemory.unmap(to);
            }
            if (!m.setProtect(OsConstants.PROT_READ)) throw new IllegalStateException("shared memory stays writable");
        } catch (ErrnoException | RuntimeException e) {
            m.close();
            throw e;
        }
        return new McpBody(bytes.length, null, m, false);
    }

    void write(Parcel p) {
        p.writeInt(size);
        if (inline != null) p.writeByteArray(inline);
        else p.writeTypedObject(shared, 0);
    }

    /** What another app wrote, at most `most` bytes. Never fails: a body that isn't right gives null in read(). */
    static McpBody from(Parcel p, int most) {
        int size = -1;
        try {
            size = p.readInt();
            if (size > most) return new McpBody(size, null, null, true);
            if (size > McpProtocol.MAX_INLINE) return new McpBody(size, null, p.readTypedObject(SharedMemory.CREATOR), false);
            byte[] bytes = size < 0 ? null : p.createByteArray();
            return new McpBody(size, bytes == null || bytes.length != size ? null : bytes, null, false);
        } catch (RuntimeException e) { // (written by hand, or cut short)
            return new McpBody(size, null, null, false);
        }
    }

    /** More than this message may have: nothing of it was read. */
    boolean tooLong() {
        return tooLong;
    }

    /** The bytes that came in the message itself; null when they are in shared memory, or can't be read. */
    byte[] inline() {
        return inline;
    }

    /** The bytes, once; null when there are too many or they can't be read. Closes the memory. */
    byte[] read() {
        if (inline != null) return inline;
        if (shared == null) return null;
        ByteBuffer from = null;
        try {
            if (shared.getSize() < size) return null;
            from = shared.mapReadOnly();
            byte[] out = new byte[size];
            from.get(out);
            return out;
        } catch (ErrnoException | RuntimeException e) {
            return null;
        } finally {
            if (from != null) SharedMemory.unmap(from);
            close();
        }
    }

    @Override
    public void close() {
        if (shared != null) shared.close(); // (more than once is fine)
    }
}
