package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * What's left for the agent a chat is on, whichever it is: Claude Code's and Codex's windows (from their replies),
 * Copilot's and Antigravity's counts and an OpenRouter key's free requests (asked for, see FreeUsage). An Auto chat
 * follows the agent at work. The chat's ring shows the fullest count; a tap opens the sheet with every count.
 */
final class ChatUsage {
    private ChatUsage() {
    }

    /**
     * Whose usage the chat shows: "claude", "codex", "copilot", "agy" or "openrouter:<service id>"; null when its
     * agent says nothing about it (OpenCode's own free models, Grok, Pi, a paid API model).
     */
    static String key(Sessions.Session s) {
        if (s.auto) {
            String r = s.autoRoute;
            if ("agy".equals(r) || "copilot".equals(r)) return r;
            return r.startsWith("openrouter:") ? r : null;
        }
        if (Usage.reports(s.backend) || "copilot".equals(s.backend) || "agy".equals(s.backend) || "vibe".equals(s.backend))
            return s.backend;
        Providers.P p = Providers.of(s.model);
        return p != null && Connections.isOpenRouter(p) && Providers.model(s.model).endsWith(":free") ? "openrouter:" + p.id : null;
    }

    static List<FreeUsage.Gauge> gauges(Activity a, String key) {
        if (key == null) return new ArrayList<>();
        if (Usage.reports(key)) return Usage.gauges(a, key);
        if (key.startsWith("openrouter:")) return FreeUsage.openrouter(a, key.substring(11));
        return FreeUsage.gauges(a, key);
    }

    /** The fullest count (percent used), or -1 when none is known. */
    static int peak(Activity a, String key) {
        int max = -1;
        for (FreeUsage.Gauge g : gauges(a, key)) max = Math.max(max, g.used);
        return max;
    }

    /** "5-hour window: 38% left · Weekly window: 70% left", for the ring's description. */
    static String summary(Activity a, String key) {
        StringBuilder b = new StringBuilder();
        for (FreeUsage.Gauge g : gauges(a, key)) b.append(b.length() == 0 ? "" : " · ").append(g.text);
        return b.toString();
    }

    /** Copilot's, Antigravity's and OpenRouter's numbers are asked for; Claude Code's and Codex's come with replies. */
    static boolean asked(String key) {
        return key != null && !Usage.reports(key);
    }

    private static String name(Activity a, String key) {
        switch (key) {
            case "claude": return "Claude Code";
            case "codex": return "Codex";
            case "agy": return "Antigravity";
            case "copilot": return "GitHub Copilot";
            case "vibe": return "Mistral Vibe";
            default:
                Providers.P p = key.startsWith("openrouter:") ? Providers.find(key.substring(11)) : null;
                return a.getString(R.string.auto_route_service, p == null ? "OpenRouter" : p.name);
        }
    }

    private static long at(Activity a, String key) {
        if (Usage.reports(key)) return Usage.at(a, key);
        if (key.startsWith("openrouter:")) return Connections.balanceAt(key.substring(11));
        return FreeUsage.at(a);
    }

