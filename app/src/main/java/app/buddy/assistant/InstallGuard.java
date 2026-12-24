package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

/**
 * A short window after Buddy opened Android's installer: its dialog still waits for the user, so work that must not
 * touch APKs or builds waits too. The time and package are kept where every edition can read them (Updates.installerOpened).
 */
final class InstallGuard {
    static boolean openingInstaller(Context c) {
        SharedPreferences recent = c.getSharedPreferences("installer_guard", 0);
        String pkg = recent.getString("package", null);
        long opened = recent.getLong("opened", 0);
        long age = System.currentTimeMillis() - opened;
        if (pkg == null || age < 0 || age > 15000) return false;
        try {
            return c.getPackageManager().getPackageInfo(pkg, 0).lastUpdateTime < opened;
        } catch (PackageManager.NameNotFoundException missing) {
            return true;
        }
    }
}
