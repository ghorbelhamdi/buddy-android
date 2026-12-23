package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;

/**
 * What Google Play allows no app: Buddy's own updates, downloaded and installed by Buddy itself, and the agents' tools
 * that install apps, run commands on the phone and read its calls and SMS. Only the full Buddy has it.
 */
interface Sideload {
    /** This app's; null in Buddy Code and Buddy MCP, so every caller handles null. */
    static Sideload get() {
        FullFeatures full = Edition.full();
        return full == null ? null : full.sideload();
    }

    /** Asks for a newer Buddy at most once a day, and only while Update notices is on: a notice for each new version. */
    void maybeCheck(Context c);

    /** Looks for a newer Buddy now, then shows what's new with Update, or says there is none. False: it can't here. */
    boolean openUpdateSheet(Activity a);

    /** The user switched Update notices: Off takes a waiting notice away, On also tells again of a version told before. */
    void setNotices(Context c, boolean on);

    /** A newer Buddy, {version, what's new}, or null when this is the newest one (network: not the main thread). */
    String[] newer() throws Exception;

    /** The tools phone_shell, install_apk, wait_for_install, update_buddy, call_log and sms_list. */
    ToolProvider tools();
}
