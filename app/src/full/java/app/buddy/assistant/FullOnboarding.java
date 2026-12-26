package app.buddy.assistant;

import android.content.Intent;
import android.os.Build;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * The first-run guide's pages only the full Buddy has (FullFeatures.onboardingPage): phone control's access, how
 * careful agents are on the screen, and the first task tried on the phone's screen. OnboardingActivity keeps the steps
 * and lends its header, notes and buttons.
 */
final class FullOnboarding {
    /** Draws the page of this step, if it's one of these. ok: the step is done. */
    static boolean page(OnboardingActivity a, int step, boolean ok) {
        switch (step) {
            case OnboardingActivity.ACCESS:
                access(a, ok);
                return true;
            case OnboardingActivity.SAFETY:
                safety(a);
                return true;
            case OnboardingActivity.TRY:
                // chat only by choice: no bubble to try it with, so the guide's own ending; nor without the service or
                // the agent. With both, the task is there whether or not the service has connected yet.
                if (!Prefs.accessWanted(a) || !OnboardingActivity.done(a, OnboardingActivity.ACCESS)
                        || !OnboardingActivity.done(a, OnboardingActivity.AGENTS)) return false;
                tryIt(a);
                return true;
            default:
                return false;
        }
    }

    private static void access(OnboardingActivity a, boolean ok) {
        a.header(R.drawable.ms_shield_person, a.getString(R.string.onboarding_access_title),
                a.getString(ok ? R.string.onboarding_access_done : R.string.onboarding_access_text), ok);
        if (!ok) {
            String agents = Prefs.agents(a);
            a.note(Prefs.localSetup(a) ? a.getString(R.string.onboarding_access_privacy_local)
                    : "opencode".equals(agents) ? a.getString(R.string.onboarding_access_privacy_opencode, a.agentNames())
                    : "both".equals(agents) ? a.getString(R.string.onboarding_access_privacy_both)
                    : a.getString(R.string.onboarding_access_privacy, a.agentNames(),
                    "codex".equals(agents) ? "OpenAI" : "agy".equals(agents) ? "Google" : "grok".equals(agents) ? "xAI"
                    : "copilot".equals(agents) ? "GitHub" : "pi".equals(agents) || "hermes".equals(agents) ? a.getString(R.string.onboarding_pi_provider)
                    : "vibe".equals(agents) ? "Mistral AI" : "muse".equals(agents) ? "Meta"
                    : "Anthropic"));
            // only from Android 13 can the switch be greyed out; after a first try its help shows by itself
            boolean greys = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU, tried = a.accessTries > 0;
            if (greys && tried) restrictedHelp(a);
            a.note(a.getString(R.string.onboarding_access_list_hint));
            // phone control is what the full Buddy is for: it leads, and chat only is the other choice
            a.primary(a.getString(R.string.onboarding_access_open), v -> {
                a.accessTries++;
                PhoneControl.set(a, true);
            });
            a.secondary(a.getString(R.string.chat_only), v -> {
                PhoneControl.set(a, false);
                a.go(OnboardingActivity.AGENTS);
            });
            if (greys && !tried) a.stuck(a.getString(R.string.onboarding_access_greyed_title),
                    a.getString(R.string.onboarding_access_greyed_text), null, null, appInfo(a));
        }
    }

    /** Android's page about Buddy, whose menu lifts the block: right under the steps that name it. */
    private static Button appInfo(OnboardingActivity a) {
        Button b = button(a, a.getString(R.string.onboarding_app_info), false);
        b.setOnClickListener(v -> FullUi.openAppInfo(a));
        return b;
    }

    /** Shown after a first try at the accessibility switch on Android 13+. */
    private static void restrictedHelp(OnboardingActivity a) {
        LinearLayout c = column(a);
        c.setPaddingRelative(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        c.setBackground(outlined(a, CARD, 16, Theme.withAlpha(ACCENT, 0x59), 1));
        c.addView(title(a, a.getString(R.string.onboarding_access_greyed_title), 15));
        TextView t = text(a, a.getString(R.string.onboarding_access_restricted_steps), 14, MUTED);
        t.setLineSpacing(0, 1.2f);
        t.setPaddingRelative(0, dp(a, 6), 0, 0);
        c.addView(t);
        LinearLayout.LayoutParams bp = wrap();
        bp.topMargin = dp(a, 10);
        c.addView(appInfo(a), bp);
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(a, 16);
        a.body.addView(c, p);
    }

    private static void safety(OnboardingActivity a) {
        a.header(R.drawable.ms_shield_person, a.getString(R.string.onboarding_safety_title),
                a.getString(R.string.onboarding_safety_text), false);
        boolean auto = Prefs.autonomousDefault(a);
        String[][] opts = {
                {"ask", a.getString(R.string.onboarding_safety_ask_title), a.getString(R.string.onboarding_safety_ask_text)},
                {"auto", a.getString(R.string.onboarding_safety_auto_title), a.getString(R.string.onboarding_safety_auto_text)},
        };
        for (String[] o : opts) {
            boolean on = "auto".equals(o[0]) == auto;
            LinearLayout r = row(a);
            r.setPaddingRelative(dp(a, 14), dp(a, 14), dp(a, 14), dp(a, 14));
            r.setBackground(outlined(a, CARD, 16, on ? ACCENT : OUTLINE, on ? 2 : 1));
            LinearLayout t = column(a);
            t.setPaddingRelative(0, 0, dp(a, 8), 0);
            t.addView(title(a, o[1], 16));
            t.addView(text(a, o[2], 13, MUTED));
            r.addView(t, weight1());
            r.addView(a.radio(on));
            r.setOnClickListener(v -> {
                Prefs.setAutonomousDefault(a, "auto".equals(o[0]));
                a.render();
            });
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(a, 10);
            a.body.addView(r, p);
        }
        a.note(a.getString(R.string.onboarding_safety_note));
        a.primary(a.getString(R.string.onboarding_continue), v -> a.go(OnboardingActivity.TRY));
    }

    private static void tryIt(OnboardingActivity a) {
        a.ending(a.getString(R.string.onboarding_try_text));
        String prompt = a.getString(R.string.onboarding_try_prompt);
        TextView ex = monoText(a, a.getString(R.string.onboarding_try_prompt_quoted, prompt), 13, TEXT);
        ex.setPaddingRelative(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        ex.setBackground(rounded(a, CARD, 12));
        LinearLayout.LayoutParams ep = full();
        ep.topMargin = dp(a, 16);
        a.body.addView(ex, ep);
        a.note(a.getString(R.string.onboarding_try_tip));
        a.leftRows();
        a.primary(a.getString(R.string.onboarding_try_now), v -> {
            Prefs.setOnboarded(a, true);
            ChatHub hub = ChatHub.get(a);
            Sessions.Session s = hub.create(Prefs.backend(a));
            hub.select(s);
            a.startActivity(new Intent(a, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
            a.startActivity(new Intent(a, ChatActivity.class).putExtra("id", s.id)
                    .putExtra("draft", prompt));
            a.finish();
        });
        a.secondary(a.getString(R.string.onboarding_go_to_chats), v -> a.finishGuide());
    }

    private FullOnboarding() {
    }
}
