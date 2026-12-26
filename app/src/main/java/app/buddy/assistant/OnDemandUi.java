package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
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
        Ui.sheetTitle(c, a.getString(R.string.setup_step_background_title), a.getString(R.string.core_battery_rules));
        Button no = Ui.button(a, a.getString(R.string.onboarding_skip_for_now), false);
        Button yes = Ui.button(a, a.getString(R.string.setup_allow), true);
        Dialog d = Ui.footerSheet(a, c, Ui.sheetButtons(a, no, yes), false);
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
        LinearLayout r = Ui.switchRow(a, a.getString(R.string.core_terminal_switch), a.getString(R.string.core_terminal_switch_info),
                Prefs.terminalTools(a), OutsideSessions::setTerminalTools);
        r.setPaddingRelative(0, Ui.dp(a, 14), 0, 0); // (the card has the room at the sides)
        return Ui.protect(r);
    }
}
