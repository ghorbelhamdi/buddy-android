package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

final class Prefs {
    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("buddy", Context.MODE_PRIVATE);
    }

    /** Each chat's unsent text, kept when Android closes the chat or the app (#133). */
    static SharedPreferences drafts(Context c) {
        return c.getSharedPreferences("drafts", Context.MODE_PRIVATE);
    }

    /** The chat that was on the screen when Buddy was left (Home, another app), and when: Buddy's icon opens it again. */
    static void setLeftChat(Context c, String id) {
        sp(c).edit().putString("left_chat", id).putLong("left_chat_at", System.currentTimeMillis()).apply();
    }

    static String leftChat(Context c) {
        long at = sp(c).getLong("left_chat_at", 0);
        return System.currentTimeMillis() - at < 6 * 3600_000L ? sp(c).getString("left_chat", null) : null;
    }

    /** Shared secret for the local MCP server; made at the first start, and kept until it is replaced (newToken). */
    static synchronized String token(Context c) {
        String t = sp(c).getString("token", null);
        return t == null ? newToken(c) : t;
    }

    /** Another one in its place (McpServer.newToken, replaceTokens). */
    static synchronized String newToken(Context c) {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        sp(c).edit().putString("token", sb.toString()).apply();
        return sb.toString();
    }

    /** Background mode: Buddy's adb is paired with this phone's Wireless debugging (see Background). */
    static boolean backgroundPaired(Context c) {
        return sp(c).getBoolean("bg_paired", false);
    }

    static void setBackgroundPaired(Context c, boolean paired) {
        sp(c).edit().putBoolean("bg_paired", paired).apply();
    }

    /**
     * On this phone a chat's hidden screen sleeps and wakes with the phone's own (the helper said so when it made one,
     * or when a step met a dark screen): what "Keep the screen on while it works" goes by when the phone is locked
     * (issue #91). Cleared when it makes one with a power of its own, as after an update of Android.
     */
    static boolean backgroundSharedPower(Context c) {
        return sp(c).getBoolean("bg_shared_power", false);
    }

    static void setBackgroundSharedPower(Context c, boolean shared) {
        if (backgroundSharedPower(c) != shared) sp(c).edit().putBoolean("bg_shared_power", shared).apply();
    }

    /** Why background mode's last set-up, Pair again or Start now didn't work (null: the last one worked). */
    static String backgroundWhy(Context c) {
        return sp(c).getString("bg_why", null);
    }

    static long backgroundWhyAt(Context c) {
        return sp(c).getLong("bg_why_at", 0);
    }

    /** Whether that reason calls for Pair again (a pairing that failed, or one the phone forgot). */
    static boolean backgroundWhyPair(Context c) {
        return sp(c).getBoolean("bg_why_pair", false);
    }

    static void setBackgroundWhy(Context c, String why, boolean pair) {
        if (why == null) sp(c).edit().remove("bg_why").remove("bg_why_at").remove("bg_why_pair").apply();
        else sp(c).edit().putString("bg_why", why).putLong("bg_why_at", System.currentTimeMillis())
                .putBoolean("bg_why_pair", pair).apply();
    }

    /** The key of the background helper that runs, or ran last (null: none has fetched one yet, see HelperKeys). */
    static String backgroundKey(Context c) {
        return sp(c).getString("bg_key", null);
    }

    /** A helper starts: a new key for it. The one before is over, and so is the token of an older Buddy's helper. */
    static String newBackgroundKey(Context c) {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        sp(c).edit().putString("bg_key", sb.toString()).remove("bg_token").commit();
        return sb.toString();
    }

    static void forgetBackgroundKey(Context c) {
        sp(c).edit().remove("bg_key").remove("bg_token").apply();
    }

    /**
     * The token a helper of Buddy 3.0 or older was started with, while one may still run: only to have it start this
     * version's (Background.handOver). Null afterwards.
     */
    static String backgroundToken(Context c) {
        return sp(c).getString("bg_token", null);
    }

    /** New chats start in background mode (each chat has its own switch in Chat options). */
    static boolean backgroundDefault(Context c) {
        return sp(c).getBoolean("bg_default", false);
    }

    static void setBackgroundDefault(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_default", on).apply();
    }

    /** The bubble's live picture is tiny, inside the pill (the user dragged it off a side, issue #36), until they tap it. */
    static boolean thumbMini(Context c) {
        return sp(c).getBoolean("thumb_mini", false);
    }

    static void setThumbMini(Context c, boolean mini) {
        sp(c).edit().putBoolean("thumb_mini", mini).apply();
    }

    /** How wide the bubble's live picture is, as a share of the screen's width (the user resizes it, issue #36). */
    static float thumbScale(Context c) {
        return sp(c).getFloat("thumb_scale", 0.4f);
    }

    static void setThumbScale(Context c, float scale) {
        sp(c).edit().putFloat("thumb_scale", scale).apply();
    }

    /** Where the user put the bubble's live picture: its left and top as shares of the screen (x < 0: under the bubble's pill). */
    static float[] thumbPlace(Context c) {
        return new float[]{sp(c).getFloat("thumb_x", -1f), sp(c).getFloat("thumb_y", -1f)};
    }

    static void setThumbPlace(Context c, float x, float y) {
        sp(c).edit().putFloat("thumb_x", x).putFloat("thumb_y", y).apply();
    }

    /** Phone commands (issue #22): agents in chats with Linux tools may run commands on the phone itself. Off unless the user turns it on. */
    static boolean phoneShell(Context c) {
        return sp(c).getBoolean("bg_shell", false);
    }

    static void setPhoneShell(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_shell", on).apply();
    }

    /**
     * Apps from Buddy's Linux, and Buddy's own updates, are installed by background mode's helper after the user's yes
     * in Buddy (a card, the Update button): Android's installer doesn't open. Off unless the user turns it on.
     */
    static boolean quietInstall(Context c) {
        return sp(c).getBoolean("bg_install", false);
    }

    static void setQuietInstall(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_install", on).apply();
    }

    /** An approval card shows each phone command first. On unless the user turns it off. */
    static boolean phoneShellAsk(Context c) {
        return sp(c).getBoolean("bg_shell_ask", true);
    }

    static void setPhoneShellAsk(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_shell_ask", on).apply();
    }

    /** The port Wireless debugging had when Buddy last reached it (tried first next time). */
    static int backgroundAdbPort(Context c) {
        return sp(c).getInt("bg_adb_port", 0);
    }

    static void setBackgroundAdbPort(Context c, int port) {
        sp(c).edit().putInt("bg_adb_port", port).apply();
    }

    /** Background mode: the phone's debugging also listens on a fixed port, so the helper starts without Wi-Fi (FixedPort). */
    static boolean backgroundFixed(Context c) {
        return sp(c).getBoolean("bg_fixed", false);
    }

    static void setBackgroundFixed(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_fixed", on).apply();
    }

    /** Buddy switched Wireless debugging on itself: it may switch it off again (see DebugLock.release). */
    static boolean wirelessOurs(Context c) {
        return sp(c).getBoolean("bg_wireless_ours", false);
    }

    static void setWirelessOurs(Context c, boolean ours) {
        if (wirelessOurs(c) != ours) sp(c).edit().putBoolean("bg_wireless_ours", ours).apply();
    }

    /** Background mode: Wireless debugging goes back on when the phone switches it off (see DebugLock). */
    static boolean debugLock(Context c) {
        return sp(c).getBoolean("debug_lock", true);
    }

    static void setDebugLock(Context c, boolean on) {
        sp(c).edit().putBoolean("debug_lock", on).apply();
    }

    /** Apps in front on a hidden screen are silenced while they're there (see HiddenMute). On unless switched off. */
    static boolean muteHidden(Context c) {
        return sp(c).getBoolean("bg_mute", true);
    }

    static void setMuteHidden(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_mute", on).apply();
    }

    /**
     * Apps an older Buddy left silent (an explicit PLAY_AUDIO "default", issue #121) have been given "allow" back on
     * this phone (see HiddenMute). Kept here: every key in HiddenMute's own list is an app.
     */
    static boolean muteRepaired(Context c) {
        return sp(c).getBoolean("bg_mute_repaired", false);
    }

    static void setMuteRepaired(Context c) {
        sp(c).edit().putBoolean("bg_mute_repaired", true).commit();
    }

    /** Background mode's helper is started again by Buddy itself after a restart of the phone (see Background). */
    static boolean backgroundRestart(Context c) {
        return sp(c).getBoolean("bg_restart", false);
    }

    static void setBackgroundRestart(Context c, boolean on) {
        sp(c).edit().putBoolean("bg_restart", on).apply();
    }

    /** The boot (Android's count of them) Buddy last tried that in, and how often: at most a few tries per boot. */
    static int backgroundRestartBoot(Context c) {
        return sp(c).getInt("bg_restart_boot", -1);
    }

    static int backgroundRestartTries(Context c) {
        return sp(c).getInt("bg_restart_tries", 0);
    }

    static void setBackgroundRestartTries(Context c, int boot, int tries) {
        sp(c).edit().putInt("bg_restart_boot", boot).putInt("bg_restart_tries", tries).apply();
    }

    /**
     * The user has Buddy's accessibility service on: set when it connects, cleared when Android unbinds it in an
     * orderly way, which is what turning it off in Settings does. A force stop, an update or a crash ends Buddy's
     * process without that, so this stays set and Buddy may switch the service back on by itself.
     */
    static boolean accessWanted(Context c) {
        return sp(c).getBoolean("a11y_wanted", false);
    }

    static void setAccessWanted(Context c, boolean on) {
        if (accessWanted(c) != on) sp(c).edit().putBoolean("a11y_wanted", on).commit(); // (at once: the process may end right after)
    }

    /** An explicit Off also wins over a late bind, including one requested by the helper before the tap. */
    static boolean phoneControlOff(Context c) {
        return sp(c).getBoolean("phone_control_off", false);
    }

    static void setPhoneControl(Context c, boolean on) {
        sp(c).edit().putBoolean("phone_control_off", !on).putBoolean("a11y_wanted", on).remove("phone_control_off_listed")
                .remove("a11y_off_outside").commit();
    }

    /**
     * Buddy's service was running and ended without an Off in Buddy: in Android's settings, or by the phone itself
     * (issue #255). Buddy can't tell those apart, so it only says that it wasn't done here.
     */
    static boolean offOutside(Context c) {
        return !accessWanted(c) && sp(c).getBoolean("a11y_off_outside", false);
    }

    static void setOffOutside(Context c, boolean on) {
        if (sp(c).getBoolean("a11y_off_outside", false) != on) sp(c).edit().putBoolean("a11y_off_outside", on).commit();
    }

    /**
     * Phone control was switched off while Android still listed Buddy's service without it being connected. Android
     * binds such a service later by itself, and that bind isn't the user switching it on: the service refuses it.
     */
    static boolean offWhileListed(Context c) {
        return sp(c).getBoolean("phone_control_off_listed", false);
    }

    static void setOffWhileListed(Context c, boolean on) {
        if (offWhileListed(c) != on) sp(c).edit().putBoolean("phone_control_off_listed", on).commit();
    }

    /** When Buddy last switched its accessibility service back on by itself (not again for a while: never in a loop). */
    static long accessRestoredAt(Context c) {
        return sp(c).getLong("a11y_restored_at", 0);
    }

    static void setAccessRestoredAt(Context c, long at) {
        sp(c).edit().putLong("a11y_restored_at", at).apply();
    }

    /**
     * "Apps that need Buddy off": their packages. Buddy switches itself off while one is open (Aside). Read at every change
     * of the windows: what is kept, not a copy.
     */
    static java.util.Set<String> asideApps(Context c) {
        return sp(c).getStringSet("aside_apps", java.util.Collections.emptySet());
    }

    static void setAsideApp(Context c, String pkg, boolean on) {
        java.util.Set<String> s = new java.util.HashSet<>(asideApps(c));
        if (on ? s.add(pkg) : s.remove(pkg)) sp(c).edit().putStringSet("aside_apps", s).apply();
    }

    /** USB debugging goes off with Buddy for them, where it surely comes back on (AsideRules.debugging). */
    static boolean asideDebugging(Context c) {
        return sp(c).getBoolean("aside_debug", false);
    }

    static void setAsideDebugging(Context c, boolean on) {
        sp(c).edit().putBoolean("aside_debug", on).apply();
    }

    /**
     * When Buddy comes back from such an app, in seconds: after the user left it, after it was closed, and with the screen
     * off. The user's own, up to an hour; 0: right away.
     */
    static int asideLeft(Context c) {
        return sp(c).getInt("aside_left", 120);
    }

    static int asideClosed(Context c) {
        return sp(c).getInt("aside_closed", 10);
    }

    static int asideDark(Context c) {
        return sp(c).getInt("aside_dark", 30);
    }

    /** key: the setting's name, as above. */
    static void setAsideSeconds(Context c, String key, int seconds) {
        sp(c).edit().putInt(key, Math.max(0, Math.min(3600, seconds))).apply();
    }

    /** Buddy is off for such an app now (AsideRules.Visit), or null. At once: Buddy's process may end right after. */
    static String aside(Context c) {
        return sp(c).getString("aside_now", null);
    }

    static void setAside(Context c, String visit) {
        sp(c).edit().putString("aside_now", visit).commit();
    }

    /** Accessibility services the helper switched off for one and couldn't switch on again before it ended, or null. */
    static String asideOwed(Context c) {
        return sp(c).getString("aside_owed", null);
    }

    static void setAsideOwed(Context c, String services) {
        if (!java.util.Objects.equals(asideOwed(c), services)) sp(c).edit().putString("aside_owed", services).apply();
    }

    /** Services of Buddy's other apps that went off with phone control, and come back with it (Aside.othersOff), or null. */
    static String asideOffToo(Context c) {
        return sp(c).getString("aside_off_too", null);
    }

    static void setAsideOffToo(Context c, String services) {
        sp(c).edit().putString("aside_off_too", services).apply();
    }

    /** How long the last time took, for Check Buddy's report (English, without the app's name), or null. */
    static String asideLast(Context c) {
        return sp(c).getString("aside_last", null);
    }

    static void setAsideLast(Context c, String times) {
        sp(c).edit().putString("aside_last", times).apply();
    }

    static int[] bubblePos(Context c) {
        return new int[]{sp(c).getInt("bx", -1), sp(c).getInt("by", 400)};
    }

    /** Agents installed in Buddy's Linux from the last helper ping ("claude,codex", "none"), or null if never answered. */
    static String helperStatus(Context c) {
        return sp(c).getString("helper", null);
    }

    static long helperCheckedAt(Context c) {
        return sp(c).getLong("helper_at", 0);
    }

    static void setHelperStatus(Context c, String status) {
        sp(c).edit().putString("helper", status).putLong("helper_at", System.currentTimeMillis()).apply();
    }

    /** Which agent answers the bubble: "claude" (default), "codex", "opencode", "agy", "grok", "copilot" or "pi". */
    static String backend(Context c) {
        return sp(c).getString("backend", "claude");
    }

    static void setBackend(Context c, String backend) {
        sp(c).edit().putString("backend", backend).apply();
    }

    /**
     * Agents (any MCP client, e.g. Claude Code testing Buddy) may tap and type in Buddy's own screens, except the
     * bubble, approval cards, App permissions and the developer switches. Off by default.
     */
    static boolean agentsTapBuddy(Context c) {
        return sp(c).getBoolean("agents_tap_buddy", false);
    }

    static void setAgentsTapBuddy(Context c, boolean on) {
        sp(c).edit().putBoolean("agents_tap_buddy", on).apply();
    }

    /** Settings → Routines: routines started there run on a hidden screen of their own (background mode set up). */
    /** Other devices: paired devices may look at the phone's screen and the hidden screens (Settings → Other devices). */
    static boolean webScreens(Context c) {
        return sp(c).getBoolean("web_screens", true);
    }

    static void setWebScreens(Context c, boolean on) {
        sp(c).edit().putBoolean("web_screens", on).apply();
    }

    static boolean routinesHidden(Context c) {
        return sp(c).getBoolean("routines_hidden", true);
    }

    static void setRoutinesHidden(Context c, boolean on) {
        sp(c).edit().putBoolean("routines_hidden", on).apply();
    }

    /** Files: dot-files are listed too. */
    static boolean filesHidden(Context c) {
        return sp(c).getBoolean("files_hidden", false);
    }

    static void setFilesHidden(Context c, boolean on) {
        sp(c).edit().putBoolean("files_hidden", on).apply();
    }

    /** The part of a file LinuxFiles is copying into Buddy's Linux now ("": none), to remove if Buddy is closed meanwhile. */
    static String linuxPart(Context c) {
        return sp(c).getString("linux_part", "");
    }

    static void setLinuxPart(Context c, String path) {
        sp(c).edit().putString("linux_part", path).commit(); // (written before the copy starts: it may be cut short)
    }

    /** Sessions outside Buddy (Claude Code in Termux, a PC over Tailscale) work on a hidden screen (see Background). */
    static boolean outsideBackground(Context c) {
        return sp(c).getBoolean("outside_background", false);
    }

    static void setOutsideBackground(Context c, boolean on) {
        sp(c).edit().putBoolean("outside_background", on).apply();
    }

    /** Buddy Code: stay reachable for agents in the user's own terminals while Buddy isn't open (OutsideSessions). */
    static boolean terminalTools(Context c) {
        return sp(c).getBoolean("terminal_tools", false);
    }

    static void setTerminalTools(Context c, boolean on) {
        sp(c).edit().putBoolean("terminal_tools", on).apply();
    }

    /** Buddy Code: sessions outside Buddy use the phone's screen too, as another app lends it (Tools.shut). */
    static boolean outsideScreen(Context c) {
        return sp(c).getBoolean("outside_screen", false);
    }

    static void setOutsideScreen(Context c, boolean on) {
        sp(c).edit().putBoolean("outside_screen", on).apply();
    }

    /** "Phone tools on Tailscale" (see Tailnet): off by default. */
    static boolean tailnetTools(Context c) {
        return sp(c).getBoolean("tailnet_tools", false);
    }

    static void setTailnetTools(Context c, boolean on) {
        sp(c).edit().putBoolean("tailnet_tools", on).apply();
    }

    /** The computers paired for it, as JSON (see Tailnet.devices). */
    static String tailnetDevices(Context c) {
        return sp(c).getString("tailnet_devices", "[]");
    }

    static void setTailnetDevices(Context c, String json) {
        sp(c).edit().putString("tailnet_devices", json).apply();
    }

    /**
     * The first time an agent acts in an app the user has set no mode for, Buddy asks which it gets: Trust or Ask first.
     * On for a new install, off for one set up before 2.3.11, until the user turns it on. In Buddy MCP, which has no
     * first setup, it is on from the start.
     */
    static boolean askNewApps(Context c) {
        return sp(c).getBoolean("ask_new_apps", Edition.MCP);
    }

    static void setAskNewApps(Context c, boolean on) {
        sp(c).edit().putBoolean("ask_new_apps", on).apply();
    }

    /** Notify when a new Buddy release is out (checked about once a day). Never in an app that a store updates. */
    static boolean updateNotices(Context c) {
        return Edition.FULL && !Flavor.FDROID && sp(c).getBoolean("update_notices", true);
    }

    static void setUpdateNotices(Context c, boolean on) {
        sp(c).edit().putBoolean("update_notices", on).apply();
    }

    static long updateCheckedAt(Context c) {
        return sp(c).getLong("update_checked_at", 0);
    }

    static void setUpdateCheckedAt(Context c, long t) {
        sp(c).edit().putLong("update_checked_at", t).apply();
    }

    /** The last version an update notice was shown for (one notice per version). */
    static String updateNotified(Context c) {
        return sp(c).getString("update_notified", "");
    }

    static void setUpdateNotified(Context c, String v) {
        sp(c).edit().putString("update_notified", v).apply();
    }

    /** First-setup choice: apps the user hasn't set (and that aren't on Ask first by default) start on Trust, else Ask first. */
    static boolean autonomousDefault(Context c) {
        return sp(c).getBoolean("autonomous_default", false);
    }

    static void setAutonomousDefault(Context c, boolean on) {
        sp(c).edit().putBoolean("autonomous_default", on).apply();
    }

    /** Every app the user set a mode for: package → "trust", "hard" or "smart". */
    static java.util.Map<String, String> appSafetyAll(Context c) {
        java.util.Map<String, String> out = new java.util.TreeMap<>();
        for (java.util.Map.Entry<String, ?> e : sp(c).getAll().entrySet()) {
            if (e.getKey().startsWith("app_safety_") && e.getValue() instanceof String) {
                out.put(e.getKey().substring("app_safety_".length()), (String) e.getValue());
            }
        }
        return out;
    }

    /**
     * Linux tools in new chats (was developer mode, for every chat): what a new chat starts with (each chat then has
     * its own, Sessions.Session.dev), and whether the user's own sessions outside Buddy's chats may install apps.
     */
    static boolean devMode(Context c) {
        return sp(c).getBoolean("dev", false);
    }

    static void setDevMode(Context c, boolean on) {
        sp(c).edit().putBoolean("dev", on).apply();
    }

    /** Whether New chat uses the default agent automatically or asks every time. */
    static boolean newChatDefaultAgent(Context c) {
        return sp(c).getBoolean("new_chat_default_agent", false);
    }

    static void setNewChatDefaultAgent(Context c, boolean on) {
        sp(c).edit().putBoolean("new_chat_default_agent", on).apply();
    }

    /** The user agreed to the accessibility disclosure (shown before Android's accessibility settings). */
    static boolean a11yConsent(Context c) {
        return sp(c).getBoolean("a11y_consent_v3", false);
    }

    static void setA11yConsent(Context c) {
        sp(c).edit().putBoolean("a11y_consent_v3", true).apply();
    }

    /** The version of Buddy whose start last cleaned up the Linux folders of chats Buddy no longer has (ChatHub). */
    static int prunedFor(Context c) {
        return sp(c).getInt("pruned_for", 0);
    }

    static void setPrunedFor(Context c, int v) {
        sp(c).edit().putInt("pruned_for", v).apply();
    }

    static int helperVersion(Context c) {
        return sp(c).getInt("helper_version", 1);
    }

    static void setHelperVersion(Context c, int v) {
        sp(c).edit().putInt("helper_version", v).apply();
    }

    /** Whether the floating bubble is shown. When off, it still appears for approval cards. */
    static boolean bubbleEnabled(Context c) {
        return sp(c).getBoolean("bubble", true);
    }

    static void setBubbleEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("bubble", on).apply();
    }

    /** The bubble keeps out of the way while one of Buddy's own screens is open (issue #73); cards still bring it up. */
    static boolean bubbleHideInApp(Context c) {
        return sp(c).getBoolean("bubble_hide_in_app", true);
    }

    static void setBubbleHideInApp(Context c, boolean on) {
        sp(c).edit().putBoolean("bubble_hide_in_app", on).apply();
    }

    /** The agent's thinking shows in full in a chat, instead of its first lines until a tap. */
    static boolean thinkingOpen(Context c) {
        return sp(c).getBoolean("thinking_open", false);
    }

    static void setThinkingOpen(Context c, boolean on) {
        sp(c).edit().putBoolean("thinking_open", on).apply();
    }

    /**
     * What a tap on the bubble does: "panel" (open the chat panel), "talk" (start the microphone when no task runs)
     * or "app" (open the chat in the app). Before this was a choice, a switch turned "talk" on.
     */
    static String tapAction(Context c) {
        String a = sp(c).getString("tap_action", null);
        return a != null ? a : sp(c).getBoolean("tap_to_talk", false) ? "talk" : "panel";
    }

    static void setTapAction(Context c, String action) {
        sp(c).edit().putString("tap_action", action).apply();
    }

    /** The chat panel: "full" (the screen, clear of the edge gestures) or "compact" (smaller, more room at the edges). */
    static String panelSize(Context c) {
        return sp(c).getString("panel_size", "full");
    }

    static void setPanelSize(Context c, String size) {
        sp(c).edit().putString("panel_size", size).apply();
    }

    /** The agent of the chat live voice starts from the hold menu or the power button; "" for the default agent. */
    static String liveAgent(Context c) {
        String a = sp(c).getString("live_agent", "");
        return Account.known(a) ? a : "";
    }

    static void setLiveAgent(Context c, String agent) {
        sp(c).edit().putString("live_agent", agent).apply();
    }

    /** That live voice continues the latest chat with its agent instead of starting a new one. */
    static boolean liveContinue(Context c) {
        return sp(c).getBoolean("live_continue", false);
    }

    static void setLiveContinue(Context c, boolean on) {
        sp(c).edit().putBoolean("live_continue", on).apply();
    }

    /** Buddy as the phone's assistant (long-press power): "talk" (one request, as Tap to talk) or "live" (live voice). */
    static String assistMode(Context c) {
        return sp(c).getString("assist_mode", "talk");
    }

    static void setAssistMode(Context c, String mode) {
        sp(c).edit().putString("assist_mode", mode).apply();
    }

    /** The assistant gesture does nothing while the phone is locked (issue #80: power held in a pocket or on standby). */
    static boolean assistUnlockedOnly(Context c) {
        return sp(c).getBoolean("assist_unlocked_only", false);
    }

    static void setAssistUnlockedOnly(Context c, boolean on) {
        sp(c).edit().putBoolean("assist_unlocked_only", on).apply();
    }

    /** Buddy's face on the bubble and in the chats: "buddy" (the drawn one) or "picture" (one the user picked). */
    static String face(Context c) {
        return sp(c).getString("face", "buddy");
    }

    static void setFace(Context c, String face) {
        sp(c).edit().putString("face", face).apply();
    }

    /** What the user calls the assistant, "" for Buddy. Cleaned on reading too: a backup is a file from outside. */
    static String assistantName(Context c) {
        return AssistantName.clean(sp(c).getString("assistant_name", ""));
    }

    static void setAssistantName(Context c, String name) {
        sp(c).edit().putString("assistant_name", AssistantName.clean(name)).apply();
    }

    /** What the assistant is called: the user's name for it, or Buddy. (The app is Buddy either way.) */
    static String assistant(Context c) {
        String name = assistantName(c);
        return name.isEmpty() ? "Buddy" : name;
    }

    /** That for a text on the screen: a name in a script of the other direction doesn't turn the sentence around it. */
    static String assistantShown(Context c) {
        return android.text.BidiFormatter.getInstance(Ui.locale(c)).unicodeWrap(assistant(c));
    }

    /** An animated picture on the bubble (issue #68): "loop" (the default), "once" each time the phone is unlocked, or "off". */
    static String faceAnim(Context c) {
        return sp(c).getString("face_anim", "loop");
    }

    static void setFaceAnim(Context c, String play) {
        sp(c).edit().putString("face_anim", play).apply();
    }

    /** Read replies aloud with text-to-speech. */
    static boolean speakReplies(Context c) {
        return sp(c).getBoolean("speak", false);
    }

    static void setSpeakReplies(Context c, boolean on) {
        sp(c).edit().putBoolean("speak", on).apply();
    }

    /** After a card is read aloud, listen for the answer ("approve", "deny", an option). Off unless switched on. */
    static boolean voiceCards(Context c) {
        return sp(c).getBoolean("voice_cards", false);
    }

    static void setVoiceCards(Context c, boolean on) {
        sp(c).edit().putBoolean("voice_cards", on).apply();
    }

    /** The tab of Add a connection that was open last ("": never opened, so the first one). */
    static String connectionTab(Context c) {
        return sp(c).getString("connection_tab", "");
    }

    static void setConnectionTab(Context c, String tab) {
        sp(c).edit().putString("connection_tab", tab).apply();
    }

    /**
     * The first-run guide's "Local model" choice: OpenCode with a model server of the user's own. The guide then asks
     * for the server too, and the server becomes what OpenCode's chats use by default.
     */
    static boolean localSetup(Context c) {
        return sp(c).getBoolean("local_setup", false);
    }

    static void setLocalSetup(Context c, boolean on) {
        sp(c).edit().putBoolean("local_setup", on).apply();
    }

    /**
     * A chat's notices have a Reply button (ReplyNotices). Off unless switched on: it works on a locked phone too, and
     * every app with notification access can press it.
     */
    static boolean noticeReply(Context c) {
        return sp(c).getBoolean("notice_reply", false);
    }

    static void setNoticeReply(Context c, boolean on) {
        sp(c).edit().putBoolean("notice_reply", on).apply();
    }

    /** Pause what's playing while a reply is read aloud, and start it again afterwards. Off unless switched on. */
    static boolean pauseMediaForSpeech(Context c) {
        return sp(c).getBoolean("speak_pause_media", false);
    }

    static void setPauseMediaForSpeech(Context c, boolean on) {
        sp(c).edit().putBoolean("speak_pause_media", on).apply();
    }

    /** Voice input ends after this pause in the words (ms); 0: the engine decides (#60); -1 (EndOfSpeech.OFF): none ends it. */
    static long voicePauseMs(Context c) {
        return sp(c).getLong("voice_pause_ms", 0);
    }

    static void setVoicePauseMs(Context c, long ms) {
        sp(c).edit().putLong("voice_pause_ms", ms).apply();
    }

    /** Voice input ends after this long at most (ms); 0: no limit (#60). */
    static long voiceMaxMs(Context c) {
        return sp(c).getLong("voice_max_ms", 0);
    }

    static void setVoiceMaxMs(Context c, long ms) {
        sp(c).edit().putLong("voice_max_ms", ms).apply();
    }

    /** Pause what's playing while Buddy listens for the user's voice, and start it again afterwards (#56). Off unless switched on. */
    static boolean pauseMediaForListening(Context c) {
        return sp(c).getBoolean("listen_pause_media", false);
    }

    static void setPauseMediaForListening(Context c, boolean on) {
        sp(c).edit().putBoolean("listen_pause_media", on).apply();
    }

    static boolean hadReply(Context c) {
        return sp(c).getBoolean("had_reply", false);
    }

    /** The "New: talk live with Codex" hint was shown (once, in a Codex chat; see CodexLive). */
    static boolean liveHintShown(Context c) {
        return sp(c).getBoolean("live_hint_shown", false);
    }

    static void setLiveHintShown(Context c) {
        sp(c).edit().putBoolean("live_hint_shown", true).apply();
    }

        static void setHadReply(Context c) {
        if (!hadReply(c)) sp(c).edit().putBoolean("had_reply", true).apply();
    }

    /** Appearance: "system", "light" or "dark". */
    static String themeMode(Context c) {
        return sp(c).getString("theme_mode", "system");
    }

    static void setThemeMode(Context c, String m) {
        sp(c).edit().putString("theme_mode", m).apply();
    }

    /** Accent colour (opaque ARGB). */
    static int accent(Context c) {
        if (android.os.Build.VERSION.SDK_INT >= 31 && accentFromWallpaper(c)) { // (the check here too: for lint)
            return c.getColor(android.R.color.system_accent1_500) | 0xFF000000;
        }
        return sp(c).getInt("accent", 0xFFD97757);
    }

    static void setAccent(Context c, int color) {
        sp(c).edit().putInt("accent", color | 0xFF000000).putBoolean("accent_wallpaper", false).apply();
    }

    /** The download server for Buddy's Linux (see Mirrors): "" is Alpine's and npm's own. */
    static String mirror(Context c) {
        return sp(c).getString("mirror", "");
    }

    static void setMirror(Context c, String id) {
        sp(c).edit().putString("mirror", id).apply();
    }

    /** The user's own download server (Mirrors.CUSTOM): its Alpine address, or (npm) its npm registry; "" if none. */
    static String mirrorCustom(Context c, boolean npm) {
        return sp(c).getString(npm ? "mirror_custom_npm" : "mirror_custom", "");
    }

    static void setMirrorCustom(Context c, String alpine, String npm) {
        sp(c).edit().putString("mirror_custom", alpine).putString("mirror_custom_npm", npm).apply();
    }

    /** The registry line Mirrors last wrote into Buddy's Linux (~/.npmrc), to take just that one out again. */
    static String mirrorNpm(Context c) {
        return sp(c).getString("mirror_npm", "");
    }

    static void setMirrorNpm(Context c, String line) {
        sp(c).edit().putString("mirror_npm", line).apply();
    }

    /** The DNS list Mirrors last wrote into Buddy's Linux, to know it as its own later. */
    static String mirrorDns(Context c) {
        return sp(c).getString("mirror_dns", "");
    }

    static void setMirrorDns(Context c, String list) {
        sp(c).edit().putString("mirror_dns", list).apply();
    }

    /** The accent is the phone's own, taken from the wallpaper (Android 12+), and changes with it. */
    static boolean accentFromWallpaper(Context c) {
        return android.os.Build.VERSION.SDK_INT >= 31 && sp(c).getBoolean("accent_wallpaper", false);
    }

    static void setAccentFromWallpaper(Context c) {
        sp(c).edit().putBoolean("accent_wallpaper", true).apply();
    }

    /** Surface style: "warm", "neutral" or "black" (black applies in dark mode only). */
    static String surface(Context c) {
        return sp(c).getString("surface", "warm");
    }

    static void setSurface(Context c, String s) {
        sp(c).edit().putString("surface", s).apply();
    }

    /** Agents that are signed in, as reported by the helper ("claude,codex", "none"), or null. */
    static String signedAgents(Context c) {
        return sp(c).getString("signed", null);
    }

    static void setSignedAgents(Context c, String s) {
        sp(c).edit().putString("signed", s).apply();
    }

    /** Claude Code's model list as it reports it itself, as JSON [[id, name, efforts], …]. */
    static String claudeModels(Context c) {
        return sp(c).getString("claude_models", "[]");
    }

    /** The model Claude Code's default is (an id), "" when it hasn't said. */
    static String claudeDefault(Context c) {
        return sp(c).getString("claude_default", "");
    }

    static void setClaudeModels(Context c, String json, String defaultId) {
        sp(c).edit().putString("claude_models", json).putString("claude_default", defaultId).apply();
    }

    /** Codex's model list from its cache in Buddy's Linux, as JSON [[slug, name, efforts], …]. */
    static String codexModels(Context c) {
        return sp(c).getString("codex_models", "[]");
    }

    static void setCodexModels(Context c, String json) {
        sp(c).edit().putString("codex_models", json).apply();
    }

    /** OpenCode's model list (`opencode models`), as JSON [[id, name], …]. */
    static String opencodeModels(Context c) {
        return sp(c).getString("opencode_models", "[]");
    }

    static void setOpencodeModels(Context c, String json) {
        sp(c).edit().putString("opencode_models", json).apply();
    }

    /** OpenCode is signed in to an OpenCode account (OpenCode Console), as its last list said (Account.consoleIn). */
    static boolean opencodeAccount(Context c) {
        return sp(c).getBoolean("opencode_account", false);
    }

    /** OpenCode has an OpenCode Go key, the user's own or Buddy's (Account.goIn). */
    static boolean opencodeGo(Context c) {
        return sp(c).getBoolean("opencode_go", false);
    }

    /** What OpenCode's last list said, for the screens that show it before the next check (this phone's own: Backup). */
    static void setOpencodeAccounts(Context c, boolean account, boolean go) {
        sp(c).edit().putBoolean("opencode_account", account).putBoolean("opencode_go", go).apply();
    }

    /**
     * OpenCode's last check showed it has no OpenCode account or Zen key (OpenCode 2's list answered without one;
     * 1.x's auth.json has no "opencode" key): every one of its own models it lists is free (Auto). False until shown, and after a check that shows nothing.
     */
    static boolean opencodeFreeOnly(Context c) {
        return sp(c).getBoolean("opencode_free_only", false);
    }

    static void setOpencodeFreeOnly(Context c, boolean on) {
        sp(c).edit().putBoolean("opencode_free_only", on).apply();
    }

    /** Antigravity's model list (`agy models`), as JSON [[id, name], …]. */
    static String agyModels(Context c) {
        return sp(c).getString("agy_models", "[]");
    }

    static void setAgyModels(Context c, String json) {
        sp(c).edit().putString("agy_models", json).apply();
    }

    /** Grok's model list (`grok models`), as JSON [[id, name], …]. */
    static String grokModels(Context c) {
        return sp(c).getString("grok_models", "[]");
    }

    static void setGrokModels(Context c, String json) {
        sp(c).edit().putString("grok_models", json).apply();
    }

    /** Copilot's model list (the ids `copilot help config` lists), as JSON [[id, name], …]. */
    /** The apps last picked for "Allowed without asking" (issue #151), the latest first: at most 5 package names. */
    static java.util.List<String> recentAllowed(Context c) {
        String s = sp(c).getString("recent_allowed", "");
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String p : s.split(",")) if (!p.isEmpty()) l.add(p);
        return l;
    }

    static void addRecentAllowed(Context c, String pkg) {
        java.util.List<String> l = recentAllowed(c);
        l.remove(pkg);
        l.add(0, pkg);
        while (l.size() > 5) l.remove(l.size() - 1);
        sp(c).edit().putString("recent_allowed", android.text.TextUtils.join(",", l)).apply();
    }

    static String copilotModels(Context c) {
        return sp(c).getString("copilot_models", "[]");
    }

    static void setCopilotModels(Context c, String json) {
        sp(c).edit().putString("copilot_models", json).apply();
    }

    /** Pi's model list (`pi --list-models`: the connected providers' models), as JSON [["provider/model", name], …]. */
    static String piModels(Context c) {
        return sp(c).getString("pi_models", "[]");
    }

    static void setPiModels(Context c, String json) {
        sp(c).edit().putString("pi_models", json).apply();
    }

    /** Mistral Vibe's model list (the ones it accepts with the key, named from its catalog), as JSON [[id, name,
     *  thinking levels], …]. */
    static String vibeModels(Context c) {
        return sp(c).getString("vibe_models", "[]");
    }

    static void setVibeModels(Context c, String json) {
        sp(c).edit().putString("vibe_models", json).apply();
    }

    /** Muse Code's model list (`muse exec --list-models`), as JSON [[id, id, effort levels], …]. */
    static String museModels(Context c) {
        return sp(c).getString("muse_models", "[]");
    }

    static void setMuseModels(Context c, String json) {
        sp(c).edit().putString("muse_models", json).apply();
    }

    /** Hermes's model list (those of the providers it's signed in to), as JSON [["provider/model", name], …]. */
    static String hermesModels(Context c) {
        return sp(c).getString("hermes_models", "[]");
    }

    static void setHermesModels(Context c, String json) {
        sp(c).edit().putString("hermes_models", json).apply();
    }

    /** First-run guide finished (or skipped). */
    static boolean onboarded(Context c) {
        return sp(c).getBoolean("onboarded", false);
    }

    static void setOnboarded(Context c, boolean on) {
        // a new install asks about each new app (see askNewApps); one set up before that existed keeps working as it did
        if (on && !onboarded(c) && !sp(c).contains("ask_new_apps")) setAskNewApps(c, true);
        sp(c).edit().putBoolean("onboarded", on).apply();
    }

    /** Numbering of onboard_step: 1 = Termux-era steps (1.x), 2 = since 2.0. */
    static int onboardVersion(Context c) {
        return sp(c).getInt("onboard_v", sp(c).contains("onboard_step") ? 1 : 2);
    }

    static void setOnboardVersion(Context c, int v) {
        sp(c).edit().putInt("onboard_v", v).apply();
    }

    static int onboardStep(Context c) {
        return sp(c).getInt("onboard_step", 0);
    }

    static void setOnboardStep(Context c, int step) {
        sp(c).edit().putInt("onboard_step", step).apply();
    }

    /** Which agents the user wants: "claude", "codex", "opencode", "agy", "grok", "copilot", "pi" or "both" (Claude Code and
     *  Codex). */
    static String agents(Context c) {
        return sp(c).getString("agents", "claude");
    }

    static void setAgents(Context c, String a) {
        sp(c).edit().putString("agents", a).apply();
    }

    /** Unused since Buddy has its own Linux (was: Termux setup watch). */
    static long setupWatchUntil(Context c) {
        return sp(c).getLong("watch_until", 0);
    }

    static void setSetupWatchUntil(Context c, long t) {
        sp(c).edit().putLong("watch_until", t).apply();
    }

    /** Last known state of an agent in Buddy's Linux: NEED_INSTALL, SIGNED_OUT or SIGNED_IN (null = never checked). */
    static String agentState(Context c, String agent) {
        return sp(c).getString("agent_" + agent, null);
    }

    static void setAgentState(Context c, String agent, String state) {
        sp(c).edit().putString("agent_" + agent, state).apply();
    }

    /**
     * Why an agent's last install failed, for Check Buddy: {the step's words, the error (InstallNote), its time}, or null.
     * In a file of its own, which Backup doesn't know: it is about this phone.
     */
    static String[] installFailure(Context c, String agent) {
        SharedPreferences p = c.getSharedPreferences("install_failures", Context.MODE_PRIVATE);
        String error = p.getString(agent + "_error", null);
        return error == null ? null : new String[]{p.getString(agent + "_step", ""), error, "" + p.getLong(agent + "_time", 0)};
    }

    /** error null: it went well since (or the agent was removed). */
    static void setInstallFailure(Context c, String agent, String step, String error) {
        SharedPreferences.Editor e = c.getSharedPreferences("install_failures", Context.MODE_PRIVATE).edit();
        if (error == null) e.remove(agent + "_step").remove(agent + "_error").remove(agent + "_time");
        else e.putString(agent + "_step", step).putString(agent + "_error", InstallNote.of(error))
                .putLong(agent + "_time", System.currentTimeMillis());
        e.apply();
    }

    /** Chats whose agent is working right now: one still here when Buddy starts again was cut off (see ChatHub). */
    static java.util.Set<String> busyChats(Context c) {
        return new java.util.HashSet<>(sp(c).getStringSet("busy_chats", new java.util.HashSet<>()));
    }

    static void setBusy(Context c, String chat, boolean busy) {
        java.util.Set<String> s = busyChats(c);
        if (busy ? s.add(chat) : s.remove(chat)) sp(c).edit().putStringSet("busy_chats", s).commit();
    }

    /** The services saved in Buddy (see Providers), as JSON, without their keys. */
    static String providers(Context c) {
        return sp(c).getString("providers", "[]");
    }

    static void setProviders(Context c, String json) {
        sp(c).edit().putString("providers", json).apply();
    }

    /** The user's own MCP servers (see McpServers), without their keys. */
    static String mcpServers(Context c) {
        return sp(c).getString("mcp_servers", "[]");
    }

    static void setMcpServers(Context c, String json) {
        sp(c).edit().putString("mcp_servers", json).apply();
    }

    /** What a chat on Default uses with this agent: "" (the agent's own default, on its plan) or "@service/model". */
    static String agentDefault(Context c, String agent) {
        return sp(c).getString("agent_default_" + agent, "");
    }

    static void setAgentDefault(Context c, String agent, String ref) {
        sp(c).edit().putString("agent_default_" + agent, ref).apply();
    }

    /** Earlier builds' model list for an agent's API key: only cleared now (see Providers.migrate). */
    static void setKeyModels(Context c, String agent, String json) {
        sp(c).edit().putString("key_models_" + agent, json).apply();
    }

    /** The base URL of another service an agent's API key is for ("": Anthropic's or OpenAI's API). */
    static String apiBase(Context c, String agent) {
        return sp(c).getString("api_base_" + agent, "");
    }

    static void setApiBase(Context c, String agent, String base) {
        sp(c).edit().putString("api_base_" + agent, base).apply();
    }

    /** The agent is signed in with its plan (not only an API key): plan-only features (voice…) need it. */
    static boolean agentPlan(Context c, String agent) {
        return sp(c).getBoolean("agent_plan_" + agent, true);
    }

    /** Claude Code is signed in with a setup token: its own models run chats, the plan-only features don't. */
    static boolean agentToken(Context c, String agent) {
        return sp(c).getBoolean("agent_token_" + agent, false);
    }

    static void setAgentToken(Context c, String agent, boolean token) {
        sp(c).edit().putBoolean("agent_token_" + agent, token).apply();
    }

    static void setAgentPlan(Context c, String agent, boolean plan) {
        sp(c).edit().putBoolean("agent_plan_" + agent, plan).apply();
    }

    /** Keep a Claude Code session with Remote Control running inside Buddy's Linux. */
    static boolean remoteSession(Context c) {
        return sp(c).getBoolean("remote_session", false);
    }

    static void setRemoteSession(Context c, boolean on) {
        sp(c).edit().putBoolean("remote_session", on).apply();
    }

    /** Its name in the Claude app. */
    static String remoteName(Context c) {
        return sp(c).getString("remote_name", "Buddy");
    }

    /** Keep a Codex session with remote control running inside Buddy's Linux, for the ChatGPT app (CodexRemote). */
    static boolean codexRemote(Context c) {
        return sp(c).getBoolean("codex_remote", false);
    }

    static void setCodexRemote(Context c, boolean on) {
        sp(c).edit().putBoolean("codex_remote", on).apply();
    }

    /** Keep an SSH server running in Buddy's Linux, for Termux (SshServer). */
    static boolean sshServer(Context c) {
        return sp(c).getBoolean("ssh_server", false);
    }

    static void setSshServer(Context c, boolean on) {
        sp(c).edit().putBoolean("ssh_server", on).apply();
    }

    /**
     * The background browser (Browser): off until the user turns it on. Turning it on downloads and runs a whole browser
     * (Chromium from Alpine).
     */
    static boolean browser(Context c) {
        return sp(c).getBoolean("browser", false);
    }

    static void setBrowser(Context c, boolean on) {
        sp(c).edit().putBoolean("browser", on).apply();
    }

    /** sms_list shows codes (one-time codes, PINs) in messages instead of hiding them (issue #39). */
    static boolean smsCodes(Context c) {
        return sp(c).getBoolean("sms_codes", false);
    }

    static void setSmsCodes(Context c, boolean on) {
        sp(c).edit().putBoolean("sms_codes", on).apply();
    }

    /** A tool's switch carried over to the tools that took its place (from, when it was set; once). */
    static void carryTool(Context c, String from, String... to) {
        SharedPreferences p = sp(c);
        if (!p.contains("tool_on:" + from)) return;
        boolean on = p.getBoolean("tool_on:" + from, true);
        SharedPreferences.Editor e = p.edit().remove("tool_on:" + from);
        for (String t : to) if (!p.contains("tool_on:" + t)) e.putBoolean("tool_on:" + t, on);
        e.apply();
    }

    /** Settings → Tools and connections → Tools: one phone tool on or off (see ToolSwitch). */
    static boolean toolOn(Context c, String tool, boolean byDefault) {
        return sp(c).getBoolean("tool_on:" + tool, byDefault);
    }

    static void setToolOn(Context c, String tool, boolean on) {
        sp(c).edit().putBoolean("tool_on:" + tool, on).apply();
    }

    /** Terminal text size in sp (pinch to zoom). */
    static float termFont(Context c) {
        return sp(c).getFloat("term_font", 13f);
    }

    static void setTermFont(Context c, float sp) {
        sp(c).edit().putFloat("term_font", sp).apply();
    }

    /** Keep the screen on while the Terminal is open. */
    static boolean termAwake(Context c) {
        return sp(c).getBoolean("term_awake", false);
    }

    static void setTermAwake(Context c, boolean on) {
        sp(c).edit().putBoolean("term_awake", on).apply();
    }

    /**
     * Voice input engine: "phone" (Android's recognizer), "parakeet" (Parakeet on this phone), "claude" (Claude Code's
     * dictation) or "chatgpt". Buddy Code has no Parakeet: one picked elsewhere (a restored backup) reads as the phone's.
     */
    static String voiceEngine(Context c) {
        if (!Edition.DOWNLOADED_NATIVE && "parakeet".equals(sp(c).getString("voice_engine", ""))) return "phone";
        return sp(c).getString("voice_engine", "phone");
    }

    static void setVoiceEngine(Context c, String e) {
        sp(c).edit().putString("voice_engine", e).apply();
    }

    /** The user's choice for an app: "trust" or "hard" (hard limit), or null for the default (see Guard.mode). */
    static String appSafety(Context c, String pkg) {
        return sp(c).getString("app_safety_" + pkg, null);
    }

    static void setAppSafety(Context c, String pkg, String mode) {
        sp(c).edit().putString("app_safety_" + pkg, mode).apply();
    }

    /** Guard lists as JSON: "allow", "ask", "seen". */
    static String guardList(Context c, String list) {
        return sp(c).getString("guard_" + list, "[]");
    }

    static void setGuardList(Context c, String list, String json) {
        sp(c).edit().putString("guard_" + list, json).apply();
    }

    /** The built-in risky words (Send, Pay, Delete… in several languages) count as "always ask". */
    static boolean guardBuiltin(Context c) {
        return sp(c).getBoolean("guard_builtin", true);
    }

    static void setGuardBuiltin(Context c, boolean on) {
        sp(c).edit().putBoolean("guard_builtin", on).apply();
    }

    /** The smart reviewer's harness: "same" (as the chat's agent), "claude" or "codex". */
    static String reviewer(Context c) {
        return sp(c).getString("reviewer", "same");
    }

    static void setReviewer(Context c, String r) {
        sp(c).edit().putString("reviewer", r).apply();
    }

    /** The model the reviewer uses on a harness (claude or codex); "" for the quick default (Haiku, or a small Codex model). */
    static String reviewerModel(Context c, String harness) {
        return sp(c).getString("reviewer_model_" + harness, "");
    }

    static void setReviewerModel(Context c, String harness, String model) {
        sp(c).edit().putString("reviewer_model_" + harness, model == null ? "" : model.trim()).apply();
    }

    /** The user has opened the bubble's hold menu once (no more hint in the status pill). */
    static boolean menuHinted(Context c) {
        return sp(c).getBoolean("menu_hinted", false);
    }

    static void setMenuHinted(Context c) {
        sp(c).edit().putBoolean("menu_hinted", true).apply();
    }

    /** How many times the hold menu peeked out / the "hold the bubble" tip was shown (each stops after 3). */
    static int peekCount(Context c) {
        return sp(c).getInt("menu_peeks", 0);
    }

    static void addPeek(Context c) {
        sp(c).edit().putInt("menu_peeks", peekCount(c) + 1).apply();
    }

    static int tipCount(Context c) {
        return sp(c).getInt("menu_tips", 0);
    }

    static void addTip(Context c) {
        sp(c).edit().putInt("menu_tips", tipCount(c) + 1).apply();
    }

    /** The ElevenLabs voice that reads replies: its id ("" = the account's first) and name. */
    static String elevenVoiceId(Context c) {
        return sp(c).getString("eleven_voice", "");
    }

    static String elevenVoiceName(Context c) {
        return sp(c).getString("eleven_voice_name", "");
    }

    static void setElevenVoice(Context c, String id, String name) {
        sp(c).edit().putString("eleven_voice", id).putString("eleven_voice_name", name).apply();
    }

    /**
     * Who reads replies aloud: "phone" (Android's voices), "chatgpt" (ChatGPT's voice through Codex), "elevenlabs"
     * (an ElevenLabs voice, from the user's ElevenLabs account: issue #98) or "server" (SpeechServer).
     */
    static String speechEngine(Context c) {
        return sp(c).getString("speech_engine", "phone");
    }

    static void setSpeechEngine(Context c, String e) {
        sp(c).edit().putString("speech_engine", e).apply();
    }

    /** The user's speech server, as SpeechServer writes it ("": none). Its key isn't here: that is in Secrets. */
    static String speechServer(Context c) {
        return sp(c).getString("speech_server", "");
    }

    static void setSpeechServer(Context c, String json) {
        sp(c).edit().putString("speech_server", json).apply();
    }

    /**
     * The phone's TTS engine Buddy speaks with ("": the phone's default, so a new default is followed). A package name
     * ("app.marmalade.tts") pins it for people whose phone default is changed by other apps.
     */
    static String ttsEngine(Context c) {
        return sp(c).getString("tts_engine", "");
    }

    static void setTtsEngine(Context c, String pkg) {
        sp(c).edit().putString("tts_engine", pkg == null ? "" : pkg).apply();
    }

    /** Which ChatGPT voice reads replies. */
    static String speechVoice(Context c) {
        return sp(c).getString("speech_voice", "juniper");
    }

    static void setSpeechVoice(Context c, String v) {
        sp(c).edit().putString("speech_voice", v).apply();
    }

    /** The user's voice languages, comma-separated BCP-47 tags (first = default). */
    static String voiceLangs(Context c) {
        String d = java.util.Locale.getDefault().stripExtensions().toLanguageTag(); // (not its units or calendar)
        return sp(c).getString("voice_langs", d);
    }

    static void setVoiceLangs(Context c, String csv) {
        sp(c).edit().putString("voice_langs", csv).apply();
    }

    /** The language to listen for next (one of voiceLangs). */
    static String voiceLang(Context c) {
        String all = voiceLangs(c);
        String cur = sp(c).getString("voice_lang", null);
        if (cur != null && ("," + all + ",").contains("," + cur + ",")) return cur;
        return all.split(",")[0];
    }

    static void setVoiceLang(Context c, String tag) {
        sp(c).edit().putString("voice_lang", tag).apply();
    }

    static void saveBubblePos(Context c, int x, int y) {
        sp(c).edit().putInt("bx", x).putInt("by", y).apply();
    }

    /** Notification rules as JSON (see Rules). */
    static String rules(Context c) {
        return sp(c).getString("rules", "[]");
    }

    static void setRules(Context c, String json) {
        sp(c).edit().putString("rules", json).apply();
    }

    /** The rules screen's main switch: off pauses every rule. */
    /**
     * Buddy keeps its own service up also while phone control is on. That one's service is enough on most phones; some
     * (Infinix, issue #248) freeze or close the app all the same once it isn't in front, and paired devices lose it.
     */
    static boolean staysUp(Context c) {
        return !Edition.ON_DEMAND_SERVICE && sp(c).getBoolean("stays_up", false);
    }

    static void setStaysUp(Context c, boolean on) {
        sp(c).edit().putBoolean("stays_up", on).apply();
    }

    static boolean rulesOn(Context c) {
        return sp(c).getBoolean("rules_on", true);
    }

    static void setRulesOn(Context c, boolean on) {
        sp(c).edit().putBoolean("rules_on", on).apply();
    }

    /**
     * The user agreed to what notification access is for (Google Play's prominent disclosure: RulesActivity.openAccess).
     * A new key when that text says something new, so everyone reads it once: "notice_consent" was for a text that left
     * out what agents read and what's playing.
     */
    static boolean noticeConsent(Context c) {
        return sp(c).getBoolean("notice_consent_v2", false);
    }

    static void setNoticeConsent(Context c) {
        sp(c).edit().putBoolean("notice_consent_v2", true).apply();
    }

    /** What the rules did lately, as JSON (see Triggers.log). */
    static String rulesLog(Context c) {
        return sp(c).getString("rules_log", "[]");
    }

    static void setRulesLog(Context c, String json) {
        sp(c).edit().putString("rules_log", json).apply();
    }

    /** Whom the rules with a From know, as JSON {key: the chat it was in} (see RulePeople). */
    static String ruleKnown(Context c) {
        return sp(c).getString("rule_known", "{}");
    }

    static void setRuleKnown(Context c, String json) {
        sp(c).edit().putString("rule_known", json).apply();
    }

    /** The chat each rule conversation continues in, as JSON {key: chat id}. */
    static String ruleChats(Context c) {
        return sp(c).getString("rule_chats", "{}");
    }

    static void setRuleChats(Context c, String json) {
        sp(c).edit().putString("rule_chats", json).apply();
    }

    /** The rules' replies waiting for the user's OK, as JSON (see Waiting). */
    static String waiting(Context c) {
        return sp(c).getString("waiting", "[]");
    }

    static void setWaiting(Context c, String json) {
        sp(c).edit().putString("waiting", json).apply();
    }
}
