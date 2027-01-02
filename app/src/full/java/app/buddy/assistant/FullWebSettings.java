package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What the web page has only in the full Buddy: the rows of its settings (FullFeatures.webSections) on phone control,
 * the bubble, background mode, commands on the phone, routines and Buddy's own updates, and the list of routines, to
 * run or delete. WebSettings asks for each at its place and lends its rows, so a page reads as one, and a change goes
 * through the same checks and the same card on the phone as any other.
 */
final class FullWebSettings {
    /**
     * The words the page shows only in the full Buddy, by their names (FullFeatures.webLabels): background mode, a
     * chat's hidden screen, phone control and the bubble, the accessibility step of the guide, and routines.
     */
    static final int[] LABELS = {
            R.string.background_mute, R.string.background_mute_info, R.string.background_ready,
            R.string.background_shell_info, R.string.background_shell_switch, R.string.background_title,
            R.string.chat_background, R.string.chat_background_short, R.string.phone_control, R.string.phone_control_info,
            R.string.routines_delete_text, R.string.routines_delete_title, R.string.routines_none, R.string.routines_run,
            R.string.routines_title, R.string.settings_bubble, R.string.settings_bubble_sub,
            R.string.setup_bubble_hide_in_app, R.string.setup_bubble_hide_in_app_info, R.string.setup_chat_bubble,
            R.string.setup_chat_bubble_info, R.string.setup_step_name_a11y,
    };

    /** Adds what goes to one place of a page. chat: the chat its options are for, else null. */
    static void rows(WebSettings p, String place, Sessions.Session chat) throws Exception {
        switch (place) {
            case "guide":
                guide(p);
                break;
            case "bubble":
                bubble(p);
                break;
            case "assist":
                assistMode(p);
                break;
            case "voice":
                liveVoice(p);
                break;
            case "voice cards":
                p.toggle("cards", R.string.setup_voice_cards, R.string.setup_voice_cards_info, Prefs.voiceCards(p.c),
                        on -> Prefs.setVoiceCards(p.c, on), "true");
                break;
            case "new apps":
                p.toggle("new", p.t(R.string.setup_ask_new_apps), p.t(R.string.setup_ask_new_apps_info, p.t(R.string.perms_title)),
                        Prefs.askNewApps(p.c), on -> Prefs.setAskNewApps(p.c, on), "false");
                break;
            case "agents tap":
                p.heading(R.string.safety_testing);
                p.toggle("tap", R.string.setup_agents_tap, R.string.setup_agents_tap_info, Prefs.agentsTapBuddy(p.c),
                        on -> Prefs.setAgentsTapBuddy(p.c, on), "true");
                break;
            case "background":
                background(p);
                break;
            case "routines":
                p.link(R.string.routines_title, R.string.routines_row, "plans");
                p.toggle("hidden", R.string.routines_hidden, R.string.routines_hidden_info, Prefs.routinesHidden(p.c),
                        on -> Prefs.setRoutinesHidden(p.c, on), "true");
                break;
            case "permissions":
                p.phone(SetupState.name(p.c, SetupState.A11Y), p.state(SetupState.granted(p.c, SetupState.A11Y)));
                break;
            case "screens":
                p.toggle("screens", R.string.web_screens_switch, R.string.web_screens_info, Prefs.webScreens(p.c),
                        enabled -> Prefs.setWebScreens(p.c, enabled), "true");
                break;
            case "outside":
                p.toggle("outside", R.string.setup_outside_background, R.string.setup_outside_background_info,
                        Prefs.outsideBackground(p.c), enabled -> Prefs.setOutsideBackground(p.c, enabled), "true");
                break;
            case "phone commands":
                phoneCommands(p, chat);
                break;
            case "face":
                faceAnimation(p);
                break;
            case "update rows":
                updateRows(p);
                break;
            case "updates":
                updates(p);
                break;
            case "check phone control":
                if (Prefs.accessWanted(p.c)) p.result(R.string.check_a11y, BuddyCore.get().screen() != null || Aside.away(), p.t(R.string.check_a11y_bad));
                else if (Prefs.offOutside(p.c)) p.result(R.string.check_a11y, false, p.t(R.string.phone_control_off_outside));
                break;
            case "check background":
                if (Hidden.setUp(p.c)) p.row(p.t(R.string.background_title), p.t(Hidden.alive(p.c) ? R.string.background_ready
                        : R.string.background_paired)).put("page", "background");
                break;
            default: // a place nothing was written for, rather than rows that are quietly missing
                throw new IllegalArgumentException(place);
        }
    }

