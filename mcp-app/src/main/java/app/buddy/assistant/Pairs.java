package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.Collection;

/**
 * Buddy MCP's PairBook, kept in a file of its own that no export takes along, with what Android says about its apps. Any
 * thread. When a pair goes, the app's session ends with it.
 *
 * Android tells this app when another was uninstalled or its data was cleared (McpPackageReceiver), but not while the
 * user has this one stopped by force. So the time of the first install is compared too: with each message, as this app's
 * process starts, and when the list is opened.
 */
final class Pairs {
    private static final String KEY = "pairs";

    private final PackageManager pm;
    private final CallerRules callers;
    private final McpSession session;
    private final RunControl.Clock clock;
    private final SharedPreferences sp;
    /** Guarded by itself. */
    private final PairBook book;

    Pairs(Context c, CallerRules callers, McpSession session, RunControl.Clock clock) {
        pm = c.getPackageManager();
        this.callers = callers;
        this.session = session;
        this.clock = clock;
        sp = c.getSharedPreferences("pairs", Context.MODE_PRIVATE);
        book = new PairBook(sp.getString(KEY, ""));
        all();
    }

    /** What Android has about the app, or null when it isn't installed. */
    PackageInfo info(String pkg) {
        try {
            return pm.getPackageInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private long installed(String pkg) {
        PackageInfo i = info(pkg);
        return i == null ? 0 : i.firstInstallTime;
    }

    /** The app's name as Android shows it. */
    String label(PackageInfo i) {
        return i.applicationInfo.loadLabel(pm).toString();
    }

    boolean fromPlay(String pkg) {
        try {
            return "com.android.vending".equals(pm.getInstallSourceInfo(pkg).getInstallingPackageName());
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ for Buddy Code's messages

    /** Does the user let this app use the screen? */
    boolean allows(CallerRules.Caller c) {
        synchronized (book) {
            return book.has(c.pkg) && book.paired(c, installed(c.pkg), callers);
        }
    }

    /** It said HELLO and gets a line. */
    void used(CallerRules.Caller c) {
        synchronized (book) {
            book.used(c.pkg, System.currentTimeMillis());
            save();
        }
    }

    /** It asks to be paired: the dialog it starts now shows this. One that is still open for an older request closes. */
    void ask(CallerRules.Caller c) {
        synchronized (book) {
            book.ask(new PairBook.Request(c, installed(c.pkg), clock.now()));
        }
        clock.later(McpPairActivity::closeOutdated, 0);
    }

    // ------------------------------------------------------------------ for the dialog

    /** The request it is for, or null. */
    PairBook.Request take() {
        synchronized (book) {
            return book.take(clock.now());
        }
    }

    boolean outdated(PairBook.Request r) {
        synchronized (book) {
            return book.outdated(r);
        }
    }

    boolean changed(CallerRules.Caller c) {
        synchronized (book) {
            return book.changed(c, callers);
        }
    }

    /** The user said yes. False when the app isn't the one any more that asked: then nothing is kept. */
    boolean pair(PairBook.Request r) {
        CallerRules.Caller now = callers.caller(r.caller.uid);
        synchronized (book) {
            if (now == null || !now.pkg.equals(r.caller.pkg) || !now.digest.equals(r.caller.digest)
                    || r.installed == 0 || installed(now.pkg) != r.installed || book.outdated(r)) return false;
            book.pair(r, System.currentTimeMillis());
            save();
        }
        return true;
    }

    // ------------------------------------------------------------------ the list

    /** The pairs there are, without those whose app is gone or was installed anew. */
    Collection<PairBook.Pair> all() {
        boolean gone;
        Collection<PairBook.Pair> left;
        synchronized (book) {
            gone = !book.stale(this::installed).isEmpty();
            if (gone) save();
            left = book.all();
        }
        if (gone) session.unpaired();
        return left;
    }

    /** The user, the app itself or Android ends the pair (nothing happens where there is none). */
    void remove(String pkg) {
        synchronized (book) {
            if (!book.remove(pkg)) return;
            save();
        }
        session.unpaired();
        clock.later(McpScreen::changed, 0);
    }

    private void save() {
        sp.edit().putString(KEY, book.text()).apply();
    }
}
