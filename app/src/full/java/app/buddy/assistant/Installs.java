package app.buddy.assistant;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One call of install_apk, wait_for_install or update_buddy (see SideloadTools): Android's installer for an app from
 * Buddy's Linux, or background mode's helper in its place, and Buddy's own updates.
 */
final class Installs {
    private final BuddyCore svc;
    private final ScreenCall call;
    /** Phone control's service when the call began. */
    private final BuddyService at = BuddyService.get();

    Installs(BuddyCore svc, ScreenCall call) {
        this.svc = svc;
        this.call = call;
    }

    private BuddyService screen() {
        return SideloadTools.screen(at);
    }

    /** update_buddy, install_apk and wait_for_install. */
    String run(String name, JSONObject a) throws Exception {
        switch (name) {
            case "update_buddy":
                if (Flavor.FDROID) return fdroidUpdates();
                return updateBuddy(a.optBoolean("install", false));
            case "install_apk": {
                JSONArray many = a.optJSONArray("paths");
                if (many == null || many.length() == 0) return installApk(a.optString("path", null));
                List<String> l = new ArrayList<>();
                for (int i = 0; i < many.length(); i++) l.add(many.optString(i));
                return installQuietly(l, true);
            }
            default:
                screen().installWaits++;
                try {
                    return waitForInstall(a.getString("package"), a.optLong("min_version_code", 0),
                            Math.max(10, Math.min(300, a.optInt("timeout_s", 120))));
                } finally {
                    screen().installWaits--;
                }
        }
    }

    /**
     * The F-Droid build's answer to "update Buddy": an F-Droid app that installed it updates it; a copy installed some
     * other way (its APK from the GitHub release) gets no updates until the user installs the normal buddy.apk.
     */
    private String fdroidUpdates() {
        String by = null;
        try {
            by = svc.getPackageManager().getInstallSourceInfo(svc.getPackageName()).getInstallingPackageName();
        } catch (Exception ignored) {
        }
        boolean fdroid = by != null && (by.contains("fdroid") || by.equals("com.looker.droidify") || by.contains("neo_store"));
        if (fdroid) return "This Buddy is from F-Droid, which updates it: the user checks for updates in their F-Droid app.";
        return "This is Buddy's F-Droid build, but no F-Droid app installed it (" + (by == null ? "installed from a file" : "installed by " + by)
                + "), so nothing updates it. Tell the user: install the latest buddy.apk from "
                + "https://github.com/ghorbelhamdi/buddy-android/releases/latest over it (chats and settings stay, and that one "
                + "updates itself), or get Buddy from F-Droid.";
    }