    /** The setup steps' first: the accessibility service phone control works through. */
    private static void guide(WebSettings p) throws Exception {
        if (!Prefs.accessWanted(p.c)) return;
        String title = SetupState.step(0);
        if (SetupState.accessibilityEnabled(p.c)) p.row(title, p.t(R.string.signin_done));
        else p.phone(title, p.t(R.string.setup_step_a11y_body));
    }

    /** Phone control, and the bubble itself: what a tap on it does, the panel's size. */
    private static void bubble(WebSettings p) throws Exception {
        final Context c = p.c;
        p.toggle("phoneControl", R.string.phone_control, R.string.phone_control_info, Prefs.accessWanted(c),
                on -> PhoneControl.set(c.getApplicationContext(), on), "true");
        p.refreshing = PhoneControl.pending();
        if (p.refreshing) p.phone(p.t(R.string.phone_control), p.t(R.string.web_on_phone));
        p.toggle("show", R.string.setup_chat_bubble, R.string.setup_chat_bubble_info, Prefs.bubbleEnabled(c), on -> {
            Prefs.setBubbleEnabled(c, on);
            if (on) HiddenNotice.cancel(c);
            ScreenLayer screen = BuddyCore.get().screen();
            if (screen != null) screen.uiSettingsChanged();
        });
        p.toggle("hide", R.string.setup_bubble_hide_in_app, R.string.setup_bubble_hide_in_app_info, Prefs.bubbleHideInApp(c), on -> {
            Prefs.setBubbleHideInApp(c, on);
            ScreenLayer screen = BuddyCore.get().screen();
            if (screen != null) screen.uiSettingsChanged();
        });
        p.choice("tap", p.t(R.string.setup_tap_action), "", Prefs.tapAction(c),
                new String[][]{{"panel", p.t(R.string.setup_tap_panel)}, {"talk", p.t(R.string.setup_tap_talk)}, {"app", p.t(R.string.setup_tap_app)}},
                v -> Prefs.setTapAction(c, v));
        p.choice("size", p.t(R.string.setup_panel_size), p.t(R.string.setup_panel_size_info), Prefs.panelSize(c),
                new String[][]{{"full", p.t(R.string.setup_panel_full)}, {"compact", p.t(R.string.setup_panel_compact)}},
                v -> Prefs.setPanelSize(c, v));
    }

    /** What long-pressing power starts: Talk (the bubble listens) or live voice (the bubble's call). */
    private static void assistMode(WebSettings p) throws Exception {
        p.choice("assist", p.t(R.string.setup_assist_opens), p.t(R.string.setup_assist_info), Prefs.assistMode(p.c),
                new String[][]{{"talk", p.t(R.string.bubble_talk)}, {"live", p.t(R.string.live_option)}}, v -> Prefs.setAssistMode(p.c, v));
    }

    private static void liveVoice(WebSettings p) throws Exception {
        final Context c = p.c;
        ArrayList<String[]> live = new ArrayList<>();
        p.heading(R.string.live_option);
        live.add(new String[]{"", p.t(R.string.setup_live_agent_default)});
        for (String[] a : p.ready()) if (Arrays.asList("claude","codex","opencode","agy","grok","copilot","pi").contains(a[0])) live.add(a);
        p.choice("live", p.t(R.string.setup_live_agent), p.t(R.string.setup_live_agent_info, Account.nameOf(Prefs.backend(c))),
                Prefs.liveAgent(c), live.toArray(new String[0][]), v -> Prefs.setLiveAgent(c, v));
        p.toggle("continue", R.string.setup_live_continue, R.string.setup_live_continue_info, Prefs.liveContinue(c), on -> Prefs.setLiveContinue(c, on));
    }

