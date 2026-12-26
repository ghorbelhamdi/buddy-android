package app.buddy.assistant;

import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * What Buddy lets the agent do, per app (Trust / Ask first / Smart), the second AI for Smart, and (page "rules") the
 * button rules: always ask / never ask, with the buttons the agent has tapped as suggestions.
 *
 * The modes and the tapped buttons are about other apps' screens, so they are here only in an app that reaches the
 * screen itself. Buddy Code has the rest: the second AI, which checks what notification rules send, and the button
 * rules, which hold for web pages in the background browser. Buddy MCP has the modes and the rules, and not the
 * reviewer: that one works in Buddy Code.
 */
public class AppPermissionsActivity extends Screen {
    /** An app's modes: value and name. */
    static String[][] modes(android.content.Context c) {
        return new String[][]{{"trust", c.getString(R.string.perms_mode_trust)}, {"hard", c.getString(R.string.perms_mode_hard)},
                {"smart", c.getString(R.string.perms_mode_smart)}};
    }

    /**
     * The choice of an app's mode, under its name, here and in the chat's Approvals sheet. Each name gets the room it
     * needs of the whole width: with a third for each, a longer one (Russian "Ask first") was cut beside two short ones.
     */
    static LinearLayout modeBar(android.content.Context c, String app, String mode, Pick l) {
        String[][] modes = modes(c);
        LinearLayout bar = snug(segmented(c, modes, mode, false, l));
        for (int i = 0; i < modes.length; i++) {
            TextView t = (TextView) bar.getChildAt(i);
            LinearLayout.LayoutParams p = weight1();
            p.weight = Math.max(dp(c, 48), t.getPaint().measureText(modes[i][1]) + dp(c, 16));
            t.setLayoutParams(p);
            t.setMinHeight(dp(c, 44));
            t.setContentDescription(app + ": " + modes[i][1]); // (heard on its own, the word doesn't say which app)
            t.setSelected(modes[i][0].equals(mode));
        }
        return bar;
    }

    private LinearLayout body;
    private boolean rulesPage;

