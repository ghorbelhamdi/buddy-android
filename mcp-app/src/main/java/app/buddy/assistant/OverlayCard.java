package app.buddy.assistant;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * What a card of Buddy MCP looks like (view), and the window that has it, or the pill, over the app in front. The window is
 * only as big as what it shows, never the whole screen: some phones take a full-screen overlay for an attack. Only the
 * user's own fingers count there: not a tap of an accessibility service, and none while something lies over it.
 */
final class OverlayCard {
    /** MotionEvent.FLAG_IS_ACCESSIBILITY_EVENT (hidden): an accessibility service made this touch (as AutoPause reads it). */
    static final int FLAG_FROM_ACCESSIBILITY = 0x800;
    private static final int MARGIN = 12, FROM_EDGE = 20, MAX_WIDTH = 480;

    private final ScreenService svc;
    private final WindowManager wm;
    private Root view;
    private WindowManager.LayoutParams lp;
    private boolean passing;

    OverlayCard(ScreenService svc) {
        this.svc = svc;
        wm = svc.getSystemService(WindowManager.class);
    }

    boolean up() {
        return view != null;
    }

    /** Puts v on the screen, below its top edge or above its bottom one, instead of what was here. False when Android doesn't let it. */
    boolean show(Root v, boolean top) {
        hide();
        int width = Math.min(wm.getCurrentWindowMetrics().getBounds().width() - 2 * dp(svc, MARGIN), dp(svc, MAX_WIDTH));
        lp = new WindowManager.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(svc, FROM_EDGE);
        lp.setTitle("Buddy MCP");
        view = v;
        applyPassing();
        try {
            wm.addView(v, lp);
            return true;
        } catch (RuntimeException e) {
            view = null;
            return false;
        }
    }

    void hide() {
        if (view == null) return;
        try {
            wm.removeViewImmediate(view);
        } catch (RuntimeException ignored) { // (gone with the service)
        }
        view = null;
    }

    /** While Buddy MCP itself touches the screen or takes its picture: out of sight, and touches go to what is under it. */
    void passThrough(boolean on) {
        passing = on;
        if (view == null) return;
        applyPassing();
        try {
            wm.updateViewLayout(view, lp);
        } catch (RuntimeException ignored) {
        }
    }

    private void applyPassing() {
        view.setVisibility(passing ? View.INVISIBLE : View.VISIBLE);
        if (passing) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    }

    /** The outermost view of a card or the pill, over another app or in Buddy MCP's own screen. */
    static final class Root extends FrameLayout {
        /** The screen turned, or its colours or language changed: it is made again. */
        private final Runnable remake;

        Root(Context c, Runnable remake) {
            super(c);
            this.remake = remake;
            setFilterTouchesWhenObscured(true);
            protect(this);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            return (e.getFlags() & FLAG_FROM_ACCESSIBILITY) != 0 || super.dispatchTouchEvent(e);
        }

        /** At most a little over half the screen: the text scrolls, the buttons stay in sight. */
        @Override
        protected void onMeasure(int w, int h) {
            int most = Math.round(getResources().getDisplayMetrics().heightPixels * 0.6f);
            int given = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? most : Math.min(most, MeasureSpec.getSize(h));
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(given, MeasureSpec.AT_MOST));
        }

