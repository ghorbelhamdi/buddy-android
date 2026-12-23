package app.buddy.assistant;

import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * What Settings has only in the full Buddy (FullFeatures.settingsRows): phone control, the bubble, the voice settings
 * that need the bubble, background mode, routines and Buddy's own updates. SetupActivity asks for each at its place and
 * lends its cards, rows and gaps, so a page reads as one.
 */
final class FullSettings {
    /** Draws what goes to one place. into: the card its rows go to; a card of its own goes to the end of the page. */
    static void rows(SetupActivity a, String place, LinearLayout into) {
        switch (place) {
            case "phone control":
                phoneControl(a);
                break;
            case "bubble page":
                bubbleSection(a);
                break;
            case "assist":
                assistMode(a, into);
                break;
            case "voice":
                liveVoice(a, into);
                break;
            case "voice cards":
                voiceCards(a, into);
                break;
            case "new apps":
                askNewApps(a, into);
                break;
            case "agents tap":
                agentsTap(a, into);
                break;
            case "background":
                backgroundMode(a, into);
                break;
            case "routines":
                routines(a, into);
                break;
            case "outside":
                outsideBackground(a, into);
                break;
            case "face":
                faceAnimation(a, into);
                break;
            case "updates":
                updates(a, into);
                break;
            default: // a place nothing was written for, rather than rows that are quietly missing
                throw new IllegalArgumentException(place);
        }
    }

    /** The setup card's first step: the accessibility service phone control works through. */
    static SetupActivity.Step accessStep(SetupActivity a) {
        boolean a11y = Prefs.accessWanted(a) && SetupState.accessibilityEnabled(a);
        String a11yText = a.getString(R.string.setup_step_a11y_body);
        if (!a11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            a11yText += "\n\n" + a.getString(R.string.setup_step_a11y_restricted);
        }
        return a.step(a.getString(R.string.setup_step_a11y_title), a11yText, a11y,
                a11y ? null : a.getString(R.string.setup_open_settings), v -> FullUi.openAccessibilitySettings(a, null),
                a11y || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ? null : a.getString(R.string.setup_app_info),
                v -> FullUi.openAppInfo(a));
    }

    /** The Settings menu's first card: phone control. */
    private static void phoneControl(SetupActivity a) {
        LinearLayout control = a.card();
        control.addView(protect(switchRow(a, a.getString(R.string.phone_control), a.getString(R.string.phone_control_info),
                Prefs.accessWanted(a), on -> PhoneControl.set(a, on))), full());
        a.addCard(control);
    }

