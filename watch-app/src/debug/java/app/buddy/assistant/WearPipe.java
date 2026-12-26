package app.buddy.assistant;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * One direction of a connection inside the app, for WearStub. Java's own piped streams end when the thread that wrote last
 * ends, which isn't how a socket behaves.
 */
final class WearPipe {
    private final byte[] ring = new byte[64 * 1024];
    private int from, held;
    private boolean closed;

    synchronized void close() {
        closed = true;
        notifyAll();
    }

    private synchronized void put(byte[] b, int at, int length) throws IOException {
        while (length > 0) {
            while (held == ring.length && !closed) pause();
            if (closed) throw new IOException("closed");
            int to = (from + held) % ring.length, n = Math.min(length, Math.min(ring.length - held, ring.length - to));
            System.arraycopy(b, at, ring, to, n);
            held += n;
            at += n;
            length -= n;
            notifyAll();
        }
    }

    private synchronized int take(byte[] b, int at, int length) throws IOException {
        if (length == 0) return 0;
        while (held == 0 && !closed) pause();
        if (held == 0) return -1;
        int n = Math.min(length, Math.min(held, ring.length - from));
        System.arraycopy(ring, from, b, at, n);
        from = (from + n) % ring.length;
        held -= n;
        notifyAll();
        return n;
    }

    private void pause() throws IOException {
        try {
            wait();
        } catch (InterruptedException e) {
            throw new IOException("interrupted");
        }
    }

    final InputStream in = new InputStream() {
        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            return take(b, 0, 1) < 0 ? -1 : b[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int at, int length) throws IOException {
            return take(b, at, length);
        }
    };

    final OutputStream out = new OutputStream() {
        @Override
        public void write(int b) throws IOException {
            put(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int at, int length) throws IOException {
            put(b, at, length);
        }
    };
}
