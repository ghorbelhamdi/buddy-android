package app.buddy.assistant;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Hold the bubble: its actions come out of it in a column, each a round button with its name beside it, towards the
 * middle of the screen. Slide onto one and let go, or let go and tap. Only the actions that make sense right now are
 * shown (Stop task, Add instruction, Stop voice, Talk, Open chat…), the first next to the bubble; where they go is
 * MenuPlace's. A window only as large as they are, not a full-screen overlay (see ControlIndicator); the bubble's own
 * window dims what is behind (Bubble.dimFlags).
 */
final class RadialMenu {
    static final class Action {
        final int icon;
        final String label;
        final boolean danger;
        final Runnable run;

        Action(int icon, String label, boolean danger, Runnable run) {
            this.icon = icon;
            this.label = label;
            this.danger = danger;
            this.run = run;
        }
    }

    /** The bubble's edge as it grows under the finger, and the space to the first action, from its centre. */
    private static final int CLEAR_DP = 47;

    private final Context c;
    private final WindowManager wm;
    private FrameLayout win;
    private final List<LinearLayout> items = new ArrayList<>();
    private List<Action> actions;
    private MenuPlace place;
    private int hovered = -1, fromY;
    private float hoverLeft, hoverRight;
    private boolean passThrough;
    private Runnable onClosed;

    RadialMenu(Context c, WindowManager wm) {
        this.c = c;
        this.wm = wm;
    }

    boolean isOpen() {
        return win != null;
    }