    /** Background mode and its helper, commands on the phone, and installs without Android's dialog. */
    private static void background(WebSettings p) throws Exception {
        final Context c = p.c;
        boolean paired = Hidden.setUp(c);
        if (paired) p.row(p.t(R.string.background_title), p.state(Hidden.alive(c)));
        if (!paired && Linux.installed(c)) {
            p.action("setup", p.t(R.string.background_title), p.t(R.string.background_how) + "\n" + p.t(R.string.background_first) + "\n"
                    + p.t(R.string.web_on_phone), R.string.background_setup, v -> {
                        if (!Hidden.beginSetup()) throw new IllegalStateException();
                    }, true);
        } else if (paired) {
            p.row(p.t(R.string.background_title), p.t(R.string.background_paired) + "\n" + p.t(R.string.background_ready_info));
            p.action("start", p.t(R.string.background_title), p.t(R.string.background_ready_info), R.string.background_start_now,
                    v -> new Thread(() -> Hidden.start(c, true)).start(), true);
            p.action("remove", p.t(R.string.background_title), p.t(R.string.background_remove_text),
                    R.string.background_remove, v -> Hidden.remove(c), false);
        } else p.phone(p.t(R.string.background_title), p.t(R.string.background_needs_linux));
        p.heading(R.string.ui_nav_chats);
        p.toggle("default", R.string.background_default, R.string.background_default_info, Prefs.backgroundDefault(c),
                on -> Prefs.setBackgroundDefault(c, on), "true");
        p.toggle("mute", R.string.background_mute, R.string.background_mute_info, Prefs.muteHidden(c), on -> {
            Prefs.setMuteHidden(c, on);
            Hidden.muteCheck(c);
        });
        p.heading(R.string.background_keep);
        p.toggle("restart", R.string.background_restart, Hidden.canSwitchWireless(c) ? R.string.background_restart_info
                : R.string.background_restart_cant, Prefs.backgroundRestart(c), on -> Hidden.setRestart(c, on), "true");
        p.toggle("lock", R.string.debug_lock, R.string.debug_lock_info, Prefs.debugLock(c), on -> {
            Prefs.setDebugLock(c, on);
            Hidden.debugLockChanged();
        }, "true");
        p.toggle("fixed", R.string.background_fixed, R.string.background_fixed_info, Prefs.backgroundFixed(c),
                on -> Hidden.setFixedPort(c, on), "true");
        p.heading(R.string.background_shell);
        p.toggle("shell", R.string.background_shell_switch, R.string.background_shell_info, Prefs.phoneShell(c),
                on -> Prefs.setPhoneShell(c, on), "true");
        if (Prefs.phoneShell(c)) p.toggle("ask", R.string.background_shell_ask, R.string.background_shell_ask_info,
                Prefs.phoneShellAsk(c), on -> Prefs.setPhoneShellAsk(c, on), "false");
        p.toggle("install", R.string.background_install, R.string.background_install_info, Prefs.quietInstall(c),
                on -> Prefs.setQuietInstall(c, on), "true");
    }

    /** Whether this chat's commands on the phone ask first, where it can run them at all (issue #101). */
    private static void phoneCommands(WebSettings p, Sessions.Session s) throws Exception {
        final Context c = p.c;
        if (s.dev && Prefs.phoneShell(c) && Hidden.setUp(c)) {
            boolean ask = "ask".equals(s.shellAsk) || !"never".equals(s.shellAsk) && Prefs.phoneShellAsk(c);
            p.toggle("shell", R.string.background_shell_ask, R.string.chat_shell_ask_short, ask,
                    on -> ChatHub.get(c).setShellAsk(s, on), "false");
        }
    }