    /** An installed app, loaded off the main thread (labels and icons are slow). */
    private static final class App {
        String pkg, label;
        Drawable icon;
        /** Buddy itself: listed only while "Let agents tap Buddy's screens" is on, and never set by "All apps". */
        boolean self;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        rulesPage = "rules".equals(getIntent().getStringExtra("page"));
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(rulesPage ? R.string.perms_button_rules : R.string.perms_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(0, dp(this, 4), 0, dp(this, 32)); // (cards keep 16dp from the sides, texts 20: see inset and gap)
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame)); // agents never change App permissions, even when they may tap Buddy's screens
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (rulesPage) renderRules();
        else renderApps();
    }

    // ------------------------------------------------------------------ apps

    private void renderApps() {
        body.removeAllViews();
        boolean apps = Edition.FULL || Edition.MCP || Edition.localScreen(); // (else there is no app's screen to set a mode for)
        if (apps) body.addView(modesCard(), inset(this));

        LinearLayout more = rowGroup(this, CARD, 16);
        more.addView(linkRow(this, getString(R.string.perms_button_rules), getString(R.string.perms_rules_summary,
                Guard.rules(this, "ask").size(), Guard.rules(this, "allow").size()), null,
                v -> startActivity(new Intent(this, AppPermissionsActivity.class).putExtra("page", "rules"))));
        if (!Edition.MCP) {
            String now = Prefs.reviewer(this);
            more.addView(linkRow(this, getString(R.string.perms_smart_reviewer), null,
                    "same".equals(now) ? getString(R.string.perms_reviewer_same) : Account.nameOf(now), v -> reviewerSheet()));
        }
        LinearLayout.LayoutParams mp = inset(this);
        mp.topMargin = dp(this, 12);
        body.addView(more, mp);
        if (!apps) return;

        final LinearLayout list = column(this);
        body.addView(list, full());
        list.addView(spinner(this, 28), gap(24));
        new Thread(() -> {
            final List<App> loaded = loadApps();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                list.removeAllViews();
                fillApps(list, loaded);
            });
        }, "app-permissions").start();
    }

    /** What the three modes mean, one line each; the (i) opens it in full, with what an agent can never do. */
    private View modesCard() {
        LinearLayout c = group(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setPaddingRelative(dp(this, 16), dp(this, 6), 0, dp(this, 14));
        LinearLayout lines = column(this);
        String[][] modes = modes(this);
        int[] says = {R.string.perms_mode_trust_short, R.string.perms_mode_hard_short, R.string.perms_mode_smart_short};
        // the names in one column, as wide as the widest needs in this language and font size
        TextView[] names = new TextView[modes.length];
        int wide = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = title(this, modes[i][1], 14);
            wide = Math.max(wide, (int) Math.ceil(names[i].getPaint().measureText(modes[i][1])) + 1);
        }
        wide = Math.min(wide, getResources().getDisplayMetrics().widthPixels / 3);
        for (int i = 0; i < names.length; i++) {
            LinearLayout r = row(this);
            r.setGravity(Gravity.TOP);
            r.addView(names[i], new LinearLayout.LayoutParams(wide, LinearLayout.LayoutParams.WRAP_CONTENT));
            TextView t = text(this, getString(says[i]), 14, TEXT2);
            t.setPaddingRelative(dp(this, 14), 0, 0, 0);
            r.addView(t, weight1());
            LinearLayout.LayoutParams rp = full();
            rp.topMargin = dp(this, 10);
            lines.addView(r, rp);
        }
        c.addView(lines, weight1());
        c.addView(infoButton(this, getString(R.string.perms_title), getString(R.string.perms_modes_intro)));
        return c;
    }

    /** Which AI checks the taps in apps on Smart (and the replies of notification rules), and its model per agent. */
    private void reviewerSheet() {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.perms_smart_reviewer), null);
        final Dialog d = bottomSheet(this, protect(c)); // (as the page: only the user picks who checks the agents)
        // a reviewer that isn't signed in is greyed out
        java.util.Set<String> noReviewer = new java.util.HashSet<>();
        for (String r : new String[]{"claude", "codex"}) if (!SetupState.signedIn(this, r)) noReviewer.add(r);
        c.addView(segmented(this, new String[][]{{"same", getString(R.string.perms_reviewer_same)}, {"claude", "Claude Code"}, {"codex", "Codex"}},
                Prefs.reviewer(this), false, v -> {
                    Prefs.setReviewer(this, v);
                    d.dismiss();
                    renderApps();
                }, noReviewer, v -> Toast.makeText(this, getString(R.string.perms_reviewer_sign_in, Account.nameOf(v)),
                        Toast.LENGTH_LONG).show()), sheetGap(14));
        c.addView(text(this, getString(R.string.perms_reviewer_about), 13, MUTED), sheetGap(12));
        c.addView(text(this, getString(R.string.perms_reviewer_rules), 13, MUTED), sheetGap(6));
        // the reviewer's model on each harness that's signed in: quick by default
        LinearLayout models = null;
        for (final String h : new String[]{"claude", "codex"}) {
            if (!SetupState.signedIn(this, h)) continue;
            if (models == null) models = sheetGroup(this, c, null, 16);
            String m = Prefs.reviewerModel(this, h);
            models.addView(linkRow(this, getString(R.string.chat_model_title, Account.nameOf(h)), null,
                    m.isEmpty() ? ("claude".equals(h) ? "Haiku" : getString(R.string.models_default)) : Models.label(h, m), v -> {
                        d.dismiss();
                        reviewerModelSheet(this, h, m, picked -> {
                            Prefs.setReviewerModel(this, h, picked);
                            renderApps();
                        });
                    }));
        }
        d.show();
    }

    private LinearLayout.LayoutParams sheetGap(int dpv) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, dpv);
        return p;
    }

    private List<App> loadApps() {
        PackageManager pm = getPackageManager();
        List<App> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String pkg = ri.activityInfo.packageName;
            if (Edition.MCP && pkg.equals(getPackageName())) continue; // (always off-limits, see ScreenGuard.offLimits)
            boolean self = Ids.ours(pkg);
            if ((self && !Prefs.agentsTapBuddy(this)) || !seen.add(pkg)) continue;
            App a = new App();
            a.pkg = pkg;
            a.self = self;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.icon = ri.loadIcon(pm);
            out.add(a);
        }
        out.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
        return out;
    }

    /** The apps the user has set, then those on Buddy's suggestion; in each, the locked-down ones first. */
    private void fillApps(LinearLayout list, List<App> apps) {
        List<App> chosen = new ArrayList<>(), suggested = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            for (App a : apps) {
                if ("trust".equals(Guard.modeWhy(this, a.pkg, a.label)[0]) == (pass == 0)) continue;
                (Prefs.appSafety(this, a.pkg) != null ? chosen : suggested).add(a);
            }
        }
        View all = textAction(this, getString(R.string.perms_set_all), v -> setAllSheet(apps));
        if (!chosen.isEmpty()) {
            list.addView(sectionLabel(this, getString(R.string.perms_apps), all), full());
            addApps(list, chosen);
        }
        if (suggested.isEmpty()) return;
        String by = getString(R.string.perms_suggested);
        list.addView(chosen.isEmpty() ? sectionLabel(this, by, all) : sectionLabel(this, by), full());
        addApps(list, suggested);
    }

    private void addApps(LinearLayout list, List<App> apps) {
        LinearLayout g = rowGroup(this, CARD, 16);
        for (App a : apps) g.addView(appRow(a));
        list.addView(g, inset(this));
    }

    /**
     * Every app at once: a mode for all, or back to what Buddy suggests. Each asks first, as there is no undo and Trust
     * reaches the bank too. Agents can't touch these sheets, also when they may tap Buddy's screens.
     */
    private void setAllSheet(List<App> apps) {
        LinearLayout c = column(this);
        sheetTitle(c, getString(R.string.perms_all_apps), null);
        LinearLayout g = sheetGroup(this, c, null, 16);
        final Dialog d = bottomSheet(this, protect(c));
        String common = commonMode(apps);
        int[] says = {R.string.perms_mode_trust_short, R.string.perms_mode_hard_short, R.string.perms_mode_smart_short};
        String[][] modes = modes(this);
        for (int i = 0; i < modes.length; i++) {
            final String mode = modes[i][0], name = modes[i][1];
            ListRow r = linkRow(this, name, getString(says[i]), null, v -> {
                d.dismiss();
                String text = getString(R.string.perms_set_all_text);
                if ("trust".equals(mode)) text = getString(R.string.perms_set_all_trust) + " " + (Edition.MCP ? "" // (it has no chats)
                        : getString(R.string.perms_set_all_trust_chats, getString(R.string.chat_approvals_strict)) + " ") + text;
                confirmSheet(this, getString(R.string.perms_set_all_title, name), text, getString(R.string.perms_set_all),
                        "trust".equals(mode), true, () -> setAll(apps, mode));
            });
            if (mode.equals(common)) r.addView(icon(this, R.drawable.ms_check, ACCENT_TEXT, 22), 1);
            g.addView(r);
        }
        g.addView(linkRow(this, getString(R.string.perms_reset_suggested), null, null, v -> {
            d.dismiss();
            confirmSheet(this, getString(R.string.perms_reset_title), getString(R.string.perms_reset_text),
                    getString(R.string.perms_reset), true, true, () -> setAll(apps, null));
        }));
        d.show();
    }

    /** mode: null for Buddy's suggestion. Buddy itself is never set with the others. */
    private void setAll(List<App> apps, String mode) {
        for (App a : apps) if (!a.self) Prefs.setAppSafety(this, a.pkg, mode);
        renderApps();
    }

    private View appRow(final App a) {
        LinearLayout r = column(this);
        r.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        LinearLayout head = row(this);
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(a.icon);
        head.addView(ic, new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
        LinearLayout names = column(this);
        names.setPaddingRelative(dp(this, 12), 0, 0, 0);
        names.addView(single(title(this, a.label, 15)));
        final TextView why = text(this, "", 13, MUTED);
        why.setMaxLines(2);
        why.setEllipsize(android.text.TextUtils.TruncateAt.END);
        names.addView(why);
        head.addView(names, weight1());
        r.addView(head, full());
        final FrameLayout holder = new FrameLayout(this);
        final Runnable[] paint = new Runnable[1];
        paint[0] = () -> {
            holder.removeAllViews();
            String[] mw = Guard.modeWhy(this, a.pkg, a.label);
            why.setText(mw[1]);
            holder.addView(modeBar(this, a.label, mw[0], m -> {
                Prefs.setAppSafety(this, a.pkg, m);
                paint[0].run();
            }));
        };
        paint[0].run();
        LinearLayout.LayoutParams hp = full();
        hp.topMargin = dp(this, 10);
        r.addView(holder, hp);
        return r;
    }

    private String commonMode(List<App> apps) {
        String m = null;
        for (App a : apps) {
            if (a.self) continue;
            String x = Prefs.appSafety(this, a.pkg);
            if (x == null) return "";
            if (m == null) m = x;
            else if (!m.equals(x)) return "";
        }
        return m == null ? "" : m;
    }

    // ------------------------------------------------------------------ button rules

    private void renderRules() {
        body.removeAllViews();
        body.addView(text(this, getString(R.string.perms_rules_intro), 14, TEXT2), gap(0));
        LinearLayout own = rowGroup(this, CARD, 16);
        own.addView(switchRow(this, getString(R.string.perms_builtin_title), getString(R.string.perms_builtin_sub),
                Prefs.guardBuiltin(this), on -> Prefs.setGuardBuiltin(this, on)));
        LinearLayout.LayoutParams op = inset(this);
        op.topMargin = dp(this, 14);
        body.addView(own, op);
        List<Guard.Rule> seen = Guard.rules(this, "seen");
        for (String[] l : new String[][]{{"ask", getString(R.string.perms_always_ask)}, {"allow", getString(R.string.perms_never_ask)}}) {
            final String list = l[0];
            body.addView(sectionLabel(this, l[1]), full());
            LinearLayout group = rowGroup(this, CARD, 16);
            body.addView(group, inset(this));
            for (final Guard.Rule r : Guard.rules(this, list)) {
                LinearLayout row = row(this);
                row.setPaddingRelative(dp(this, 16), dp(this, 4), dp(this, 4), dp(this, 4));
                row.addView(text(this, r.describe(), 15, TEXT), weight1());
                ImageButton x = iconButton(this, R.drawable.ms_close, getString(R.string.setup_remove) + ": " + r.describe(), MUTED);
                x.setOnClickListener(v -> {
                    Runnable remove = () -> {
                        List<Guard.Rule> rs = Guard.rules(this, list);
                        rs.removeIf(y -> y.label.equals(r.label) && java.util.Objects.equals(y.pkg, r.pkg));
                        Guard.saveRules(this, list, rs);
                        renderRules();
                    };
                    // (a button that asked won't any more: that gets a question, the other way round it doesn't)
                    if ("ask".equals(list)) confirmSheet(this, getString(R.string.perms_rule_remove_title), r.describe(),
                            getString(R.string.setup_remove), true, true, remove);
                    else remove.run();
                });
                row.addView(x, new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
                group.addView(row);
            }
            // add: type a button name, with suggestions from the buttons seen before
            LinearLayout add = row(this);
            add.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
            final AutoCompleteTextView et = new AutoCompleteTextView(this);
            Ui.caret(et);
            et.setHint(R.string.perms_add_hint);
            et.setHintTextColor(MUTED);
            et.setTextColor(TEXT);
            et.setTextSize(14);
            et.setSingleLine(true);
            et.setThreshold(1);
            et.setBackground(outlined(this, BG, 12, OUTLINE, 1));
            et.setMinHeight(dp(this, 44));
            et.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
            final List<String> labels = new ArrayList<>();
            final java.util.Map<String, Guard.Rule> bySuggestion = new java.util.HashMap<>();
            for (Guard.Rule r : seen) {
                String k = r.describe();
                if (bySuggestion.containsKey(k)) continue;
                labels.add(k);
                bySuggestion.put(k, r);
            }
            et.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, labels));
            final Guard.Rule[] picked = new Guard.Rule[1];
            et.setOnItemClickListener((parent, view, pos, id) -> picked[0] = bySuggestion.get(String.valueOf(parent.getItemAtPosition(pos))));
            add.addView(et, weight1());
            Button plus = button(this, getString(R.string.perms_add), true);
            LinearLayout.LayoutParams pl = wrap();
            pl.setMarginStart(dp(this, 8));
            add.addView(plus, pl);
            plus.setOnClickListener(v -> {
                String typed = et.getText().toString().trim();
                if (typed.isEmpty()) return;
                Guard.Rule r = picked[0] != null && picked[0].describe().equals(typed) ? picked[0] : new Guard.Rule(typed, null, null);
                Guard.addRule(this, list, r);
                renderRules();
            });
            group.addView(add);
        }
        if (!Edition.FULL && !Edition.MCP && !Edition.localScreen()) return; // (only taps in other apps are remembered)
        // buttons the agent tapped lately: one tap to put them on a list
        body.addView(sectionLabel(this, getString(R.string.perms_seen_title)), full());
        if (seen.isEmpty()) {
            body.addView(text(this, getString(R.string.perms_seen_empty), 14, TEXT2), gap(0));
            return;
        }
        LinearLayout tapped = rowGroup(this, CARD, 16);
        body.addView(tapped, inset(this));
        int n = 0;
        for (final Guard.Rule r : seen) {
            if (n++ >= 40) break;
            String now = Guard.listed(this, "allow", r.label, r.pkg) ? "allow" : Guard.listed(this, "ask", r.label, r.pkg) ? "ask" : "";
            LinearLayout row = row(this);
            row.setPaddingRelative(dp(this, 16), dp(this, 6), dp(this, 12), dp(this, 6));
            LinearLayout names = column(this);
            names.addView(single(text(this, r.label, 15, TEXT)));
            names.addView(single(text(this, r.app == null || r.app.isEmpty() ? r.pkg : r.app, 13, MUTED)));
            LinearLayout.LayoutParams np = weight1();
            np.setMarginEnd(dp(this, 10));
            row.addView(names, np);
            row.addView(compact(this, new String[][]{{"allow", getString(R.string.perms_never_ask)}, {"ask", getString(R.string.perms_ask)}}, now, m -> {
                Guard.addRule(this, m, r);
                renderRules();
            }));
            tapped.addView(row);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** A text of the page, 20dp from its sides. */
    private LinearLayout.LayoutParams gap(int dpv) {
        LinearLayout.LayoutParams p = full();
        p.setMargins(dp(this, 20), dp(this, dpv), dp(this, 20), 0);
        return p;
    }
}
