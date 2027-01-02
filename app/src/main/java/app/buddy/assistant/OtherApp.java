package app.buddy.assistant;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

/**
 * Another app that hands Buddy a file: it may have to fetch it from the internet first, or never answer. So everything is
 * asked of it on a thread of its own (what the file is called, the file, each piece of it), and close() ends the wait at
 * once, from any thread. That thread stays behind until the app answers, and only closes the file then: nothing of
 * Buddy's waits for it. One question at a time. No Android here: tools/gguf-test.sh tries it.
 */
final class OtherApp implements Closeable {
    private final ExecutorService asks = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "other-app");
        t.setDaemon(true);
        return t;
    });
    private FutureTask<?> now;
    private boolean closed;
    /** The file, as soon as the app gave it. (That thread's alone.) */
    private InputStream file;

    /** The app's answer. A CancellationException once it is closed. */
    <T> T ask(Callable<T> what) throws IOException {
        FutureTask<T> f = new FutureTask<>(what);
        synchronized (this) {
            if (closed) throw new CancellationException();
            now = f;
            asks.execute(f);
        }
        try {
            return f.get();
        } catch (ExecutionException e) {
            Throwable why = e.getCause();
            if (why instanceof IOException) throw (IOException) why;
            if (why instanceof RuntimeException) throw (RuntimeException) why;
            throw new IOException(why);
        } catch (InterruptedException e) {
            throw new InterruptedIOException();
        }
    }

    /** Has it open the file (null: it gave none), to be read here piece by piece; close() closes it. */
    InputStream open(Callable<InputStream> how) throws IOException {
        if (!ask(() -> (file = how.call()) != null)) return null;
        return new InputStream() {
            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                return ask(() -> file.read(b, off, len));
            }

            @Override
            public int read() throws IOException {
                return ask(() -> file.read());
            }
        };
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (now != null) now.cancel(true);
        asks.execute(() -> {
            try {
                if (file != null) file.close();
            } catch (IOException ignored) { // (it was only read)
            }
        });
        asks.shutdown();
    }
}
