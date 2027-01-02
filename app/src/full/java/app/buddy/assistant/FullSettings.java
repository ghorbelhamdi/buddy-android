package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.LinearLayout;

import java.util.Arrays;
import java.util.List;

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
                liveVoice(a);
                break;
            case "voice cards":
                voiceCards(a, into);
                break;
            case "new apps":
                askNewApps(a, into);
                break;
            case "agents tap":
                agentsTap(a);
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

    /** How a page stands, for the Settings menu (see FullFeatures.settingsLine). */
    static String line(Context c, String page) {
        if ("background".equals(page)) return !Background.setUp(c) ? null
                : c.getString(Background.alive(c) ? R.string.settings_background_ready : R.string.settings_background_asleep);
        if (!Prefs.bubbleEnabled(c)) return c.getString(R.string.settings_bubble_off);
        String tap = Prefs.tapAction(c);
        return c.getString("talk".equals(tap) ? R.string.settings_bubble_talk : "app".equals(tap) ? R.string.settings_bubble_app
                : R.string.settings_bubble_panel);
    }

    /** The setup card's first step: the accessibility service phone control works through. */
    static SetupActivity.Step accessStep(SetupActivity a) {
        boolean a11y = Prefs.accessWanted(a) && (SetupState.accessibilityEnabled(a) || Aside.away());
        String a11yText = a.getString(R.string.setup_step_a11y_body);
        if (!a11y && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            a11yText += "\n\n" + a.getString(R.string.setup_step_a11y_restricted);
        }
        return a.step(a.getString(R.string.setup_step_a11y_title), a11yText, a11y,
                a11y ? null : a.getString(R.string.setup_open_settings), v -> FullUi.openAccessibilitySettings(a, null),
                a11y || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ? null : a.getString(R.string.setup_app_info),
                v -> FullUi.openAppInfo(a));
    }

    /** The Settings menu's first card: phone control, and the apps it goes off for by itself. */
    private static void phoneControl(SetupActivity a) {
        LinearLayout control = a.card();
        control.addView(protect(infoSwitchRow(a, a.getString(R.string.phone_control), a.getString(R.string.phone_control_short),
                a.getString(R.string.phone_control_info), Prefs.accessWanted(a), on -> PhoneControl.set(a, on))), full());
        control.addView(a.divider(), a.lineParams());
        control.addView(AsideActivity.settingsRow(a), full());
        a.addCard(control);
    }

    /** Bubble and chat: the bubble itself, what a tap on it does, the panel's size. */
    private static void bubbleSection(SetupActivity a) {
        LinearLayout ex = a.section(null, 16);
        ex.addView(switchRow(a, a.getString(R.string.setup_chat_bubble), a.getString(R.string.setup_chat_bubble_info),
                Prefs.bubbleEnabled(a), on -> {
            Prefs.setBubbleEnabled(a, on);
            if (on) HiddenNotice.cancel(a);
            ScreenLayer screen = BuddyCore.get().screen();
            if (screen != null) screen.uiSettingsChanged();
        }));
        // not over Buddy's own screens (issue #73); this screen is one of them, so the change shows at once
        ex.addView(switchRow(a, a.getString(R.string.setup_bubble_hide_in_app), a.getString(R.string.setup_bubble_hide_in_app_info),
                Prefs.bubbleHideInApp(a), on -> {
            Prefs.setBubbleHideInApp(a, on);
            ScreenLayer screen = BuddyCore.get().screen();
            if (screen != null) screen.uiSettingsChanged();
        }));
        // what a tap on the bubble does, and how big the chat panel is (issue #3)
        LinearLayout tap = a.padded(ex);
        tap.addView(title(a, a.getString(R.string.setup_tap_action), 15));
        String action = Prefs.tapAction(a);
        tap.addView(segmented(a, new String[][]{{"panel", a.getString(R.string.setup_tap_panel)},
                {"talk", a.getString(R.string.setup_tap_talk)}, {"app", a.getString(R.string.setup_tap_app)}}, action, false, v -> {
            Prefs.setTapAction(a, v);
            a.render();
        }), a.topGap(10));
        tap.addView(text(a, a.getString("talk".equals(action) ? R.string.setup_tap_to_talk_info : "app".equals(action)
                ? R.string.setup_tap_app_info : R.string.setup_tap_panel_info), 13, MUTED), a.topGap(8));
        LinearLayout size = a.padded(ex);
        size.addView(title(a, a.getString(R.string.setup_panel_size), 15));
        size.addView(segmented(a, new String[][]{{"full", a.getString(R.string.setup_panel_full)},
                {"compact", a.getString(R.string.setup_panel_compact)}}, Prefs.panelSize(a), false, v -> {
            Prefs.setPanelSize(a, v);
            a.render();
        }), a.topGap(10));
        size.addView(text(a, a.getString(R.string.setup_panel_size_info), 13, MUTED), a.topGap(8));
    }

    /** What long-pressing power starts: Talk (the bubble listens) or live voice (the bubble's call). */
    private static void assistMode(SetupActivity a, LinearLayout g) {
        a.pickRow(g, R.string.setup_assist_opens, null, a.getString(R.string.setup_assist_info), new String[][]{
                {"talk", a.getString(R.string.bubble_talk)}, {"live", a.getString(R.string.live_option)}}, Prefs.assistMode(a),
                v -> Prefs.setAssistMode(a, v));
        g.addView(infoSwitchRow(a, a.getString(R.string.setup_assist_unlocked), a.getString(R.string.setup_assist_unlocked_short),
                a.getString(R.string.setup_assist_unlocked_info), Prefs.assistUnlockedOnly(a), on -> Prefs.setAssistUnlockedOnly(a, on)));
    }

    /** The agents live voice can start a chat with. */
    private static final List<Account> LIVE = Arrays.asList(Account.CLAUDE, Account.CODEX, Account.OPENCODE, Account.AGY,
            Account.GROK, Account.COPILOT, Account.PI);

    private static void liveVoice(SetupActivity a) {
        LinearLayout g = a.section(a.getString(R.string.live_option), 16);
        // the agent of the new chat that live voice starts from the hold menu or the power button
        String now = Prefs.liveAgent(a), title = a.getString(R.string.setup_live_agent), ownDefault = a.getString(R.string.setup_live_agent_default);
        g.addView(linkRow(a, title, null, now.isEmpty() ? ownDefault : Account.nameOf(now), v -> PickSheet.agent(a, title,
                a.getString(R.string.setup_live_agent_info, Account.nameOf(Prefs.backend(a))), LIVE, now,
                ownDefault + " (" + Account.nameOf(Prefs.backend(a)) + ")", false, picked -> {
                    Prefs.setLiveAgent(a, picked);
                    a.render();
                })));
        g.addView(switchRow(a, a.getString(R.string.setup_live_continue), a.getString(R.string.setup_live_continue_info),
                Prefs.liveContinue(a), on -> Prefs.setLiveContinue(a, on)));
    }

    /** Approval cards answered by voice: the bubble reads a card aloud and listens for the answer. */
    private static void voiceCards(SetupActivity a, LinearLayout g) {
        final boolean speak = Prefs.speakReplies(a);
        LinearLayout voiceCards = infoSwitchRow(a, a.getString(R.string.setup_voice_cards), a.getString(R.string.setup_voice_cards_short),
                a.getString(R.string.setup_voice_cards_info), speak && Prefs.voiceCards(a), on -> Prefs.setVoiceCards(a, on));
        a.onlyWhileSpeaking(voiceCards, speak);
        g.addView(voiceCards);
    }

    private static void askNewApps(SetupActivity a, LinearLayout g) {
        g.addView(protect(infoSwitchRow(a, a.getString(R.string.setup_ask_new_apps), a.getString(R.string.setup_ask_new_apps_short),
                a.getString(R.string.setup_ask_new_apps_info, a.getString(R.string.perms_title)),
                Prefs.askNewApps(a), on -> Prefs.setAskNewApps(a, on))));
    }

    private static void agentsTap(SetupActivity a) {
        a.section(a.getString(R.string.safety_testing), 16).addView(protect(infoSwitchRow(a, a.getString(R.string.setup_agents_tap),
                a.getString(R.string.setup_agents_tap_short), a.getString(R.string.setup_agents_tap_info), Prefs.agentsTapBuddy(a), on -> {
            Prefs.setAgentsTapBuddy(a, on);
            a.render();
        })));
    }

    private static void backgroundMode(SetupActivity a, LinearLayout g) {
        g.addView(lead(linkRow(a, a.getString(R.string.background_title), a.getString(R.string.background_row), null,
                v -> a.startActivity(new Intent(a, BackgroundActivity.class))), iconTile(a, R.drawable.ms_layers)));
    }

    private static void routines(SetupActivity a, LinearLayout g) {
        int saved = Routines.all(a).size();
        g.addView(lead(linkRow(a, a.getString(R.string.routines_title), saved == 0 ? a.getString(R.string.routines_row)
                : a.getResources().getQuantityString(R.plurals.routines_row_saved, saved, saved), null,
                v -> a.startActivity(new Intent(a, RoutinesActivity.class))), iconTile(a, R.drawable.ms_replay)));
    }

    private static void outsideBackground(SetupActivity a, LinearLayout mcp) {
        // those sessions on a hidden screen of their own, as a chat in background mode (issue #48)
        LinearLayout r = infoSwitchRow(a, a.getString(R.string.setup_outside_background), a.getString(R.string.setup_outside_background_short),
                a.getString(R.string.setup_outside_background_info), Prefs.outsideBackground(a),
                on -> Prefs.setOutsideBackground(a, on));
        r.setPaddingRelative(0, dp(a, 14), 0, 0); // (the card has the room at the sides)
        mcp.addView(protect(r), a.topGap(4));
    }

    /** How Buddy moves on the bubble: its own face, a picture, an animated one (issue #68). */
    private static void faceAnimation(SetupActivity a, LinearLayout ap) {
        ap.addView(a.fieldLabel(a.getString(R.string.setup_face_anim), null), a.topGap(14));
        ap.addView(segmented(a, new String[][]{{"loop", a.getString(R.string.setup_face_anim_loop)},
                {"once", a.getString(R.string.setup_face_anim_once)}, {"off", a.getString(R.string.setup_face_anim_off)}},
                Prefs.faceAnim(a), false, v -> {
                    Prefs.setFaceAnim(a, v);
                    a.faceChanged();
                }), a.topGap(8));
        ap.addView(text(a, a.getString(R.string.setup_face_anim_note), 13, MUTED), a.topGap(8));
        if (!"off".equals(Prefs.faceAnim(a)) && !(Face.picture(a) != null && Face.animated(a))) { // (an animated picture plays as it is)
            ap.addView(a.fieldLabel(a.getString(R.string.setup_face_style), null), a.topGap(14));
            ap.addView(segmented(a, new String[][]{{"plain", a.getString(R.string.setup_face_style_plain)},
                    {"holo", a.getString(R.string.setup_face_style_holo)}}, Prefs.faceStyle(a), false, v -> {
                        Prefs.setFaceStyle(a, v);
                        a.faceChanged();
                    }), a.topGap(8));
            if ("loop".equals(Prefs.faceAnim(a))) // (when unlocked: only its light, and the line once)
                ap.addView(text(a, a.getString(R.string.setup_face_style_note), 13, MUTED), a.topGap(8));
        }
        LinearLayout ring = switchRow(a, a.getString(R.string.setup_bubble_ring), a.getString(R.string.setup_bubble_ring_info), Prefs.bubbleRing(a), on -> {
            Prefs.setBubbleRing(a, on);
            a.faceChanged();
        });
        ring.setPaddingRelative(0, dp(a, 14), 0, 0); // (the card has the room at the sides)
        ap.addView(ring, a.topGap(4));
    }

    private static void updates(SetupActivity a, LinearLayout ex) {
        Sideload updates = Sideload.get();
        if (!Flavor.FDROID && updates != null) { // (F-Droid updates its build itself)
            ex.addView(switchRow(a, a.getString(R.string.setup_update_notices), a.getString(R.string.setup_update_notices_info),
                    Prefs.updateNotices(a), on -> updates.setNotices(a, on)));
            ex.addView(linkRow(a, a.getString(R.string.setup_check_updates), a.getString(R.string.setup_check_updates_info, BuildInfo.VERSION),
                    null, v -> updates.openUpdateSheet(a)));
        }
    }

    private FullSettings() {
    }
}