    /** It is open beside the bubble (a low screen), where the bubble's status line would be. */
    boolean beside() {
        return win != null && place.beside;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    /** Open at a screen point (the bubble's centre); onRight: the bubble sits on the right edge; room: the screen's. */
    void open(int cx, int cy, boolean onRight, Rect room, List<Action> list, Runnable closed) {
        open(cx, cy, onRight, room, list, closed, null);
    }

    private void open(int cx, int cy, boolean onRight, Rect room, List<Action> list, Runnable closed, View hint) {
        close(false);
        actions = list;
        onClosed = closed;
        int n = list.size(), edge = dp(8), gap = dp(10);
        place = new MenuPlace(room.left + edge, room.top + edge, room.right - edge, room.bottom - edge, cx, cy, dp(CLEAR_DP),
                onRight, n, dp(52), dp(62), dp(48), dp(4));
        int half = place.circle / 2;
        // the names have the room from the circles to the screen's other side
        int most = (onRight ? place.x - half - room.left : room.right - place.x - half) - gap - edge;
        items.clear();
        int wide = 0;
        for (Action a : list) {
            LinearLayout item = item(a, onRight, most, gap);
            item.measure(View.MeasureSpec.makeMeasureSpec(most + gap + place.circle, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(place.pitch, View.MeasureSpec.AT_MOST));
            wide = Math.max(wide, item.getMeasuredWidth());
            items.add(item);
        }
        // the window: the column, with room around it for the action under the finger, which grows
        int left = onRight ? place.x + half - wide - edge : place.x - half - edge, width = wide + 2 * edge;
        int top = Math.min(place.y[0], place.y[n - 1]) - half - edge, bottom = Math.max(place.y[0], place.y[n - 1]) + half + edge;
        hoverLeft = left;
        hoverRight = left + width;
        if (hint != null) { // (under or over the bubble, away from the actions)
            hint.measure(0, 0);
            int hw = hint.getMeasuredWidth(), hh = hint.getMeasuredHeight();
            boolean under = place.beside || place.y[0] < cy;
            int hy = under ? cy + dp(36) : cy - dp(36) - hh, hx = Math.max(room.left + edge, Math.min(cx - hw / 2, room.right - edge - hw));
            left = Math.min(left, hx);
            width = Math.max((int) hoverRight, hx + hw) - left;
            top = Math.min(top, hy);
            bottom = Math.max(bottom, hy + hh);
            hint.setX(hx - left);
            hint.setY(hy - top);
        }
        win = new FrameLayout(c);
        win.setClipChildren(false);
        win.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // (places are in screen pixels)
        fromY = cy - top;
        for (int i = 0; i < n; i++) {
            LinearLayout item = items.get(i);
            int w = item.getMeasuredWidth(), h = item.getMeasuredHeight();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
            lp.leftMargin = (onRight ? place.x + half - w : place.x - half) - left;
            lp.topMargin = place.y[i] - top - h / 2;
            win.addView(item, lp);
            // out of the bubble: from its height, small, growing around the circle
            item.setPivotX(onRight ? w - half : half);
            item.setPivotY(h / 2f);
            item.setTranslationY((fromY - (place.y[i] - top)) * 0.6f);
            item.setScaleX(0.4f);
            item.setScaleY(0.4f);
            item.setAlpha(0f);
            final int idx = i;
            item.setOnClickListener(v -> pick(idx));
            item.animate().translationY(0).scaleX(1f).scaleY(1f).alpha(1f)
                    .setStartDelay(25L * i).setDuration(260).setInterpolator(new OvershootInterpolator(1.2f)).start();
        }
        if (hint != null) win.addView(hint, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        win.setOnTouchListener((v, e) -> { // a tap outside the actions closes it (the agent's own doesn't)
            if (!passThrough && (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE || e.getActionMasked() == MotionEvent.ACTION_DOWN)) close(true);
            return false;
        });
        if (passThrough) win.setAlpha(0f);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(width, bottom - top,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | (hint != null || passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS; // (x and y are the screen's)
        p.x = left;
        p.y = top;
        try {
            wm.addView(win, p);
        } catch (RuntimeException e) { // the accessibility service restarted meanwhile: its window token is gone
            win = null;
            Runnable r = onClosed;
            onClosed = null;
            if (r != null) r.run(); // the bubble scales back as after any menu
        }
    }

    /** One action: its name on a dark or light tile, as the theme is, and its circle at the bubble's side. */
    private LinearLayout item(Action a, boolean onRight, int most, int gap) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // (which side is the bubble's, not the language's)
        r.setClipChildren(false);
        r.setClipToPadding(false);
        int tint = a.danger ? Ui.ERR : Ui.ACCENT_TEXT;
        TextView t = new TextView(c);
        t.setText(a.label);
        t.setTextColor(Ui.TEXT);
        t.setTypeface(Ui.sans(c, 600));
        t.setBackground(Ui.rounded(c, Ui.CARD, 18));
        t.setPadding(dp(14), dp(7), dp(14), dp(7));
        // on one line, a little smaller where a long translation or a large font needs it, then on two
        int sp = 14;
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        while (sp > 12 && t.getPaint().measureText(a.label) + 2 * dp(14) > most) t.setTextSize(TypedValue.COMPLEX_UNIT_SP, --sp);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setMaxWidth(most);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ImageView ic = Ui.icon(c, a.icon, tint, 22);
        ic.setScaleType(ImageView.ScaleType.CENTER);
        ic.setBackground(circle(tint, false));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(place.circle, place.circle);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (onRight) {
            tp.rightMargin = gap;
            r.addView(t, tp);
            r.addView(ic, cp);
        } else {
            tp.leftMargin = gap;
            r.addView(ic, cp);
            r.addView(t, tp);
        }
        r.setTag(ic);
        r.setContentDescription(a.label);
        r.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return r;
    }

    private android.graphics.drawable.Drawable circle(int tint, boolean hot) {
        android.graphics.drawable.GradientDrawable g = Ui.oval(hot ? tint : Ui.CARD);
        g.setStroke(dp(1.5f), tint);
        return g;
    }

    /**
     * A hint, not a menu: the actions come out with "Hold me" by the bubble and go back in after a moment, so people see
     * the bubble has more to it. Can't be touched.
     */
    void peek(int cx, int cy, boolean onRight, Rect room, List<Action> list) {
        if (win != null) return;
        TextView hint = new TextView(c);
        hint.setText(R.string.menu_peek_hint);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTypeface(Ui.sans(c, 700));
        hint.setPaddingRelative(dp(10), dp(4), dp(10), dp(4));
        hint.setBackground(Ui.rounded(c, Ui.ACCENT, 12));
        hint.setTextColor(Ui.ON_ACCENT);
        open(cx, cy, onRight, room, list, null, hint);
        if (win == null) return; // couldn't be shown: no hint this time
        final FrameLayout w = win;
        for (int i = 0; i < items.size(); i++) { // only part of the way out, smaller
            items.get(i).animate().cancel();
            items.get(i).animate().translationY((fromY - items.get(i).getMeasuredHeight() / 2f
                            - ((FrameLayout.LayoutParams) items.get(i).getLayoutParams()).topMargin) * 0.2f)
                    .scaleX(0.8f).scaleY(0.8f).alpha(0.9f).setStartDelay(40L * i).setDuration(360)
                    .setInterpolator(new OvershootInterpolator(2f)).start();
        }
        hint.setAlpha(0f);
        hint.animate().alpha(1f).setDuration(300).start();
        w.postDelayed(() -> {
            if (win == w) close(true);
        }, 1900);
    }

    /** The finger moved (screen coordinates, while still held after the long-press): highlight what's under it. */
    void hover(float rawX, float rawY) {
        if (win == null) return;
        int on = place.at(rawX, rawY, hoverLeft, hoverRight);
        if (on == hovered) return;
        paint(hovered, false);
        hovered = on;
        paint(on, true);
        if (on >= 0) items.get(on).performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }

    private void paint(int i, boolean hot) {
        if (i < 0) return;
        ImageView ic = (ImageView) items.get(i).getTag();
        int tint = actions.get(i).danger ? Ui.ERR : Ui.ACCENT_TEXT;
        ic.setBackground(circle(tint, hot));
        ic.setImageTintList(android.content.res.ColorStateList.valueOf(hot ? Ui.CARD : tint));
        ic.animate().scaleX(hot ? 1.14f : 1f).scaleY(hot ? 1.14f : 1f).setDuration(130).start();
    }

    /** The finger was lifted: run what it's on, or stay open for a tap. */
    void release() {
        if (win == null) return;
        if (hovered >= 0) pick(hovered);
    }

    private void pick(int i) {
        if (win == null) return; // (picked already: it is on its way out)
        Action a = actions.get(i);
        close(true);
        a.run.run();
    }

    /** Out of the way while the agent looks at the screen or touches it, as the bubble (Bubble.setPassThrough). */
    void setPassThrough(boolean on) {
        passThrough = on;
        if (win == null) return;
        WindowManager.LayoutParams p = (WindowManager.LayoutParams) win.getLayoutParams();
        win.setAlpha(on ? 0f : 1f);
        if (on) p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else p.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            wm.updateViewLayout(win, p);
        } catch (RuntimeException ignored) { // gone meanwhile, as in open()
        }
    }

    void close(boolean animate) {
        if (win == null) return;
        final FrameLayout w = win;
        win = null;
        hovered = -1;
        Runnable remove = () -> {
            try {
                wm.removeView(w);
            } catch (Exception ignored) {
            }
        };
        if (animate) {
            for (View it : items) it.animate().scaleX(0.6f).scaleY(0.6f).alpha(0f).setStartDelay(0).setDuration(150).start();
            w.animate().alpha(0f).setDuration(170).withEndAction(remove).start();
        } else {
            remove.run();
        }
        Runnable r = onClosed;
        onClosed = null;
        if (r != null) r.run();
    }
}
