package app.buddy.assistant;

import android.content.Context;

import com.omniroute.android.data.catalog.CatalogFacts;
import com.omniroute.android.data.catalog.CatalogStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * models.dev on this phone: one store, one fetch, and the numbers the screens ask for.
 *
 * Two things and no more. [window] is the model's context size for a picker's line and for a chat's meter, and it answers
 * 0 when the catalog does not know - a screen that shows nothing is honest where one that shows a guessed window is not.
 * [warm] fetches, off the main thread, at most once a day, and only when a surface has asked for something.
 *
 * The download is the only part of this that touches the network, and it is deliberately dull: a plain GET with a
 * timeout, read into a string, handed to the store, which decides whether it is the shape we know. A failed download
 * changes nothing: the store keeps the copy it had, and a phone with no copy shows what it showed before the catalog
 * existed.
 */
final class OmniCatalog {

    private static final String URL = "https://models.dev/api.json";
    private static final int TIMEOUT_MS = 20_000;

    private static volatile CatalogStore store;
    /** One fetch attempt a process: a phone whose network is off must not retry on every screen. */
    private static volatile boolean tried;

    static CatalogStore store() {
        CatalogStore s = store;
        if (s != null) return s;
        synchronized (OmniCatalog.class) {
            if (store == null) {
                Context c = BuddyApp.context();
                File file = new File(c.getApplicationContext().getFilesDir(), CatalogStore.FILE_NAME);
                store = new CatalogStore(file, System::currentTimeMillis, OmniCatalog::download,
                        CatalogStore.DAY_MILLIS);
            }
            return store;
        }
    }

    /**
     * The model's context window in tokens, or 0 when the catalog does not say.
     *
     * [provider] may be empty - a chat knows its backend's name, not the catalog's provider key - and then the answer
     * comes only from an id that exactly one provider has (see CatalogFacts).
     */
    static long window(String provider, String model) {
        warm();
        try {
            Integer w = CatalogFacts.INSTANCE.window(store().models(), provider, model);
            return w == null ? 0 : w;
        } catch (RuntimeException e) {
            return 0; // (a catalog is a convenience: it never fails a screen)
        }
    }

    /** Fetches when the copy is old, on a thread of its own. Called where the facts are first wanted, never at launch. */
    static void warm() {
        final CatalogStore s = store();
        if (tried || !s.isStale()) return;
        tried = true;
        Thread t = new Thread(() -> {
            try {
                s.refreshIfStale();
            } catch (RuntimeException ignored) {
            }
        }, "models-catalog");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static String download() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(URL).openConnection();
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                return out.toString("UTF-8");
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
