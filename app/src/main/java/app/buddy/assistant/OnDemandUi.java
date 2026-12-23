package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * What Buddy Code's screens have more because its service runs only for a reason (Edition.ON_DEMAND_SERVICE, see
 * CoreService): the request to leave battery optimization, asked where a schedule or a rule needs it rather than during
 * setup, and the switch that keeps Buddy reachable for agents in the user's own terminals. The full Buddy asks for the
 * first in its setup, and its service always runs, so it shows neither.
 */
final class OnDemandUi {
    private OnDemandUi() {
    }

    /**
     * In a chat's schedule sheet, beside exact alarms: without the exemption Android may refuse the service when the
     * task's time or event comes, and the task then waits for a tap. Nothing when Buddy is exempt already.
     */
    static void batteryInSheet(Activity a, LinearLayout sheet) {
        if (SetupState.batteryOk(a)) return;
        LinearLayout.LayoutParams wp = Ui.full();
        wp.topMargin = Ui.dp(a, 8);
        sheet.addView(Ui.warning(a, a.getString(R.string.core_battery_schedule)), wp);
        Button allow = Ui.outlinedButton(a, a.getString(R.string.core_battery_allow), Ui.ACCENT_TEXT);
        allow.setOnClickListener(v -> ask(a));
        LinearLayout.LayoutParams ap = Ui.wrap();
        ap.topMargin = Ui.dp(a, 8);
        sheet.addView(allow, ap);
    }

    /**
     * A notification rule was switched on: the same request, as a sheet that says why. then runs once the user is done
     * with it, whatever they chose, and at once when there is nothing to ask (exempt already, or no rule runs).
     */
    static void batteryForRules(Activity a, Runnable then) {
        if (SetupState.batteryOk(a) || !Prefs.rulesOn(a) || !SetupState.rulesWanted(a)) {
            then.run();
            return;
        }
        LinearLayout c = Ui.column(a);
        c.addView(Ui.title(a, a.getString(R.string.setup_step_background_title), 18));
        TextView m = Ui.text(a, a.getString(R.string.core_battery_rules), 14, Ui.MUTED);
        m.setPaddingRelative(0, Ui.dp(a, 6), 0, Ui.dp(a, 18));
        c.addView(m);
        LinearLayout btns = Ui.row(a);
        Button no = Ui.button(a, a.getString(R.string.onboarding_skip_for_now), false);
        Button yes = Ui.button(a, a.getString(R.string.setup_allow), true);
        btns.addView(no, new LinearLayout.LayoutParams(0, Ui.dp(a, 48), 1));
        LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(0, Ui.dp(a, 48), 1);
        yp.setMarginStart(Ui.dp(a, 10));
        btns.addView(yes, yp);
        c.addView(btns, Ui.full());
        Dialog d = Ui.bottomSheet(a, c);
        no.setOnClickListener(v -> d.dismiss());
        yes.setOnClickListener(v -> {
            ask(a);
            d.dismiss();
        });
        d.setOnDismissListener(x -> {
            if (!a.isFinishing() && !a.isDestroyed()) then.run();
        });
        d.show();
    }

    /** Android's own question. */
    private static void ask(Activity a) {
        try {
            a.startActivity(SetupState.screen(a, SetupState.BATTERY));
        } catch (Exception e) { // (a phone without that screen)
            Toast.makeText(a, R.string.chat_no_app_for_action, Toast.LENGTH_LONG).show();
        }
    }

    /** The switch under the command that gives an agent in another terminal the phone tools (Settings). */
    static View terminalSwitch(Activity a) {
        return Ui.protect(Ui.switchRow(a, a.getString(R.string.core_terminal_switch), a.getString(R.string.core_terminal_switch_info),
                Prefs.terminalTools(a), OutsideSessions::setTerminalTools));
    }
}
