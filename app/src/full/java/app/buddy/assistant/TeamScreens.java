package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static app.buddy.assistant.Ui.*;

/**
 * The team panel's Screens tab: every member's hidden screen live, as many as fit (one large, two tall, three or four
 * to a row, with filters past six), the ones that wait for the user first; a tap watches one large (look only: the
 * agent isn't disturbed), from where the user can take the app over (TakeOver) or open its chat.
 */
final class TeamScreens {
    private TeamScreens() {
    }

    /** Per team chat: the tab shown last ("screens" or "members"), and the filter of a long list. */
    static final Map<String, String> TAB = new ConcurrentHashMap<>();
    private static final Map<String, String> FILTER = new ConcurrentHashMap<>();

    private static final Map<String, Bitmap> PICS = new ConcurrentHashMap<>();
    /** Per member, every picture of it on view (the watch sheet and the panel behind it both show one). */
    private static final Map<String, java.util.Set<ImageView>> VIEWS = new ConcurrentHashMap<>();
    private static final Map<String, Long> AT = new ConcurrentHashMap<>();
    private static final Set<String> LOADING = ConcurrentHashMap.newKeySet();

    /** A member with a hidden screen (or whose app the user has now). */
    static final class One {
        final Team.Member m;
        final Sessions.Session h;
        final int color;

        One(Team.Member m, Sessions.Session h, int color) {
            this.m = m;
            this.h = h;
            this.color = color;
        }

        boolean needs() {
            return TakeOver.active(h.id) || BuddyCore.cardWaiting(h.id);
        }
    }

    static List<One> withScreens(Context c, ChatHub hub, Sessions.Session ses) {
        List<One> l = new ArrayList<>();
        Team t = ses.team;
        if (t == null) return l;
        for (Team.Member m : t.members) {
            Sessions.Session h = Team.session(hub, ses.id, m.id);
            if (h == null) continue;
            // a hidden screen, or a page in the background browser (a member that only browses has no app to show)
            boolean screen = h.background && (Background.displayOf(h.id) != Display.DEFAULT_DISPLAY || TakeOver.active(h.id));
            if (!screen && !browsing(h.id)) continue;
            l.add(new One(m, h, Team.color(c, m.color)));
        }
        // the ones that wait for the user first, then the working ones, then the rest (each in the team's order)
        List<One> out = new ArrayList<>();
        for (One o : l) if (o.needs()) out.add(o);
        for (One o : l) if (!o.needs() && o.h.running) out.add(o);
        for (One o : l) if (!o.needs() && !o.h.running) out.add(o);
        return out;
    }

