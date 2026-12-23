package app.buddy.assistant;

/**
 * Is the sender of a message the app it should be? Android names the sender's uid, which no app can forge; the rest is
 * its package and its signing certificate. Asked anew for every message, so nothing can be out of date.
 */
final class CallerRules {
    /** What Android says about a uid. */
    interface Packages {
        /** Its packages; null or empty for one without (an isolated process). */
        String[] of(int uid);

        /** Is it signed with the certificate of this SHA-256, now or earlier in its signing history? */
        boolean signed(int uid, byte[] sha256);
    }

    /** An app that may ask, and the certificate it was known by. */
    static final class Caller {
        final int uid;
        final String pkg, digest;

        Caller(int uid, String pkg, String digest) {
            this.uid = uid;
            this.pkg = pkg;
            this.digest = digest;
        }
    }

    /** Android gives each of its users a range of this many uids (UserHandle). */
    private static final int PER_USER = 100_000;

    private final Packages packages;
    private final int ownUid;
    /** One line for each app: its package, then the SHA-256 of each certificate it may have, as hex digits. */
    private final String[][] known;

    CallerRules(Packages packages, int ownUid, String[][] known) {
        this.packages = packages;
        this.ownUid = ownUid;
        this.known = known;
    }

    /** The app behind this uid, or null when it isn't one of the known ones. */
    Caller caller(int uid) {
        // (another Android user has copies of its own of both apps, and their uids are others)
        if (uid < 0 || uid == ownUid || uid / PER_USER != ownUid / PER_USER) return null;
        String[] names = packages.of(uid);
        if (names == null || names.length != 1) return null; // (a uid that apps share could be any of them)
        for (String[] app : known) {
            if (!app[0].equals(names[0])) continue;
            for (int i = 1; i < app.length; i++) {
                byte[] sha256 = bytes(app[i]);
                if (sha256 != null && packages.signed(uid, sha256)) return new Caller(uid, app[0], app[i]);
            }
        }
        return null;
    }

    /**
     * Does this digest still stand for the app that sent the message: is it one of those the app may have, and one the
     * app is or was signed with? For a digest that was kept, as one taken out of the list stops counting at once.
     */
    boolean stands(Caller c, String digest) {
        if (c.digest.equals(digest)) return true; // (caller has just asked Android about that one)
        for (String[] app : known) {
            if (!app[0].equals(c.pkg)) continue;
            for (int i = 1; i < app.length; i++) if (app[i] != null && app[i].equals(digest)) return signed(c, digest);
        }
        return false;
    }

    /** Is or was the app signed with the certificate of this digest, listed or not? */
    boolean signed(Caller c, String digest) {
        byte[] sha256 = bytes(digest);
        return sha256 != null && packages.signed(c.uid, sha256);
    }

    /** The start of a digest, for the user to compare: 5D9A B7EF 9518 2D6E. */
    static String brief(String digest) {
        return digest.substring(0, 16).toUpperCase(java.util.Locale.ROOT).replaceAll("(.{4})(?=.)", "$1 ");
    }

    /** A SHA-256's bytes, or null for anything that isn't 64 hex digits: an empty one matches nothing. */
    static byte[] bytes(String hex) {
        if (hex == null || !hex.matches("[0-9a-fA-F]{64}")) return null;
        byte[] out = new byte[32];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return out;
    }
}