    /** Bubble and chat: the bubble itself, what a tap on it does, the panel's size. */
    private static void bubbleSection(SetupActivity a) {
        LinearLayout ex = a.card();
        ex.addView(switchRow(a, a.getString(R.string.setup_chat_bubble), a.getString(R.string.setup_chat_bubble_info),
                Prefs.bubbleEnabled(a), on -> {
            Prefs.setBubbleEnabled(a, on);
            if (on) HiddenNotice.cancel(a);
            ScreenLayer screen = BuddyCore.get().screen();
            if (screen != null) screen.uiSettingsChanged();
        }), full());
        ex.addView(a.divider(), a.lineParams());
        // not over Buddy's own screens (issue #73); this screen is one of them, so the change shows at once
        ex.addView(switchRow(a, a.getString(R.string.setup_bubble_hide_in_app), a.getString(R.string.setup_bubble_hide_in_app_info),
                Prefs.bubbleHideInApp(a), on -> {
            Prefs.setBubbleHideInApp(a, on);
            ScreenLayer screen = BuddyCore.get().screen();
            if (screen != null) screen.uiSettingsChanged();
        }), full());
        ex.addView(a.divider(), a.lineParams());
        // what a tap on the bubble does, and how big the chat panel is (issue #3)
        LinearLayout tap = column(a);
        tap.setPaddingRelative(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        tap.addView(title(a, a.getString(R.string.setup_tap_action), 15));
        String action = Prefs.tapAction(a);
        tap.addView(segmented(a, new String[][]{{"panel", a.getString(R.string.setup_tap_panel)},
                {"talk", a.getString(R.string.setup_tap_talk)}, {"app", a.getString(R.string.setup_tap_app)}}, action, false, v -> {
            Prefs.setTapAction(a, v);
            a.render();
        }), a.topGap(10));
        tap.addView(text(a, a.getString("talk".equals(action) ? R.string.setup_tap_to_talk_info : "app".equals(action)
                ? R.string.setup_tap_app_info : R.string.setup_tap_panel_info), 13, MUTED), a.topGap(8));
        tap.addView(title(a, a.getString(R.string.setup_panel_size), 15), a.topGap(18));
        tap.addView(segmented(a, new String[][]{{"full", a.getString(R.string.setup_panel_full)},
                {"compact", a.getString(R.string.setup_panel_compact)}}, Prefs.panelSize(a), false, v -> {
            Prefs.setPanelSize(a, v);
            a.render();
        }), a.topGap(10));
        tap.addView(text(a, a.getString(R.string.setup_panel_size_info), 13, MUTED), a.topGap(8));
        ex.addView(tap, full());
        a.addCard(ex);
    }

    /** What long-pressing power starts: Talk (the bubble listens) or live voice (the bubble's call). */
    private static void assistMode(SetupActivity a, LinearLayout vc) {
        vc.addView(segmented(a, new String[][]{{"talk", a.getString(R.string.bubble_talk)},
                {"live", a.getString(R.string.live_option)}}, Prefs.assistMode(a), false, v -> {
            Prefs.setAssistMode(a, v);
            a.render();
        }), a.topGap(10));
    }

    private static void liveVoice(SetupActivity a, LinearLayout vc) {
        // the agent of the new chat that live voice starts from the hold menu or the power button
        vc.addView(a.fieldLabel(a.getString(R.string.setup_live_agent), null), a.topGap(16));
        vc.addView(segmented(a, new String[][]{{"", a.getString(R.string.setup_live_agent_default)},
                        {"claude", "Claude Code"}, {"codex", "Codex"}, {"opencode", "OpenCode"}, {"agy", "Antigravity"},
                        {"grok", "Grok"}, {"copilot", "Copilot"}, {"pi", "Pi"}}, Prefs.liveAgent(a), false, v -> {
                    Prefs.setLiveAgent(a, v);
                    a.render();
                }, a.notReady(), v -> {
                    Toast.makeText(a, a.getString(R.string.setup_set_up_first, Account.nameOf(v)), Toast.LENGTH_SHORT).show();
                    a.openAgent(v);
                }), a.topGap(10));
        vc.addView(text(a, a.getString(R.string.setup_live_agent_info, Account.nameOf(Prefs.backend(a))), 13, MUTED),
                a.topGap(8));
        vc.addView(switchRow(a, a.getString(R.string.setup_live_continue), a.getString(R.string.setup_live_continue_info),
                Prefs.liveContinue(a), on -> Prefs.setLiveContinue(a, on)), a.topGap(8));
    }

    /** Approval cards answered by voice: the bubble reads a card aloud and listens for the answer. */
    private static void voiceCards(SetupActivity a, LinearLayout ex) {
        final boolean speak = Prefs.speakReplies(a);
        LinearLayout voiceCards = switchRow(a, a.getString(R.string.setup_voice_cards),
                a.getString(R.string.setup_voice_cards_info), speak && Prefs.voiceCards(a),
                on -> Prefs.setVoiceCards(a, on));
        a.onlyWhileSpeaking(voiceCards, speak);
        ex.addView(a.divider(), a.lineParams());
        ex.addView(voiceCards, full());
    }

    private static void askNewApps(SetupActivity a, LinearLayout ex) {
        ex.addView(a.divider(), a.lineParams());
        ex.addView(protect(switchRow(a, a.getString(R.string.setup_ask_new_apps),
                a.getString(R.string.setup_ask_new_apps_info, a.getString(R.string.perms_title)),
                Prefs.askNewApps(a), on -> Prefs.setAskNewApps(a, on))), full());
    }

    private static void agentsTap(SetupActivity a, LinearLayout ex) {
        ex.addView(a.divider(), a.lineParams());
        ex.addView(protect(switchRow(a, a.getString(R.string.setup_agents_tap), a.getString(R.string.setup_agents_tap_info),
                Prefs.agentsTapBuddy(a), on -> {
            Prefs.setAgentsTapBuddy(a, on);
            a.render();
        })), full());
    }

    private static void backgroundMode(SetupActivity a, LinearLayout ex) {
        View bgm = a.navRow(R.drawable.ms_layers, a.getString(R.string.background_title), a.getString(R.string.background_row), false,
                BackgroundActivity.class);
        bgm.setPaddingRelative(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 10));
        ex.addView(bgm, full());
        ex.addView(a.divider(), a.lineParams());
    }

