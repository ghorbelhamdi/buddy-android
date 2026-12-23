package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;

/** What Android says about the sender of a message, for CallerRules. */
final class Callers implements CallerRules.Packages {
    private final PackageManager pm;

    Callers(Context c) {
        pm = c.getPackageManager();
    }

    @Override
    public String[] of(int uid) {
        return pm.getPackagesForUid(uid);
    }

    /** Also true for a certificate the app was signed with before its key was changed with a proof. */
    @Override
    public boolean signed(int uid, byte[] sha256) {
        return pm.hasSigningCertificate(uid, sha256, PackageManager.CERT_INPUT_SHA256);
    }
}
