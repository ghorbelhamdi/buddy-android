package app.buddy.assistant;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Which of Buddy's settings (Prefs) a restore takes from a backup, and as what. A backup is a file from outside: only a
 * setting listed here is taken, with the type Prefs reads it as (Android stops an app that reads another one). A new
 * setting goes on one of the lists: tools/backup-keys-test.sh fails until it is. Plain Java.
 */
final class BackupKeys {
    private BackupKeys() {
    }

    /**
     * Settings that never leave this phone in a backup and are never taken from one: the tokens that open Buddy's
     * phone tools and its background helper (anyone holding the file would hold them), and what belongs to this
     * phone's own set-up (its pairing, its services).
     */
    private static final Set<String> OWN = new HashSet<>(Arrays.asList(
            "token", "bg_token", "bg_key", "bg_paired", "bg_adb_port", "providers", "tailnet_devices",
            "speech_server", // (where replies go to be read aloud: a backup file can't send them to someone else)
            // (what this phone did after its last restart, and whether its accessibility service is on)
            "bg_restart_boot", "bg_restart_tries", "a11y_wanted", "a11y_off_outside", "phone_control_off", "a11y_consent_v3", "a11y_restored_at",
            "bg_why", "bg_why_at", "bg_why_pair", // (why this phone's background mode didn't start)
            "stays_up", // (this phone closes Buddy in the background)
            "bg_wireless_ours", // (who switched this phone's Wireless debugging on)
            "bg_shared_power", // (how this phone's hidden screens are powered)
            "bg_mute_repaired", // (this phone's apps an older Buddy left silent have been mended, see HiddenMute)
            "aside_now", "aside_owed", "aside_last", "aside_off_too", // (Buddy off for an app the user has open on this phone, see Aside)
            "linux_part", // (a file half copied on this phone, which Buddy removes: LinuxFiles)
            // what this phone's OpenCode is signed in to, and the models that brings (its sign-ins stay this phone's)
            "opencode_account", "opencode_go", "opencode_models", "opencode_free_only",
            // the user's yes to what notification access is for: said on this phone, for this phone (RulesActivity)
            "notice_consent", "notice_consent_v2",
            // which app on this phone lends its screen (Buddy Code's McpLink): the user's yes is that app's, for this phone
            "tool_provider", "tool_provider_cert", "tool_provider_label",
            "mcp_servers", // (their commands and addresses can hold keys)
            // incognito chats' leftovers still being removed (their ids and folder names: PrivateLeft)
            "private_left"));

    /**
     * Settings a backup can't loosen: on restore this phone's own values stay. A backup is a file from outside, and
     * one made to harm (or just made on a phone set up differently) shouldn't switch on phone commands, Linux tools
     * or Trust for everything, add an MCP server or a "never ask" button.
     */
    private static final Set<String> SAFETY = new HashSet<>(Arrays.asList(
            "bg_shell", "bg_shell_ask", "agents_tap_buddy", "dev", "autonomous_default", "guard_builtin", "guard_allow",
            "ssh_server", "remote_session", "codex_remote", "ask_new_apps", "tailnet_tools", "outside_background",
            "outside_screen", // (the phone's screen for sessions outside Buddy)
            "terminal_tools", // (Buddy Code: Buddy reachable for the user's own terminals)
            "notice_reply", // (what other apps with notification access can write to Buddy)
            "sms_codes", // (whether sms_list shows codes in messages)
            "bg_fixed", // (the phone's debugging on a port other devices on the network can reach)
            "bg_restart", // (Buddy switching Wireless debugging on by itself after a restart)
            "aside_debug", // (USB debugging switched off and on again by Buddy)
            "bg_install")); // (installing apps without Android's dialog)

    /** Switches of which the stricter counts, with the value that is: a backup's other one isn't taken. */
    private static final Map<String, Boolean> STRICT = new HashMap<>();