    private static void routines(SetupActivity a, LinearLayout ex) {
        ex.addView(a.divider(), a.lineParams());
        int saved = Routines.all(a).size();
        View rt = a.navRow(R.drawable.ms_replay, a.getString(R.string.routines_title), saved == 0 ? a.getString(R.string.routines_row)
                : a.getResources().getQuantityString(R.plurals.routines_row_saved, saved, saved), saved > 0, RoutinesActivity.class);
        rt.setPaddingRelative(dp(a, 16), dp(a, 10), dp(a, 16), dp(a, 10));
        ex.addView(rt, full());
    }

    private static void outsideBackground(SetupActivity a, LinearLayout mcp) {
        // those sessions on a hidden screen of their own, as a chat in background mode (issue #48)
        mcp.addView(protect(switchRow(a, a.getString(R.string.setup_outside_background),
                a.getString(R.string.setup_outside_background_info), Prefs.outsideBackground(a),
                on -> Prefs.setOutsideBackground(a, on))), a.topGap(12));
    }

    /** How an animated picture plays on the bubble (issue #68). */
    private static void faceAnimation(SetupActivity a, LinearLayout ap) {
        ap.addView(a.fieldLabel(a.getString(R.string.setup_face_anim), null), a.topGap(14));
        ap.addView(segmented(a, new String[][]{{"loop", a.getString(R.string.setup_face_anim_loop)},
                {"once", a.getString(R.string.setup_face_anim_once)}, {"off", a.getString(R.string.setup_face_anim_off)}},
                Prefs.faceAnim(a), false, v -> {
                    Prefs.setFaceAnim(a, v);
                    a.faceChanged();
                }), a.topGap(8));
        ap.addView(text(a, a.getString(R.string.setup_face_anim_note), 13, MUTED), a.topGap(8));
    }

    private static void updates(SetupActivity a, LinearLayout ex) {
        Sideload updates = Sideload.get();
        if (!Flavor.FDROID && updates != null) { // (F-Droid updates its build itself)
            ex.addView(switchRow(a, a.getString(R.string.setup_update_notices), a.getString(R.string.setup_update_notices_info),
                    Prefs.updateNotices(a), on -> updates.setNotices(a, on)), full());
            ex.addView(a.divider(), a.lineParams());
            LinearLayout upd = listRow(a);
            upd.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout ut = column(a);
            ut.addView(title(a, a.getString(R.string.setup_check_updates), 15));
            ut.addView(text(a, a.getString(R.string.setup_check_updates_info, BuildInfo.VERSION), 13, MUTED), a.topGap(2));
            upd.addView(ut, weight1());
            upd.addView(icon(a, R.drawable.ms_chevron_right, MUTED, 20));
            upd.setOnClickListener(v -> updates.openUpdateSheet(a));
            ex.addView(upd, full());
            ex.addView(a.divider(), a.lineParams());
        }
    }

    private FullSettings() {
    }
}
