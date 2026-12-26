package app.buddy.assistant;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.SystemClock;

/**
 * Hands the background helper its key (see HelperWire). The helper asks for it here at its start, through Android's
 * `content` command: Android itself says that the caller is the shell user, which no app can be. So the key is on no
 * command line, goes through no port, and whatever adb connected to learns nothing. Each start gets a new one, and only
 * while Buddy is starting a helper. "proof" is the same for the adb connection: a word only this phone's shell user can
 * read, so Buddy knows that the port it found is this phone's adb and not something else that speaks like it.
 */
public final class HelperKeys extends ContentProvider {
    /** Until when a helper may fetch its key (ms since boot), and the word that proves this start's adb. */
    private static long until;
    private static String proof;

    static String authority(Context c) {
        return c.getPackageName() + ".helper";
    }

    /** Buddy starts a helper within this time. The word adb has to bring (see proof). */
    static synchronized String expect(long ms) {
        until = SystemClock.elapsedRealtime() + ms;
        return proof = HelperWire.random(16);
    }

    /** The helper runs: nobody gets a key until the next start. */
    static synchronized void done() {
        until = 0;
        proof = null;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid(); // (0: the phone's adb runs as root, after `adb root`)
        if (uid != android.os.Process.SHELL_UID && uid != 0) throw new SecurityException("not for apps");
        Bundle b = new Bundle();
        synchronized (HelperKeys.class) {
            if (SystemClock.elapsedRealtime() >= until) return b;
            if ("proof".equals(method)) b.putString("proof", proof);
            if ("key".equals(method)) b.putString("key", Prefs.newBackgroundKey(getContext()));
        }
        return b;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