        @Override
        protected void onConfigurationChanged(Configuration now) {
            super.onConfigurationChanged(now);
            post(remake); // (not in the middle of its own layout)
        }
    }

    // ------------------------------------------------------------------ the card

    /** The card for w; what the user taps goes to cards (main thread). */
    static Root view(Context c, McpCards.Waiting w, McpCards cards) {
        Root root = new Root(c, cards::remake);
        root.setAccessibilityPaneTitle(w.title); // (a screen reader says that it came)
        LinearLayout box = column(c);
        box.setPaddingRelative(dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 20));
        box.setBackground(rounded(c, CARD, 28));

        LinearLayout who = row(c);
        who.addView(appIcon(c, McpScreenHost.clientPackage(c, w.call), 24));
        TextView name = line(c, McpScreenHost.caller(w.call), 14, 20, 400, MUTED);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPaddingRelative(dp(c, 10), 0, 0, 0);
        who.addView(name, weight1());
        box.addView(who, full());

        TextView title = line(c, w.title, 20, 27, 600, TEXT);
        title.setMaxLines(4);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setAccessibilityHeading(true);
        box.addView(title, below(c, 14));
        if (w.question != null) box.addView(line(c, w.question, 15, 22, 400, TEXT2), below(c, 4));

        if (w.choices.isEmpty()) {
            if (w.body != null) {
                TextView body = line(c, w.body, 15, 22, 400, TEXT2);
                body.setPaddingRelative(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
                ScrollView sv = scrolls(c, body);
                sv.setBackground(rounded(c, CARD2, 16));
                box.addView(sv, shrinks(c, 12));
            }
            LinearLayout buttons = row(c);
            TextView deny = button(c, R.string.card_deny, CARD2, TEXT), approve = button(c, R.string.card_approve, ACCENT, ON_ACCENT);
            deny.setOnClickListener(v -> cards.answer(w, false, null));
            approve.setOnClickListener(v -> cards.answer(w, true, null));
            buttons.addView(deny, weight1());
            LinearLayout.LayoutParams second = weight1();
            second.setMarginStart(dp(c, 10));
            buttons.addView(approve, second);
            box.addView(buttons, below(c, 18));
        } else {
            LinearLayout list = column(c);
            for (McpCards.Choice choice : w.choices) list.addView(choice(c, choice, v -> cards.answer(w, true, choice.answer)),
                    below(c, list.getChildCount() == 0 ? 0 : 10));
            box.addView(scrolls(c, list), shrinks(c, 16));
            TextView no = button(c, R.string.mcp_not_now, 0, TEXT2);
            no.setOnClickListener(v -> cards.answer(w, false, null));
            box.addView(no, below(c, 8));
        }
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private static View choice(Context c, McpCards.Choice choice, View.OnClickListener onClick) {
        LinearLayout tx = column(c);
        tx.setPaddingRelative(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        tx.addView(line(c, choice.title, 16, 22, 600, TEXT), full());
        if (choice.info != null) tx.addView(line(c, choice.info, 14, 20, 400, TEXT2), full());
        tx.setBackground(pressable(c, CARD2, TEXT, 18));
        tx.setOnClickListener(onClick);
        return tx;
    }

    private static ScrollView scrolls(Context c, View inside) {
        ScrollView sv = new ScrollView(c);
        sv.addView(inside, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    /** The part of the card that gives way when it would get too tall (see Root.onMeasure). */
    private static LinearLayout.LayoutParams shrinks(Context c, int dp) {
        LinearLayout.LayoutParams p = below(c, dp);
        p.weight = 1;
        return p;
    }

    // ------------------------------------------------------------------ pieces, for the pill too

    /** A text; lineSp is the height of its lines, which grows with the user's font size as the text does. */
    static TextView line(Context c, String s, int sp, int lineSp, int weight, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(sans(c, weight));
        t.setLineHeight(Math.round(t.getTextSize() * lineSp / sp));
        return t;
    }

    /** A button of the cards and the pill; res 0: its text comes later; bg 0: only its text. */
    static TextView button(Context c, int res, int bg, int color) {
        Button b = new Button(c);
        if (res != 0) b.setText(res);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(color);
        b.setTypeface(sans(c, 600));
        b.setGravity(Gravity.CENTER);
        b.setPaddingRelative(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setStateListAnimator(null);
        b.setBackground(pressable(c, bg, color, 24));
        return b;
    }

    private static RippleDrawable pressable(Context c, int bg, int ink, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(Theme.withAlpha(ink, 0x33)), bg == 0 ? null : rounded(c, bg, radius),
                rounded(c, 0xFFFFFFFF, radius));
    }

    /** An app's icon as the launcher shows it. */
    static ImageView appIcon(Context c, String pkg, int sizeDp) {
        ImageView i = new ImageView(c);
        try {
            i.setImageDrawable(c.getPackageManager().getApplicationIcon(pkg));
        } catch (PackageManager.NameNotFoundException e) { // (uninstalled just now)
            i.setImageResource(R.mipmap.ic_mcp);
        }
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return i;
    }

    private static LinearLayout.LayoutParams below(Context c, int dp) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(c, dp);
        return p;
    }
}