    /** How Buddy moves on the bubble: its own face, a picture, an animated one (issue #68). */
    private static void faceAnimation(WebSettings p) throws Exception {
        final Context c = p.c;
        p.choice("animation", p.t(R.string.setup_face_anim),
                p.t(R.string.setup_face_anim_note), Prefs.faceAnim(c), new String[][]{{"loop", p.t(R.string.setup_face_anim_loop)},
                        {"once", p.t(R.string.setup_face_anim_once)}, {"off", p.t(R.string.setup_face_anim_off)}}, v -> {
                    Prefs.setFaceAnim(c, v);
                    faceChanged();
                });
        if (!"off".equals(Prefs.faceAnim(c)) && !(Face.picture(c) != null && Face.animated(c))) p.choice("style", p.t(R.string.setup_face_style),
                "loop".equals(Prefs.faceAnim(c)) ? p.t(R.string.setup_face_style_note) : "", Prefs.faceStyle(c), new String[][]{{"plain", p.t(R.string.setup_face_style_plain)},
                        {"holo", p.t(R.string.setup_face_style_holo)}}, v -> {
                    Prefs.setFaceStyle(c, v);
                    faceChanged();
                });
        p.toggle("ring", R.string.setup_bubble_ring, R.string.setup_bubble_ring_info, Prefs.bubbleRing(c), on -> {
            Prefs.setBubbleRing(c, on);
            faceChanged();
        });
    }

    private static void faceChanged() {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen != null) screen.faceChanged();
    }

    /** About's rows: update notices, and the way to the page that looks for an update. */
    private static void updateRows(WebSettings p) throws Exception {
        Sideload updates = Sideload.get();
        if (!Flavor.FDROID && updates != null) { // (F-Droid updates its build itself)
            p.toggle("updates", R.string.setup_update_notices, R.string.setup_update_notices_info, Prefs.updateNotices(p.c),
                    on -> updates.setNotices(p.c, on));
            p.row(p.t(R.string.setup_check_updates), p.t(R.string.setup_check_updates_info, BuildInfo.VERSION)).put("page", "updates");
        }
    }

    private static void updates(WebSettings p) throws Exception {
        Sideload updates = Sideload.get();
        if (Flavor.FDROID || updates == null) return;
        try {
            String[] newer = updates.newer();
            if (newer != null) p.phone(p.t(R.string.update_available_title, newer[0]), newer[1]);
            else p.row(p.t(R.string.update_up_to_date, BuildInfo.VERSION), "");
        } catch (Exception e) {
            p.row(p.t(R.string.setup_check_updates), p.t(R.string.update_check_failed));
        }
    }

    // ------------------------------------------------------------------ routines

    /** The saved routines, for the page's list: what each does and which blanks it asks to fill in. */
    static JSONArray routines(Context c) throws JSONException {
        JSONArray rs = new JSONArray();
        for (JSONObject r : Routines.all(c)) {
            JSONArray steps = r.optJSONArray("steps");
            List<String> blanks = steps == null ? new ArrayList<>() : Routines.blanks(steps);
            rs.put(new JSONObject().put("name", r.optString("name")).put("about", r.optString("about"))
                    .put("summary", RoutinesActivity.summary(c, r, blanks)).put("detail", RoutinesActivity.stepsText(c, r, true))
                    .put("steps", steps == null ? 0 : steps.length()).put("blanks", new JSONArray(blanks))
                    .put("running", r.optString("name").equals(Routines.RUNNING.get())));
        }
        return rs;
    }

    /** The page runs a routine, or deletes it: null, or why not. */
    static String routine(Context c, JSONObject in) {
        if (!"delete".equals(in.optString("op"))) return runRoutine(c, in);
        Routines.delete(c, in.optString("name"));
        return null;
    }

    /** A routine runs on the phone as from the Routines screen (its cards and checks as always); how it went is a notification there. */
    private static String runRoutine(Context c, JSONObject in) {
        String name = in.optString("name");
        if (Routines.find(c, name) == null) return "that routine isn’t there any more";
        if (BuddyCore.get().screen() == null) return ToolSwitch.screenOff(c, "routine");
        if (!Routines.RUNNING.compareAndSet(null, name)) return "“" + Routines.RUNNING.get() + "” is running: one routine at a time";
        Context app = c.getApplicationContext();
        JSONObject values = in.optJSONObject("values");
        new Thread(() -> {
            String result;
            try {
                result = BuddyCore.get().tools.runFromPage(name, values, Hidden.setUp(app) && Prefs.routinesHidden(app));
            } finally {
                Routines.RUNNING.set(null);
            }
            RoutinesActivity.done(app, name, result);
            Routines.Listeners.changed();
        }, "routine-web").start();
        return null;
    }

    private FullWebSettings() {
    }
}