    static {
        STRICT.put("voice_cards", false); // (a card answered by voice)
        STRICT.put("web_screens", false); // (paired devices see the screens)
        STRICT.put("assist_unlocked_only", true); // (the assist gesture on the lock screen)
        STRICT.put("debug_lock", false); // (Buddy switching Wireless debugging on again)
    }

    /** Taken from a backup, by the type each is saved as. */
    private static final Map<String, Class<?>> TAKEN = new HashMap<>();

    static {
        taken(Boolean.class, "accent_wallpaper", "assist_unlocked_only", "bg_default", "bg_mute", "browser", "bubble",
                "bubble_hide_in_app", "bubble_ring", "debug_lock", "files_hidden", "had_reply", "listen_pause_media", "live_continue",
                "live_hint_shown", "local_setup", "menu_hinted", "new_chat_default_agent", "onboarded",
                "phone_control_off_listed", "routines_hidden", "rules_on", "speak", "speak_pause_media",
                "tap_to_talk", // (from before tap_action)
                "term_awake", "thinking_open", "thumb_mini", "update_notices", "voice_cards", "web_screens");
        taken(Integer.class, "accent", "aside_closed", "aside_dark", "aside_left", "bx", "by", "helper_version", "menu_peeks", "menu_tips", "onboard_step", "onboard_v",
                "pruned_for");
        taken(Long.class, "helper_at", "left_chat_at", "update_checked_at", "voice_max_ms", "voice_pause_ms", "watch_until");
        taken(Float.class, "term_font", "thumb_scale", "thumb_x", "thumb_y");
        taken(Set.class, "aside_apps", "busy_chats");
        taken(String.class, "agents", "agy_models", "assist_mode", "backend", "claude_default", "claude_models",
                "codex_models", "connection_tab", "copilot_models", "eleven_voice", "eleven_voice_name", "face", "face_anim", "face_style",
                "grok_models", "guard_ask", "guard_seen", "helper", "hermes_models", "left_chat", "live_agent",
                "muse_models", "panel_size", "pi_models", "recent_allowed", "remote_name", "rule_chats", "rule_known", "rules",
                "rules_log", "signed", "speech_engine", "speech_voice", "surface", "tap_action", "theme_mode", "tts_engine",
                "update_notified", "vibe_models", "voice_engine", "voice_lang", "voice_langs", "waiting");
    }

    private static void taken(Class<?> type, String... keys) {
        for (String k : keys) TAKEN.put(k, type);
    }

    /** This phone's own: neither in a backup nor taken from one. */
    static boolean own(String k) {
        return OWN.contains(k) || k.startsWith("agent_default_");
    }

    /** Never taken from a backup: this phone's own value stays (or none). */
    static boolean stays(String k) {
        return own(k) || SAFETY.contains(k)
                // where Buddy's Linux downloads from, where an agent's requests go, and who reviews its steps
                || k.startsWith("mirror") || k.startsWith("api_base_") || k.startsWith("reviewer")
                // which phone tools agents get (Settings → Tools and connections → Tools)
                || k.startsWith("tool_on:");
    }

    /** The type of a setting that is taken; null: one Buddy doesn't know, or that stays. */
    static Class<?> type(String k) {
        if (stays(k)) return null;
        if (TAKEN.containsKey(k)) return TAKEN.get(k);
        if (k.startsWith("agent_plan_") || k.startsWith("agent_token_")) return Boolean.class; // (each with an agent's name)
        if (k.startsWith("agent_") || k.startsWith("key_models_")) return String.class;
        return k.startsWith("app_safety_") ? String.class : null; // (with an app's package name)
    }

    /** The backup's settings that a restore may take: the ones listed, each with its type. */
    static Map<String, Object> known(Map<String, Object> backup) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : backup.entrySet()) {
            Class<?> t = type(e.getKey());
            if (t != null && t.isInstance(e.getValue())) out.put(e.getKey(), e.getValue());
        }
        return out;
    }

    /** One of the switches of which the stricter counts, with the backup's value the other one: this phone's stays. */
    static boolean looser(String k, Object value) {
        return STRICT.containsKey(k) && !STRICT.get(k).equals(value);
    }
}
