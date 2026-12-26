package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Set;

import static app.buddy.assistant.Ui.*;

/**
 * A sheet to pick one of several: what a settings row with a value opens. Each choice has its whole name and room for a
 * line about it, which a segmented bar has not once there are more than three or the names are long.
 */
final class PickSheet {
    /**
     * options: {value, name, line about it (or null)}; current: the value with the check. off: values that can't be
     * picked yet, dimmed; a tap on one calls whyNot (both may be null). protect: agents can't touch it (see Ui.protect).
     */
    static void show(Activity a, String title, String about, String[][] options, String current, Set<String> off,
                     boolean protect, Pick l, Pick whyNot) {
        LinearLayout c = column(a);
        sheetTitle(c, title, about);
        LinearLayout g = sheetGroup(a, c, null, 16);
        Dialog d = bottomSheet(a, protect ? protect(c) : c);
        for (String[] o : options) {
            boolean no = off != null && off.contains(o[0]) && !o[0].equals(current);
            LinearLayout r = choice(a, o[1], o.length > 2 ? o[2] : null, o[0].equals(current));
            if (no) r.setAlpha(0.6f);
            r.setOnClickListener(v -> {
                d.dismiss();
                if (!no) l.onPick(o[0]);
                else if (whyNot != null) whyNot.onPick(o[0]);
            });
            g.addView(r);
        }
        d.show();
    }

    /**
     * One of these agents: the ones that are set up, then the others, which lead to their setup and are not picked.
     * first: a choice before them ("Default (Claude Code)"), whose value is ""; null for none.
     */
    static void agent(Activity a, String title, String about, List<Account> agents, String current, String first,
                      boolean protect, Pick l) {
        LinearLayout c = column(a);
        sheetTitle(c, title, about);
        LinearLayout g = sheetGroup(a, c, null, 68);
        Dialog d = bottomSheet(a, protect ? protect(c) : c);
        if (first != null) {
            LinearLayout r = lead(choice(a, first, null, current.isEmpty()), iconTile(a, R.drawable.ms_auto_awesome));
            r.setOnClickListener(v -> {
                d.dismiss();
                l.onPick("");
            });
            g.addView(r);
        }
        for (int pass = 0; pass < 2; pass++) {
            for (Account one : agents) {
                boolean ready = SetupState.signedIn(a, one.agent);
                if (ready != (pass == 0)) continue;
                LinearLayout r = lead(choice(a, one.name(), ready ? one.tagline() : a.getString(R.string.agents_pick_set_up),
                        one.agent.equals(current)), agentTile(a, one.agent));
                if (!ready) r.setAlpha(0.6f);
                r.setOnClickListener(v -> {
                    d.dismiss();
                    if (ready) l.onPick(one.agent);
                    else a.startActivity(new Intent(a, SignInActivity.class).putExtra("agent", one.agent));
                });
                g.addView(r);
            }
        }
        d.show();
    }

    private static LinearLayout choice(Activity a, String name, String line, boolean on) {
        LinearLayout r = row(a);
        r.setMinimumHeight(dp(a, 52));
        r.setPaddingRelative(dp(a, 16), dp(a, 12), dp(a, 14), dp(a, 12));
        r.setBackgroundResource(ripple(a, false));
        LinearLayout t = column(a);
        t.addView(title(a, name, 15));
        if (line != null && !line.isEmpty()) t.addView(text(a, line, 13, MUTED), underTitle(a));
        r.addView(t, weight1());
        View check = icon(a, R.drawable.ms_check, ACCENT_TEXT, 22);
        check.setVisibility(on ? View.VISIBLE : View.INVISIBLE); // (its place is kept: the texts of all rows end alike)
        r.addView(check);
        r.setSelected(on); // (heard by a screen reader)
        return r;
    }

    private static LinearLayout.LayoutParams underTitle(Activity a) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(a, 2);
        return p;
    }

    private PickSheet() {
    }
}
