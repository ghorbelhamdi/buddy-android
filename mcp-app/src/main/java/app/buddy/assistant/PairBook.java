package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The apps the user lets use the screen, and the one that asks for it now. A pair is the user's yes for an app with that
 * certificate, as it was installed then: nothing in it is secret, since Android says who sends a message.
 *
 * Plain Java with nothing of Android in it, so tools/pairs-test.sh runs it on a computer. Pairs keeps it in a file, and
 * is the only one that uses it, one thread at a time.
 */
final class PairBook {
    /** How long a request waits for the dialog that Buddy Code starts for it. */
    static final long REQUEST_MS = 2 * 60_000;

    static final class Pair {
        final String pkg, digest;
        /** When the app was first installed (as Android says it: an update leaves it, a new install doesn't). */
        final long installed;
        /** When the user allowed it, and when it last connected; 0: not yet. */
        final long allowed, used;

        Pair(String pkg, String digest, long installed, long allowed, long used) {
            this.pkg = pkg;
            this.digest = digest;
            this.installed = installed;
            this.allowed = allowed;
            this.used = used;
        }
    }

    /** An app that asks to be paired. */
    static final class Request {
        final CallerRules.Caller caller;
        final long installed;
        /** When it asked, by a clock that never goes back. */
        final long at;

        Request(CallerRules.Caller caller, long installed, long at) {
            this.caller = caller;
            this.installed = installed;
            this.at = at;
        }
    }

    private final Map<String, Pair> pairs = new LinkedHashMap<>();
    /** For each app the certificate it was last paired with, also after its pair is gone. */
    private final Map<String, String> last = new HashMap<>();
    /** The request no dialog has taken yet, and when the newest one of all came. */
    private Request waiting;
    private long newest = -1;

    /** saved: what text() gave, or "" for a new one. */
    PairBook(String saved) {
        for (String line : saved.split("\n")) {
            String[] f = line.split(" ");
            if (f.length == 6 && f[0].equals("pair")) {
                pairs.put(f[1], new Pair(f[1], f[2], Long.parseLong(f[3]), Long.parseLong(f[4]), Long.parseLong(f[5])));
            } else if (f.length == 3 && f[0].equals("last")) {
                last.put(f[1], f[2]);
            }
        }
    }

    /** All that is to be kept, a line each: neither a package nor a digest has a space in it. */
    String text() {
        StringBuilder s = new StringBuilder();
        for (Pair p : pairs.values()) {
            s.append("pair ").append(p.pkg).append(' ').append(p.digest).append(' ').append(p.installed).append(' ')
                    .append(p.allowed).append(' ').append(p.used).append('\n');
        }
        for (Map.Entry<String, String> e : last.entrySet()) {
            s.append("last ").append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        }
        return s.toString();
    }

    // ------------------------------------------------------------------ the pairs

    Collection<Pair> all() {
        return new ArrayList<>(pairs.values());
    }

    boolean has(String pkg) {
        return pairs.containsKey(pkg);
    }

    /** May this app, first installed then, use the screen? */
    boolean paired(CallerRules.Caller c, long installed, CallerRules rules) {
        Pair p = pairs.get(c.pkg);
        return p != null && p.installed == installed && rules.stands(c, p.digest);
    }

    /** The user said yes to it. Replaces the pair it had. */
    void pair(Request r, long now) {
        pairs.put(r.caller.pkg, new Pair(r.caller.pkg, r.caller.digest, r.installed, now, 0));
        last.put(r.caller.pkg, r.caller.digest);
    }

    /** It connected. */
    void used(String pkg, long now) {
        Pair p = pairs.get(pkg);
        if (p != null) pairs.put(pkg, new Pair(p.pkg, p.digest, p.installed, p.allowed, now));
    }

    /** False when it had no pair. */
    boolean remove(String pkg) {
        return pairs.remove(pkg) != null;
    }

    /** Is this another certificate than the one the app was last paired with? Not for one its key was changed to with a proof. */
    boolean changed(CallerRules.Caller c, CallerRules rules) {
        String was = last.get(c.pkg);
        return was != null && !rules.signed(c, was);
    }

    // ------------------------------------------------------------------ the request

    /** The newest request is the one that counts. */
    void ask(Request r) {
        waiting = r;
        newest = r.at;
    }

    /** For a dialog that opens: the request that waits, once; null when there is none, or it is too old. */
    Request take(long now) {
        Request r = waiting;
        waiting = null;
        return r == null || now - r.at >= REQUEST_MS ? null : r;
    }

    /** Did a newer one come after this one? */
    boolean outdated(Request r) {
        return newest > r.at;
    }

    /** Takes out the pairs that no longer match their app; installed: when each was first installed, 0 for one that is gone. */
    List<String> stale(java.util.function.ToLongFunction<String> installed) {
        List<String> gone = new ArrayList<>();
        for (Pair p : all()) {
            if (installed.applyAsLong(p.pkg) == p.installed) continue;
            pairs.remove(p.pkg);
            gone.add(p.pkg);
        }
        return gone;
    }
}