    private long installedVersion(String pkg) {
        try {
            return svc.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    /** Is an installer / Play Protect dialog what the user is looking at? */
    private boolean installerOnScreen() {
        return installerOnScreen(false);
    }

    /**
     * The installer Buddy opened still waits for the user: recent, and its app not installed since (by the time of the
     * install, not the version: a rebuild often keeps its versionCode).
     */
    private boolean installPending() {
        String p = Updates.pendingPkg;
        if (p == null || System.currentTimeMillis() - Updates.installerOpenedAt > 10 * 60_000) return false;
        try {
            return svc.getPackageManager().getPackageInfo(p, 0).lastUpdateTime < Updates.installerOpenedAt;
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    /** unreadable: an app window in front that can't be read counts too (for waiting; not for refusing a second one). */
    private boolean installerOnScreen(boolean unreadable) {
        // Play services, the Play Store and unreadable windows are the installer's only just after one was opened
        // (Play Protect's scan, the update screen); otherwise a sign-in sheet or the Store itself blocked installs
        boolean recent = System.currentTimeMillis() - Updates.installerOpenedAt < 10 * 60_000;
        unreadable &= recent;
        // on the user's real screen, where installers always open (Background.startOnUserScreen)
        for (AccessibilityWindowInfo w : screen().getWindows()) {
            AccessibilityNodeInfo r = w.getRoot();
            // an app window in front that can't be read: the installer was one (its update screen for Buddy itself
            // hid its content), and wait_for_install gave up on it after 12 s while the user was about to tap Update
            if (unreadable && (r == null || r.getPackageName() == null) && w.isActive()
                    && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) return true;
            if (r == null || r.getPackageName() == null) continue;
            String p = r.getPackageName().toString();
            if (p.contains("packageinstaller") || (recent && p.equals("com.android.vending"))) return true;
            // Play Protect's scan ("This app looks safe", Install / Don't install) comes from Play services, not the
            // installer: unseen, the agent was told the installer was gone, opened it again, and two stacked up
            if (recent && p.equals("com.google.android.gms")) return true;
            if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM && w.getTitle() != null
                    && w.getTitle().toString().toLowerCase(Locale.ROOT).contains("install")) return true;
            if ("android".equals(p) && w.isActive()) return true; // "Open with" chooser
        }
        return false;
    }

    /**
     * Android's install dialog closes on a touch outside it: a finger already on the screen when it appeared closed
     * it 0.09 s later, unseen (logcat, 2026-12-03: PackageInstallerActivity resumed, input_interaction, finished),
     * and only a buzz was left. Gone within 0.7 s of showing, with its app not installed: opened again, once. (Not
     * longer: a person reading it and tapping Cancel takes more than that, and Cancel must stay a no.)
     */
    private void reopenIfTouchedAway(final Intent open) {
        new Thread(() -> {
            long start = System.currentTimeMillis(), seen = 0;
            try {
                while (System.currentTimeMillis() - start < 6000) {
                    boolean on = installerOnScreen(true);
                    long now = System.currentTimeMillis();
                    if (on && seen == 0) seen = now;
                    if (!on && seen > 0) {
                        if (now - seen < 700 && installPending()) Background.startOnUserScreen(screen(), open);
                        return;
                    }
                    Thread.sleep(100);
                }
            } catch (Exception ignored) {
            }
        }, "installer-guard").start();
    }

    private String waitForInstall(String pkg, long minVersion, int timeoutS) throws InterruptedException {
        long before = installedVersion(pkg);
        long need = minVersion > 0 ? minVersion : (before < 0 ? 0 : before + 1);
        svc.showStatus(svc.getString(before < 0 ? R.string.tools_status_tap_install : R.string.tools_status_tap_update));
        screen().nudge();
        long start = System.currentTimeMillis(), lastSeen = start;
        while (System.currentTimeMillis() - start < timeoutS * 1000L) {
            long v = installedVersion(pkg);
            if (v >= 0 && v >= need) {
                svc.showStatus(svc.getString(R.string.tools_status_installed));
                return "Installed " + pkg + " (versionCode " + v + "). The user confirmed the install.";
            }
            if (installerOnScreen(true)) lastSeen = System.currentTimeMillis();
            else if (System.currentTimeMillis() - lastSeen > 12000) {
                return "Not installed yet, and the installer is no longer on screen (the user may have closed it or "
                        + "switched apps). Call install_apk again, then wait_for_install again.";
            }
            Thread.sleep(1000);
        }
        return "Timed out after " + timeoutS + " s: the user hasn't confirmed the install. Ask them whether they want to "
                + "install it, instead of waiting longer.";
    }

    /** Copies an APK out of Buddy's Linux and opens Android's installer for it. */
    private String installApk(String path) throws Exception {
        String chat = call.chat;
        if (!ChatHub.get(svc).devFor(chat)) {
            return chat != null ? "Installing apps needs Linux tools in this chat. Ask the user to turn them on in the "
                    + "chat's header (the Linux tools chip under its title), wait until they say it's done, then call "
                    + "install_apk again."
                    : "Installing apps needs Linux tools. Ask the user to turn on 'Linux tools in new chats' in Buddy's "
                    + "Settings (it also covers sessions outside Buddy's chats, like this one), wait until they say it's "
                    + "done, then call install_apk again.";
        }
        // (one installer at a time: a second on top of a waiting one, or of Play Protect's scan, left two dialogs;
        // checked before the copy: the waiting installer reads that very file)
        // (only Buddy's own installer still waiting for its app: a finished one's "App installed" screen, a chooser or
        // the Play Store left open don't stop a new install)
        // the user chose installs without Android's dialog, and the helper runs: Buddy's own card, then the helper
        if (path != null && path.startsWith("/") && quietInstalls()) {
            String done = installQuietly(java.util.Collections.singletonList(path), false);
            if (done != null) return done;
        }
        if (installPending() && installerOnScreen()) return "The installer is still open on the user's screen (or Play Protect is checking "
                + "the app): nothing new was opened. Call wait_for_install and let the user finish it there.";
        java.io.File out = FilesProvider.apkFile(svc);
        if (path != null && path.matches("http://(127\\.0\\.0\\.1|localhost):\\d+/.*")) {
            // only from this phone: another app (e.g. Termux) serving an APK it built
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(path).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(30000);
            try (java.io.InputStream in = c.getInputStream(); java.io.OutputStream o = new java.io.FileOutputStream(out)) {
                copy(in, o);
            } catch (java.io.IOException e) {
                return "Couldn't download " + path + ": " + e.getMessage();
            } finally {
                c.disconnect();
            }
            if (out.length() < 4) return "No APK at " + path + ".";
        } else {
            if (path == null || !path.startsWith("/") || !path.endsWith(".apk")) return "Give the full path of an .apk file.";
            java.io.File root = Linux.root(svc).getCanonicalFile();
            java.io.File f = new java.io.File(root, path.substring(1)).getCanonicalFile();
            if (!f.getPath().startsWith(root.getPath() + "/") || !f.isFile()) return "No APK at " + path + ".";
            try (java.io.InputStream in = new java.io.FileInputStream(f); java.io.OutputStream o = new java.io.FileOutputStream(out)) {
                copy(in, o);
            }
        }
        if (!svc.getPackageManager().canRequestPackageInstalls()) {
            Background.startOnUserScreen(screen(), new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:" + svc.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "Buddy isn't allowed to install apps yet. Android's settings page for that is open now: ask the user to "
                    + "turn on 'Allow from this source' for Buddy, wait until they say it's done, then call install_apk again.";
        }
        Updates.installerOpened(svc, out);
        // CLEAR_TASK: the last install's installer stays in Recents with this same intent (same file, same URI), and
        // NEW_TASK alone brought that finished one back instead of opening the new one: nothing showed until a
        // second or third try (seen in dumpsys activity recents)
        Intent open = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(FilesProvider.apkUri(), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Background.startOnUserScreen(screen(), open);
        reopenIfTouchedAway(open);
        return "The installer is open. The user must tap Install/Update and confirm (you can't). Call wait_for_install now.";
    }

    /** Installs go through background mode's helper, with Buddy's card in place of Android's dialog (the user's switch). */
    private boolean quietInstalls() {
        return !call.rule && Prefs.quietInstall(svc) && Background.setUp(svc) && Background.alive(svc);
    }

    /**
     * install_apk without Android's installer: one card names every app (what the APK itself says it is: its name,
     * its package, its version), and after the user's yes the helper installs them as the shell user. Only files in
     * Buddy's Linux, never Buddy itself, never in a notification rule's run.
     */
    private String installQuietly(List<String> paths, boolean several) throws Exception {
        String chat = call.chat;
        if (!ChatHub.get(svc).devFor(chat)) return "Installing apps needs Linux tools in this chat. Ask the user to turn them on, "
                + "wait until they say it's done, then call install_apk again.";
        if (!quietInstalls()) {
            if (!several) return null; // (the helper went meanwhile: Android's installer, as without the switch)
            return "Several apps at once install only without Android's dialog, and that isn't available now: the user "
                    + "turns it on in Settings → Background mode → Install apps without Android's dialog, and background "
                    + "mode's helper has to be running. Call install_apk with one path at a time instead: Android's "
                    + "installer opens for each, and the user taps Install.";
        }
        if (paths.size() > 20) return "At most 20 apps at a time.";
        PackageManager pm = svc.getPackageManager();
        java.io.File root = Linux.root(svc).getCanonicalFile();
        List<java.io.File> files = new ArrayList<>();
        List<String> names = new ArrayList<>();
        StringBuilder lines = new StringBuilder();
        // Each file is copied out of Buddy's Linux first, and the card and the install both go by that copy: read
        // where the agent can still write, the file could be another one by the time the user has said yes
        java.io.File hold = new java.io.File(svc.getCacheDir(), "install-" + System.nanoTime());
        try {
            if (!hold.mkdirs()) return "Buddy couldn't make room for a copy of the app. Nothing was installed.";
            for (String path : paths) {
                if (path == null || !path.startsWith("/") || !path.endsWith(".apk")) return "Give the full path of each .apk file in Buddy's Linux.";
                java.io.File src = new java.io.File(root, path.substring(1)).getCanonicalFile();
                if (!src.getPath().startsWith(root.getPath() + "/") || !src.isFile()) return "No APK at " + path + ".";
                java.io.File f = new java.io.File(hold, files.size() + ".apk");
                try (java.io.InputStream in = new java.io.FileInputStream(src); java.io.OutputStream o = new java.io.FileOutputStream(f)) {
                    copy(in, o);
                }
                android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(f.getPath(), 0);
                if (pi == null || pi.applicationInfo == null) return path + " isn't an app Android can read. Nothing was installed.";
                if (svc.getPackageName().equals(pi.packageName)) {
                    return "That is Buddy itself, which isn't installed this way: its updates come with update_buddy. Nothing was installed.";
                }
                pi.applicationInfo.sourceDir = pi.applicationInfo.publicSourceDir = f.getPath();
                // (the app's own words, written by whoever built it: one line each, and short)
                String label = Untrusted.line(String.valueOf(pi.applicationInfo.loadLabel(pm)));
                if (label.length() > 40) label = label.substring(0, 40) + "…";
                String version = Untrusted.line(pi.versionName == null ? "" : pi.versionName);
                if (version.length() > 20) version = version.substring(0, 20) + "…";
                boolean has;
                try {
                    pm.getPackageInfo(pi.packageName, 0);
                    has = true;
                } catch (PackageManager.NameNotFoundException e) {
                    has = false;
                }
                files.add(f);
                names.add(label + " (" + pi.packageName + ")");
                lines.append("• ").append(label).append(" · ").append(pi.packageName).append(" · ").append(version)
                        .append(has ? " · " + svc.getString(R.string.update_action) : "").append('\n');
            }
            String answer = svc.askConfirm(svc.getString(R.string.tools_card_install, lines.toString().trim()), false);
            if (!answer.startsWith("APPROVED")) return "Not installed. " + answer;
            StringBuilder out = new StringBuilder();
            boolean any = false;
            for (int i = 0; i < files.size(); i++) {
                String[] r = Background.install(screen(), files.get(i));
                if (r == null) {
                    out.append("Not installed: ").append(names.get(i)).append(": background mode's helper didn't answer.\n");
                } else if ("1".equals(r[0])) {
                    any = true;
                    out.append("Installed: ").append(names.get(i)).append(".\n");
                } else {
                    out.append("Not installed: ").append(names.get(i)).append(": ").append(r[1]).append('\n');
                }
            }
            return out.toString().trim() + (any ? "\nNo wait_for_install is needed. open_app starts one." : "");
        } finally {
            java.io.File[] left = hold.listFiles();
            if (left != null) for (java.io.File f : left) f.delete();
            hold.delete();
        }
    }

    /** Buddy's own updates (see {@link Updates}). */
    private String updateBuddy(boolean install) {
        Updates.Release r;
        try {
            r = Updates.latest();
        } catch (Exception e) {
            return "Couldn't reach GitHub to check for updates (" + e.getMessage() + "). " + Updates.MANUAL;
        }
        String head = "Installed: Buddy " + BuildInfo.VERSION + ". Latest release: " + r.version + ".";
        if (!r.newer()) return head + " Buddy is up to date.";
        if (!install) {
            return head + " An update is available. What's new:\n" + r.notes + "\n\nAsk the user if they want it now; "
                    + "if yes, call update_buddy with install=true.";
        }
        svc.showStatus(svc.getString(R.string.tools_status_downloading, r.version));
        String res = Updates.install(screen(), r);
        if (Updates.NEEDS_PERMISSION.equals(res)) {
            return "Downloaded Buddy " + r.version + ", but Buddy isn't allowed to install apps yet. Android's settings page "
                    + "for that is open now: ask the user to turn on 'Allow from this source' for Buddy, then call "
                    + "update_buddy with install=true again.";
        }
        if (!Updates.OPENED.equals(res)) return res + " " + Updates.MANUAL;
        return "The installer is open with Buddy " + r.version + ". Tell the user now, in one line, to tap Update (only "
                + "they can): Buddy restarts once it's installed, which ends this task, and their chats stay. Then stop; "
                + "don't call wait_for_install.";
    }

    private static void copy(java.io.InputStream in, java.io.OutputStream o) throws java.io.IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
    }
}