    /** One member's screen picture: the last one at once, a fresh one in the background (every 1.5 s at most). */
    static ImageView picture(Context c, Sessions.Session h, int widthPx) {
        final ImageView pic = new ImageView(c);
        pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pic.setBackground(rounded(c, BG, 10));
        pic.setClipToOutline(true);
        pic.setContentDescription(c.getString(R.string.background_preview));
        Bitmap had = PICS.get(h.id);
        if (had != null) pic.setImageBitmap(had);
        final String id = h.id;
        java.util.Set<ImageView> on = VIEWS.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet());
        on.removeIf(v -> !v.isAttachedToWindow()); // (drawn anew: the old ones are off the screen; this one comes next)
        on.add(pic);
        Long at = AT.get(id);
        long now = SystemClock.elapsedRealtime();
        // no app on its hidden screen (none, or left empty) but a page in the background browser: that page, live
        if (!Background.hasApp(id) && !TakeOver.active(id) && browsing(id)) {
            castFrom(c.getApplicationContext(), id);
            return pic;
        }
        if ((at == null || now - at > 1500) && LOADING.add(id)) {
            AT.put(id, now);
            final Context app = c.getApplicationContext();
            final int w = Math.max(160, Math.min(widthPx, 720));
            new Thread(() -> {
                try {
                    byte[] jpg = Background.frame(app, id, w, 70);
                    final Bitmap b = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    if (b == null) return;
                    PICS.put(id, b);
                    java.util.Set<ImageView> into = VIEWS.get(id);
                    // (only to pictures on the screen: a detached view keeps what's posted to it, and its frame, for good)
                    if (into != null) for (ImageView v : into) if (v.isAttachedToWindow()) v.post(() -> v.setImageBitmap(b));
                } finally {
                    LOADING.remove(id);
                }
            }, "team-screen").start();
        }
        return pic;
    }

    /** Its page in the background browser is there to show. */
    static boolean browsing(String chat) {
        return Browser.running() && Browser.hasTab(Browser.key(chat));
    }

    /** Members whose browser page is being shown, with what receives its frames. */
    private static final Map<String, Browser.Frames> CASTS = new ConcurrentHashMap<>();

    /** The page's frames, as the member's picture, for as long as the panel is open (forget() stops them). */
    private static void castFrom(Context app, String id) {
        if (CASTS.containsKey(id)) return;
        final long[] last = {0};
        Browser.Frames sink = (b, w, h) -> {
            long now = SystemClock.elapsedRealtime();
            if (b == null || now - last[0] < 700) return; // (a screencast sends many: a tile needs about one a second)
            last[0] = now;
            if (Background.hasApp(id)) return; // (an app on its hidden screen came back: that is its picture)
            PICS.put(id, b);
            java.util.Set<ImageView> into = VIEWS.get(id);
            if (into != null) for (ImageView v : into) if (v.isAttachedToWindow()) v.post(() -> v.setImageBitmap(b));
        };
        CASTS.put(id, sink);
        Browser.watch(app, Browser.key(id), sink);
    }

    static void forget() {
        VIEWS.clear();
        for (Map.Entry<String, Browser.Frames> e : CASTS.entrySet()) Browser.unwatch(Browser.key(e.getKey()), e.getValue());
        CASTS.clear();
        // pictures of members that no longer exist go too (the others stay, to show at once next time)
        Sessions sessions = ChatHub.get(BuddyApp.context()).sessions;
        PICS.keySet().removeIf(id -> sessions.find(id) == null);
        AT.keySet().removeIf(id -> !PICS.containsKey(id));
    }

    private static float ratio(Context c) {
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return dm.heightPixels / (float) Math.max(1, dm.widthPixels);
    }

    private static TextView badge(Context c, String s, int fill, int ink) {
        TextView b = text(c, s, 10, ink);
        b.setTypeface(sans(c, 600));
        b.setBackground(rounded(c, fill, 6));
        b.setPaddingRelative(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
        return b;
    }

    /**
     * The tab's content into box. open: a member's chat; watch: the large view of one. True while something on it is
     * live (the panel draws it again every few seconds).
     */
    static boolean build(final Activity a, final ChatHub hub, final Sessions.Session ses, LinearLayout box,
                         final java.util.function.Consumer<Sessions.Session> open, final Runnable redraw) {
        List<One> all = withScreens(a, hub, ses);
        if (all.isEmpty()) {
            TextView none = text(a, a.getString(R.string.team_screens_none), 14, MUTED);
            none.setPaddingRelative(0, dp(a, 18), 0, dp(a, 8));
            box.addView(none);
            others(a, hub, ses, box, all, open);
            return false;
        }
        List<One> shown = all;
        int n = all.size();
        if (n >= 7) { // filters: All, Working, Needs you
            String f = FILTER.containsKey(ses.id) ? FILTER.get(ses.id) : "all";
            int working = 0, needs = 0;
            for (One o : all) {
                if (o.h.running) working++;
                if (o.needs()) needs++;
            }
            LinearLayout chips = row(a);
            String[][] fs = {{"all", a.getString(R.string.team_filter_all, n)},
                    {"working", a.getString(R.string.team_filter_working, working)},
                    {"needs", a.getString(R.string.team_filter_needs, needs)}};
            for (String[] x : fs) {
                boolean on = x[0].equals(f);
                TextView chip = text(a, x[1], 13, on ? ON_ACCENT : TEXT);
                chip.setTypeface(sans(a, 600));
                chip.setGravity(Gravity.CENTER);
                chip.setBackground(rounded(a, on ? ACCENT : CARD2, 22));
                chip.setPaddingRelative(dp(a, 14), 0, dp(a, 14), 0);
                chip.setMinHeight(dp(a, 44));
                chip.setOnClickListener(v -> {
                    FILTER.put(ses.id, x[0]);
                    redraw.run();
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44));
                cp.setMarginEnd(dp(a, 8));
                chips.addView(chip, cp);
            }
            LinearLayout.LayoutParams chp = full();
            chp.topMargin = dp(a, 12);
            box.addView(chips, chp);
            shown = new ArrayList<>();
            for (One o : all) if ("all".equals(f) || ("working".equals(f) && o.h.running) || ("needs".equals(f) && o.needs())) shown.add(o);
        }
        int cols = n == 1 ? 1 : n == 2 ? 2 : n <= 6 ? 3 : 4;
        android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
        int gap = dp(a, cols >= 4 ? 8 : 10);
        int avail = Math.min(dm.widthPixels, dp(a, 600)) - dp(a, 40);
        int w = (avail - gap * (cols - 1)) / cols;
        int h = Math.round(w * ratio(a));
        if (n == 1) { // one large, but leave room for its buttons
            h = Math.min(h, Math.round(dm.heightPixels * 0.5f));
            w = Math.round(h / ratio(a));
        }
        LinearLayout grid = column(a);
        LinearLayout line = null;
        for (int i = 0; i < shown.size(); i++) {
            if (i % cols == 0) {
                line = row(a);
                line.setGravity(n == 1 ? Gravity.CENTER_HORIZONTAL : Gravity.START);
                LinearLayout.LayoutParams lp = full();
                lp.topMargin = dp(a, 12);
                grid.addView(line, lp);
            }
            final One o = shown.get(i);
            final int index = all.indexOf(o);
            final List<One> list = all;
            View tile = tile(a, o, w, h, cols, () -> watch(a, hub, ses, list, index, open));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(n == 1 ? w : 0, LinearLayout.LayoutParams.WRAP_CONTENT, n == 1 ? 0 : 1);
            if (i % cols != 0) tp.setMarginStart(gap);
            line.addView(tile, tp);
        }
        // a row not full keeps its tiles at their size
        if (line != null && n > 1) for (int k = shown.size() % cols; k != 0 && k < cols; k++) {
            View fill = new View(a);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, 1, 1);
            fp.setMarginStart(gap);
            line.addView(fill, fp);
        }
        box.addView(grid, full());
        if (n == 1) buttons(a, hub, ses, all.get(0), box, open, null);
        others(a, hub, ses, box, all, open);
        TextView hint = text(a, a.getString(R.string.team_watch_hint), 13, MUTED);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hp = full();
        hp.topMargin = dp(a, 12);
        box.addView(hint, hp);
        return true;
    }

    private static View tile(Activity a, One o, int w, int h, int cols, Runnable onTap) {
        LinearLayout t = column(a);
        FrameLayout frame = new FrameLayout(a);
        boolean needs = o.needs(), taken = TakeOver.active(o.h.id);
        frame.setBackground(outlined(a, BG, cols >= 4 ? 10 : 14, needs ? 0xFFFFB546 : o.h.running ? o.color : CARD2, 2));
        frame.setPadding(dp(a, 2), dp(a, 2), dp(a, 2), dp(a, 2));
        ImageView pic = picture(a, o.h, w * 2);
        if (!o.h.running && !needs) pic.setAlpha(0.7f);
        frame.addView(pic, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        String label = taken ? a.getString(R.string.team_screen_yours) : needs ? a.getString(R.string.team_needs_you)
                : o.h.running ? a.getString(R.string.team_screen_live) : a.getString(R.string.team_screen_done);
        TextView b = needs ? badge(a, label, 0xFFFFB546, 0xFF2A1B00) : badge(a, label, o.h.running ? 0xFF1A1714 : 0xFFFFFFFF,
                o.h.running ? 0xFFFFFFFF : 0xFF1A1714);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                needs && cols >= 4 ? Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL : Gravity.TOP | Gravity.START);
        bp.setMargins(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5));
        frame.addView(b, bp);
        t.addView(frame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h));
        LinearLayout nm = row(a);
        nm.setGravity(Gravity.CENTER_VERTICAL);
        nm.addView(TeamUi.avatar(a, o.m.id, o.m.name, o.color, cols >= 4 ? 16 : 18));
        TextView name = single(text(a, o.m.name, cols >= 4 ? 11 : 13, TEXT));
        name.setTypeface(sans(a, 600));
        name.setPaddingRelative(dp(a, 5), 0, 0, 0);
        nm.addView(name, weight1());
        LinearLayout.LayoutParams np = full();
        np.topMargin = dp(a, 5);
        t.addView(nm, np);
        if (cols <= 3) {
            String step = o.h.running ? o.h.status : o.h.lastReply;
            if (step != null && !step.trim().isEmpty()) {
                TextView s = text(a, ChatHub.clip(step.trim(), 120).replace('\n', ' '), 11, MUTED);
                s.setMaxLines(cols == 1 ? 1 : 2);
                s.setEllipsize(android.text.TextUtils.TruncateAt.END);
                t.addView(s);
            }
        }
        t.setForeground(a.getDrawable(ripple(a, false)));
        t.setOnClickListener(v -> onTap.run());
        t.setContentDescription(a.getString(R.string.team_watch_of, o.m.name) + ", " + label);
        return t;
    }

    /** Take over (or Give it back) and Open its chat, under one member's large screen. */
    private static void buttons(final Activity a, final ChatHub hub, final Sessions.Session ses, final One o, LinearLayout box,
                                final java.util.function.Consumer<Sessions.Session> open, final Runnable after) {
        LinearLayout r = row(a);
        Button chat = button(a, a.getString(R.string.team_open_its_chat), false);
        chat.setOnClickListener(v -> {
            if (after != null) after.run();
            open.accept(o.h);
        });
        final boolean taken = TakeOver.active(o.h.id);
        Button take = button(a, a.getString(taken ? R.string.takeover_give_back : R.string.team_take_over), true);
        take.setEnabled(!TakeOver.BUSY.contains(o.h.id)); // (the view is drawn again while a move still runs)
        // (a member only in the background browser has no app to hand over: its page is only watched)
        if (!taken && !Background.hasApp(o.h.id)) take.setVisibility(android.view.View.GONE);
        take.setOnClickListener(v -> {
            BuddyService svc = BuddyService.get();
            if (svc == null) return;
            take.setEnabled(false);
            new Thread(() -> {
                String err = taken ? TakeOver.giveBack(svc, o.h.id, null) : TakeOver.take(svc, o.h.id);
                a.runOnUiThread(() -> { // (not the button's post: the view is drawn anew meanwhile, and a gone view's never runs)
                    take.setEnabled(true);
                    if (err != null) android.widget.Toast.makeText(a, err, android.widget.Toast.LENGTH_LONG).show();
                    else if (after != null) after.run();
                });
            }, "team-take").start();
        });
        r.addView(chat, new LinearLayout.LayoutParams(0, dp(a, 52), 1));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, dp(a, 52), 1);
        tp.setMarginStart(dp(a, 10));
        r.addView(take, tp);
        LinearLayout.LayoutParams rp = full();
        rp.topMargin = dp(a, 12);
        box.addView(r, rp);
    }

    /** The leader and the members without a screen, a line each. */
    private static void others(Activity a, ChatHub hub, Sessions.Session ses, LinearLayout box, List<One> screens,
                               java.util.function.Consumer<Sessions.Session> open) {
        Team t = ses.team;
        if (t == null) return;
        List<View> rows = new ArrayList<>();
        String leadState = ses.running ? a.getString(Team.waits(hub, ses) ? R.string.team_waiting : R.string.helper_working)
                : a.getString(R.string.team_ready);
        rows.add(line(a, Team.LEADER, a.getString(R.string.team_leader), Team.leaderColor(a), leadState, null));
        for (Team.Member m : t.members) {
            boolean has = false;
            for (One o : screens) has |= o.m == m;
            if (has) continue;
            final Sessions.Session h = Team.session(hub, ses.id, m.id);
            rows.add(line(a, m.id, m.name, Team.color(a, m.color), TeamUi.state(a, h), h == null ? null : () -> open.accept(h)));
        }
        TextView head = text(a, a.getString(R.string.team_without_screen).toUpperCase(java.util.Locale.getDefault()), 11, MUTED);
        head.setTypeface(sans(a, 600));
        head.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams hp = full();
        hp.topMargin = dp(a, 16);
        box.addView(head, hp);
        LinearLayout card = column(a);
        card.setBackground(rounded(a, CARD2, 14));
        card.setPaddingRelative(dp(a, 12), dp(a, 2), dp(a, 12), dp(a, 2));
        for (View v : rows) card.addView(v, full());
        LinearLayout.LayoutParams cp = full();
        cp.topMargin = dp(a, 6);
        box.addView(card, cp);
    }

    private static View line(Activity a, String id, String name, int color, String state, Runnable onTap) {
        LinearLayout r = row(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(a, 44));
        r.addView(TeamUi.avatar(a, id, name, color, 22));
        TextView n = single(text(a, name, 14, TEXT));
        n.setTypeface(sans(a, 600));
        n.setPaddingRelative(dp(a, 10), 0, dp(a, 8), 0);
        r.addView(n, weight1());
        r.addView(single(text(a, state, 13, MUTED)));
        if (onTap != null) {
            r.setForeground(a.getDrawable(ripple(a, false)));
            r.setOnClickListener(v -> onTap.run());
        }
        return r;
    }

    // ------------------------------------------------------------------ watching one

    /** One member's screen, large and live, with arrows to the next; look only. */
    static void watch(final Activity a, final ChatHub hub, final Sessions.Session ses, final List<One> list, final int start,
                      final java.util.function.Consumer<Sessions.Session> open) {
        if (list.isEmpty()) return;
        final LinearLayout box = column(a);
        final Dialog d = bottomSheet(a, box);
        final int[] at = {Math.max(0, Math.min(start, list.size() - 1))};
        final Handler tick = new Handler(Looper.getMainLooper());
        final Runnable[] draw = new Runnable[1];
        draw[0] = () -> {
            if (!d.isShowing() && box.getChildCount() > 0) return;
            box.removeAllViews();
            final One o = list.get(at[0]);
            LinearLayout head = row(a);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(TeamUi.avatar(a, o.m.id, o.m.name, o.color, 28));
            LinearLayout who = column(a);
            who.setPaddingRelative(dp(a, 10), 0, dp(a, 8), 0);
            TextView nm = single(text(a, o.m.name, 16, o.color));
            nm.setTypeface(sans(a, 700));
            who.addView(nm);
            who.addView(single(text(a, o.m.shown(ses, o.h), 12, MUTED)));
            head.addView(who, weight1());
            head.addView(single(text(a, TeamUi.state(a, o.h), 13, TEXT)));
            box.addView(head, full());
            LinearLayout mid = row(a);
            mid.setGravity(Gravity.CENTER);
            android.util.DisplayMetrics dm = a.getResources().getDisplayMetrics();
            int ph = Math.round(dm.heightPixels * 0.55f), pw = Math.round(ph / ratio(a));
            if (list.size() > 1) mid.addView(arrow(a, false, () -> {
                at[0] = (at[0] - 1 + list.size()) % list.size();
                draw[0].run();
            }));
            FrameLayout frame = new FrameLayout(a);
            frame.setBackground(outlined(a, BG, 20, TakeOver.active(o.h.id) || o.needs() ? 0xFFFFB546 : o.color, 3));
            frame.setPadding(dp(a, 3), dp(a, 3), dp(a, 3), dp(a, 3));
            frame.addView(picture(a, o.h, pw), new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(pw, ph);
            fp.setMargins(dp(a, 10), 0, dp(a, 10), 0);
            mid.addView(frame, fp);
            if (list.size() > 1) mid.addView(arrow(a, true, () -> {
                at[0] = (at[0] + 1) % list.size();
                draw[0].run();
            }));
            LinearLayout.LayoutParams mp = full();
            mp.topMargin = dp(a, 12);
            box.addView(mid, mp);
            String step = o.h.running ? o.h.status : o.h.lastReply;
            if (step != null && !step.trim().isEmpty()) {
                TextView now = text(a, ChatHub.clip(step.trim(), 300), 14, TEXT);
                now.setMaxLines(3);
                now.setEllipsize(android.text.TextUtils.TruncateAt.END);
                now.setBackground(rounded(a, CARD2, 14));
                now.setPaddingRelative(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 10));
                LinearLayout.LayoutParams np = full();
                np.topMargin = dp(a, 12);
                box.addView(now, np);
            }
            TextView only = text(a, a.getString(TakeOver.active(o.h.id) ? R.string.team_screen_on_yours : R.string.team_watch_only), 13, MUTED);
            only.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams op = full();
            op.topMargin = dp(a, 10);
            box.addView(only, op);
            buttons(a, hub, ses, o, box, s -> {
                d.dismiss();
                open.accept(s);
            }, d::dismiss);
            tick.removeCallbacksAndMessages(null);
            tick.postDelayed(draw[0], 1500);
        };
        d.setOnDismissListener(x -> tick.removeCallbacksAndMessages(null));
        draw[0].run();
        d.show();
    }

    private static View arrow(Activity a, boolean next, Runnable go) {
        FrameLayout f = new FrameLayout(a);
        f.setBackground(rounded(a, CARD2, 22));
        ImageView i = icon(a, R.drawable.ms_chevron_right, TEXT, 20);
        if (next == rtl(a)) i.setRotation(180); // (it points right: back in a layout from the left, on in one from the right)
        f.addView(i, new FrameLayout.LayoutParams(dp(a, 20), dp(a, 20), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
        f.setForeground(a.getDrawable(ripple(a, true)));
        f.setContentDescription(a.getString(next ? R.string.team_next_screen : R.string.team_previous_screen));
        f.setOnClickListener(v -> go.run());
        return f;
    }
}