    /**
     * The sheet: a large ring with what's left of the fullest count, each count as a bar with its reset ("Resets in 2
     * hours (16:40)"), when the numbers are from, and in an Auto chat every agent of Auto's in the user's order.
     */
    static void sheet(Activity a, Sessions.Session s) {
        final String key = key(s);
        if (key == null) return;
        LinearLayout box = column(a);
        Dialog d = bottomSheet(a, box);
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            if (!d.isShowing() || a.isFinishing() || a.isDestroyed()) return;
            fill(a, s, key, box, fill[0]);
        };
        fill(a, s, key, box, fill[0]);
        d.show();
        if (asked(key)) FreeUsage.refresh(a, 60_000L, fill[0]); // (fresh numbers if the kept ones are over a minute old)
    }

    private static void fill(Activity a, Sessions.Session s, String key, LinearLayout box, Runnable again) {
        box.removeAllViews();
        List<FreeUsage.Gauge> all = gauges(a, key);
        int peak = -1;
        for (FreeUsage.Gauge g : all) peak = Math.max(peak, g.used);
        // the head: the big ring, the agent's name and what the ring stands for
        LinearLayout head = row(a);
        UsageGauge ring = new UsageGauge(a, 64, 6, a.getString(R.string.usage_left_word));
        ring.set(Math.max(0, peak));
        ring.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        head.addView(ring, new LinearLayout.LayoutParams(dp(a, 72), dp(a, 72)));
        LinearLayout names = column(a);
        names.setPaddingRelative(dp(a, 14), 0, dp(a, 8), 0);
        names.addView(title(a, name(a, key), 20));
        TextView sub = text(a, a.getString(all.size() > 1 ? R.string.usage_sheet_sub_many : R.string.usage_sheet_sub), 13, MUTED);
        sub.setPaddingRelative(0, dp(a, 2), 0, 0);
        names.addView(sub);
        head.addView(names, weight1());
        if (asked(key)) {
            ImageButton again2 = iconButton(a, R.drawable.ms_replay, a.getString(R.string.usage_refresh), MUTED);
            again2.setLayoutParams(new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
            again2.setOnClickListener(v -> {
                v.setEnabled(false);
                v.setAlpha(0.4f);
                FreeUsage.refresh(a, true, again);
                v.postDelayed(again, 4_000); // (OpenRouter's key check answers on its own)
            });
            head.addView(again2);
        }
        box.addView(head, full());
        // each count
        for (FreeUsage.Gauge g : all) {
            LinearLayout.LayoutParams gp = full();
            gp.topMargin = dp(a, 20);
            box.addView(bar(a, g, 15, 8), gp);
        }
        long at = at(a, key);
        if (at > 0) {
            String when = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString();
            TextView t = text(a, a.getString(asked(key) ? R.string.usage_updated : R.string.usage_updated_replies, when), 12, MUTED);
            LinearLayout.LayoutParams tp = full();
            tp.topMargin = dp(a, 18);
            box.addView(t, tp);
        }
        if (s.auto) autoList(a, s, key, box);
    }

    /** A count: its words, the bar, and when it resets. */
    static LinearLayout bar(Activity a, FreeUsage.Gauge g, int sp, int heightDp) {
        LinearLayout c = column(a);
        int used = Math.max(0, Math.min(100, g.used));
        c.addView(text(a, g.text, sp, TEXT));
        LinearLayout track = row(a);
        track.setBackground(rounded(a, CARD2, heightDp / 2 + 1));
        View fill = new View(a);
        fill.setBackground(rounded(a, UsageGauge.color(used), heightDp / 2 + 1));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(a, heightDp), used));
        track.addView(new View(a), new LinearLayout.LayoutParams(0, dp(a, heightDp), 100 - used));
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(a, heightDp));
        tp.topMargin = dp(a, 6);
        c.addView(track, tp);
        if (g.reset > 0) {
            String in = DateUtils.getRelativeTimeSpanString(g.reset, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString();
            TextView r = text(a, a.getString(R.string.usage_resets_line, in, FreeUsage.when(a, g.reset)), sp - 3, MUTED);
            r.setPaddingRelative(0, dp(a, 4), 0, 0);
            c.addView(r);
        }
        return c;
    }

    /** Auto's other agents, in the user's order: their counts, or that they don't say. */
    private static void autoList(Activity a, Sessions.Session s, String key, LinearLayout box) {
        List<AutoPlan.Route> routes = Auto.routes(a, s);
        List<String> seen = new ArrayList<>();
        TextView h = title(a, a.getString(R.string.usage_auto_heading), 14);
        LinearLayout.LayoutParams hp = full();
        hp.topMargin = dp(a, 26);
        box.addView(h, hp);
        for (AutoPlan.Route r : routes) {
            if (!r.ready || !r.on || seen.contains(r.group)) continue;
            seen.add(r.group);
            String k = "openrouter".equals(r.group) && Providers.of(r.model) != null ? "openrouter:" + Providers.of(r.model).id
                    : r.group;
            if (k.equals(key)) continue; // (the agent at work is the one above)
            LinearLayout item = column(a);
            item.setBackground(rounded(a, CARD2, 14));
            item.setPaddingRelative(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
            LinearLayout top = row(a);
            top.addView(title(a, Auto.groupName(a, r.group, routes), 14), weight1());
            item.addView(top);
            List<FreeUsage.Gauge> gs = "opencode".equals(k) || "grok".equals(k) ? new ArrayList<>() : gauges(a, k);
            if (gs.isEmpty()) {
                TextView n = text(a, a.getString(R.string.usage_not_said), 12, MUTED);
                n.setPaddingRelative(0, dp(a, 3), 0, 0);
                item.addView(n);
            }
            for (FreeUsage.Gauge g : gs) {
                LinearLayout.LayoutParams gp = full();
                gp.topMargin = dp(a, 8);
                item.addView(bar(a, g, 13, 5), gp);
            }
            LinearLayout.LayoutParams ip = full();
            ip.topMargin = dp(a, 8);
            box.addView(item, ip);
        }
    }
}
