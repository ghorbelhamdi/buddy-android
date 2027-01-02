package app.buddy.assistant;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → Apps that need Buddy off: the apps the user picks, and how Buddy comes back after one on this phone (Aside).
 * None is picked beforehand: an app picked for nothing loses what the user typed in it when it is opened again. Only the
 * user decides here, never an agent.
 */
public class AsideActivity extends Screen {
    private LinearLayout body;

    /** An installed app, loaded off the main thread (labels and icons are slow). */
    private static final class App {
        String pkg, label;
        Drawable icon;
        /** It looks like a bank's or a payment app. */
        boolean money;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.aside_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());
        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(0, dp(this, 4), 0, dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    /** Whether the page says that Buddy is off for an app now. */
    private boolean away;

    /** Buddy went or came back while the page is open. */
    void refresh() {
        if (away != Aside.active()) render();
    }

    private void render() {
        body.removeAllViews();
        away = Aside.active();
        if (away) { // (they came from the notice, say)
            LinearLayout now = group(this);
            now.setPaddingRelative(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 16));
            now.addView(title(this, getString(R.string.aside_notice, Aside.label()), 15), full());
            Button on = button(this, getString(R.string.aside_on), true);
            on.setOnClickListener(v -> {
                on.setEnabled(false);
                PhoneControl.set(this, true);
            });
            LinearLayout.LayoutParams p = full();
            p.topMargin = dp(this, 12);
            now.addView(on, p);
            body.addView(now, inset(this));
        }
        body.addView(text(this, getString(R.string.aside_intro), 14, TEXT), gap(8));
        final TextView way = text(this, "", 14, TEXT2);
        body.addView(way, gap(12));
        body.addView(text(this, getString(R.string.aside_hint), 13, MUTED), gap(12));
        final LinearLayout list = column(this);
        body.addView(list, full());
        list.addView(spinner(this, 28), gap(24));
        new Thread(() -> { // (the helper is asked, and icons take a while)
            final AsideRules.Way back = Aside.wayNow(this);
            final boolean helper = Background.alive(this);
            final List<App> apps = loadApps();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                way.setText(wayText(back, helper));
                list.removeAllViews();
                times(list, back);
                fill(list, apps);
                debugging(list, AsideRules.debugging(Aside.self(this), Build.VERSION.SDK_INT, helper));
            });
        }, "aside-apps").start();
    }

    /** How Buddy comes back, and what stays on beside it: that too can be why an app still refuses. */
    private String wayText(AsideRules.Way back, boolean helper) {
        String s = getString(back == AsideRules.Way.BY_ITSELF ? R.string.aside_way_itself : back == AsideRules.Way.WHEN_DARK
                ? R.string.aside_way_dark : R.string.aside_way_hand);
        int others = 0;
        boolean mcp = false;
        for (AccessibilityServiceInfo i : Aside.on(this)) {
            String pkg = i.getResolveInfo().serviceInfo.packageName;
            if (!Ids.ours(pkg)) others++;
            else mcp |= !pkg.equals(getPackageName());
        }
        if (mcp && !helper) s += "\n\n" + getString(R.string.aside_mcp);
        if (mcp) s += "\n\n" + getString(R.string.aside_mcp_list);
        return others == 0 ? s : s + "\n\n" + getString(R.string.aside_others, others);
    }

    private List<App> loadApps() {
        PackageManager pm = getPackageManager();
        Set<String> seen = new HashSet<>(); // (once each, and not what Buddy can't step aside for: the phone's own parts)
        for (Intent own : new Intent[]{new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                new Intent(android.provider.Settings.ACTION_SETTINGS)}) {
            for (ResolveInfo r : pm.queryIntentActivities(own, 0)) seen.add(r.activityInfo.packageName);
        }
        seen.add(Guard.SYSTEM_UI);
        List<App> out = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String pkg = r.activityInfo.packageName;
            if (Ids.ours(pkg) || !seen.add(pkg)) continue;
            App a = new App();
            a.pkg = pkg;
            a.label = String.valueOf(r.loadLabel(pm));
            a.icon = r.loadIcon(pm);
            a.money = Guard.moneyApp(this, pkg);
            out.add(a);
        }
        out.sort((x, y) -> x.label.compareToIgnoreCase(y.label));
        return out;
    }

    /** The apps picked, then those that look like a bank's, then the rest. A switch leaves its row where it is. */
    private void fill(LinearLayout list, List<App> apps) {
        Set<String> picked = Prefs.asideApps(this);
        int[] headings = {R.string.aside_picked, R.string.aside_money, R.string.aside_rest};
        for (int i = 0; i < headings.length; i++) {
            LinearLayout g = rowGroup(this, CARD, 66);
            for (App a : apps) {
                boolean on = picked.contains(a.pkg);
                if (i != (on ? 0 : a.money ? 1 : 2)) continue;
                ImageView icon = new ImageView(this);
                icon.setImageDrawable(a.icon);
                icon.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 36), dp(this, 36)));
                g.addView(lead(switchRow(this, a.label, null, on, now -> Prefs.setAsideApp(this, a.pkg, now)), icon));
            }
            if (g.getChildCount() == 0) continue;
            list.addView(sectionLabel(this, getString(headings[i])), full());
            list.addView(g, inset(this));
        }
    }

    /** When Buddy comes back, each time the user's own. Where only a dark screen brings it back, only that one. */
    private void times(LinearLayout list, AsideRules.Way back) {
        if (back == AsideRules.Way.BY_HAND) return;
        LinearLayout g = rowGroup(this, CARD, 16);
        if (back == AsideRules.Way.BY_ITSELF) {
            time(g, R.string.aside_back_left, getString(R.string.aside_back_left_sub), "aside_left", Prefs.asideLeft(this));
            time(g, R.string.aside_back_closed, null, "aside_closed", Prefs.asideClosed(this));
        }
        time(g, R.string.aside_back_dark, null, "aside_dark", Prefs.asideDark(this));
        list.addView(sectionLabel(this, getString(R.string.aside_back)), full());
        list.addView(g, inset(this));
    }

    private void time(LinearLayout g, int title, String sub, String key, int seconds) {
        g.addView(linkRow(this, getString(title), sub, seconds == 0 ? getString(R.string.aside_at_once) : seconds % 60 == 0
                ? getString(R.string.rules_minutes, seconds / 60) : getString(R.string.rules_seconds, seconds), v -> timeSheet(title, key, seconds)));
    }

    /** Any time up to an hour: a number, in seconds or minutes. */
    private void timeSheet(int title, String key, int seconds) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(title), 18));
        c.addView(text(this, getString(R.string.aside_back_info), 13, MUTED), topGap(6));
        EditText n = new EditText(this);
        caret(n);
        n.setTextColor(TEXT);
        n.setTextSize(16);
        n.setSingleLine(true);
        n.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        n.setPaddingRelative(dp(this, 14), dp(this, 12), dp(this, 14), dp(this, 12));
        n.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        n.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        boolean minutes = seconds >= 60 && seconds % 60 == 0;
        n.setText(String.valueOf(minutes ? seconds / 60 : seconds));
        n.setSelection(n.length());
        c.addView(n, topGap(12));
        RadioGroup unit = new RadioGroup(this);
        unit.setOrientation(RadioGroup.HORIZONTAL);
        for (int u : new int[]{1, 60}) {
            RadioButton b = new RadioButton(this);
            b.setId(u);
            b.setText(u == 1 ? R.string.aside_unit_seconds : R.string.aside_unit_minutes);
            b.setTextColor(TEXT);
            b.setPaddingRelative(dp(this, 4), 0, dp(this, 20), 0);
            b.setMinHeight(dp(this, 48));
            unit.addView(b);
        }
        unit.check(minutes ? 60 : 1);
        c.addView(unit, topGap(8));
        Button apply = button(this, getString(R.string.setup_apply), true);
        c.addView(apply, topGap(12));
        final android.app.Dialog d = bottomSheet(this, c);
        apply.setOnClickListener(v -> {
            String s = n.getText().toString();
            if (s.isEmpty()) return;
            Prefs.setAsideSeconds(this, key, Integer.parseInt(s) * unit.getCheckedRadioButtonId());
            d.dismiss();
            render();
        });
        d.show();
    }

    private LinearLayout.LayoutParams topGap(int top) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, top);
        return p;
    }

    /** USB debugging: a switch where Buddy can surely switch it on again, else why there is none. */
    private void debugging(LinearLayout list, boolean can) {
        list.addView(sectionLabel(this, getString(R.string.aside_still)), full());
        if (!can) {
            list.addView(text(this, getString(R.string.aside_debug_cant), 13, MUTED), gap(0));
            return;
        }
        LinearLayout g = rowGroup(this, CARD, 16);
        g.addView(switchRow(this, getString(R.string.aside_debug), getString(R.string.aside_debug_info), Prefs.asideDebugging(this),
                on -> Prefs.setAsideDebugging(this, on)));
        list.addView(g, inset(this));
    }

    /** A text of the page. */
    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = full();
        p.setMargins(dp(this, 20), dp(this, top), dp(this, 20), 0);
        return p;
    }

    /** Its row in Settings, under the Phone control switch. */
    static View settingsRow(Activity a) {
        int n = Prefs.asideApps(a).size();
        return linkRow(a, a.getString(R.string.aside_title), Aside.active() ? a.getString(R.string.aside_notice, Aside.label())
                : a.getString(R.string.aside_row), n == 0 ? null : String.valueOf(n), v -> a.startActivity(new Intent(a, AsideActivity.class)));
    }
}
