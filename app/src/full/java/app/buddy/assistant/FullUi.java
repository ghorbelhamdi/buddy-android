package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import org.json.JSONObject;

import static app.buddy.assistant.Ui.*;

/**
 * The full Buddy's pieces of screen that no page of its own holds: the way to Android's accessibility settings, with
 * the disclosure before it, and what the home screen's Bubble and routine buttons do.
 */
final class FullUi {
    /** Android's accessibility settings, where the user switches phone control's service on. */
    static Intent accessibilitySettings() {
        return new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
    }

    /**
     * Opens Android's accessibility settings, after the user has agreed to what Buddy's accessibility service does
     * (Google Play's prominent disclosure: shown in the app, before the permission, with an explicit choice).
     * declined: run when the user says no to the disclosure (or closes it), so a setup walk can go on; may be null.
     */
    static void openAccessibilitySettings(Activity a, Runnable declined) {
        discloseAccessibility(a, () -> a.startActivity(accessibilitySettings()), declined);
    }

    static void discloseAccessibility(Activity a, Runnable open, Runnable declined) {
        if (Prefs.a11yConsent(a)) {
            open.run();
            return;
        }
        LinearLayout c = column(a);
        c.addView(title(a, a.getString(R.string.ui_a11y_title), 18));
        String[] points = {
                a.getString(R.string.ui_a11y_what),
                a.getString(R.string.ui_a11y_data),
                a.getString(R.string.ui_a11y_no_servers),
                a.getString(R.string.ui_a11y_asks),
        };
        for (String pt : points) {
            TextView t = text(a, pt, 14, MUTED);
            t.setPaddingRelative(0, dp(a, 8), 0, 0);
            c.addView(t);
        }
        TextView policy = text(a, a.getString(R.string.ui_privacy_policy), 14, ACCENT_TEXT);
        policy.setPaddingRelative(0, dp(a, 10), 0, 0);
        policy.setOnClickListener(v -> openLink(a, Edition.PRIVACY_URL));
        c.addView(policy);
        LinearLayout btns = row(a);
        btns.setPaddingRelative(0, dp(a, 18), 0, 0);
        Button no = button(a, a.getString(R.string.ui_no_thanks), false);
        Button yes = button(a, a.getString(R.string.ui_agree_continue), true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(a, 48), 1);
        btns.addView(no, bp);
        LinearLayout.LayoutParams yp = new LinearLayout.LayoutParams(0, dp(a, 48), 1);
        yp.setMarginStart(dp(a, 10));
        btns.addView(yes, yp);
        c.addView(btns, full());
        Dialog d = bottomSheet(a, c);
        no.setOnClickListener(v -> {
            d.dismiss();
            if (declined != null) declined.run();
        });
        if (declined != null) d.setOnCancelListener(x -> declined.run());
        yes.setOnClickListener(v -> {
            Prefs.setA11yConsent(a);
            d.dismiss();
            open.run();
        });
        d.show();
    }

    /** Buddy's page in Android's settings: its menu holds "Allow restricted settings", when the switch is greyed out. */
    static void openAppInfo(Activity a) {
        a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName())));
    }

    // ------------------------------------------------------------------ the home screen's buttons (ShortcutActivity)

    /** Bubble or a routine, tapped on the home screen; ShortcutActivity has checked that the user can have tapped it. */
    static void shortcut(ShortcutActivity a, Intent in) {
        if (ShortcutActivity.BUBBLE.equals(in.getAction())) {
            HomeShortcuts.used(a, "bubble");
            bubble(a);
        } else if (ShortcutActivity.ROUTINE.equals(in.getAction())) {
            routine(a, in.getStringExtra("name"), in.getLongExtra("saved", 0));
        }
    }

    /** The bubble back (if it was dragged away), and its chat open. */
    private static void bubble(ShortcutActivity a) {
        ScreenLayer screen = BuddyCore.get().screen();
        if (screen == null) {
            a.openBuddy(false);
            return;
        }
        Prefs.setBubbleEnabled(a, true);
        HiddenNotice.cancel(a);
        screen.uiSettingsChanged();
        BuddyCore.get().runOnMain(screen::expand); // after the bubble shows again
    }

    /**
     * A routine's button: it runs as Run on the Routines page does, with the same checks and cards. The Routines page
     * opens instead when there are blanks to fill in, when the routine was saved again since the button was made (its
     * new steps show first), or when an agent is using the phone; there the user decides.
     */
    private static void routine(ShortcutActivity a, String name, long stamp) {
        Context app = a.getApplicationContext();
        JSONObject r = Routines.find(a, name);
        if (r == null) {
            Toast.makeText(app, R.string.shortcut_routine_gone, Toast.LENGTH_SHORT).show();
            HomeShortcuts.routinesChanged(a);
            return;
        }
        HomeShortcuts.used(a, HomeShortcuts.routineId(name));
        String real = r.optString("name");
        List<String> blanks = Routines.blanks(r.optJSONArray("steps"));
        ScreenLayer screen = BuddyCore.get().screen();
        if (r.optLong("saved") != stamp || !blanks.isEmpty() || (screen != null && screen.controlActive())) {
            a.startActivity(new Intent(a, RoutinesActivity.class).putExtra("run", real).putExtra("saved", stamp)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            return;
        }
        String say = RoutinesActivity.said(app, RoutinesActivity.runNow(app, real, new JSONObject()), real, true);
        if (say != null) Toast.makeText(app, say, Toast.LENGTH_LONG).show();
    }

    private FullUi() {
    }
}
