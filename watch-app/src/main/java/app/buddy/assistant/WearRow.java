package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One row of a list: a sign, a title, a line under it, and an arrow, a check mark or a switch at the end. */
final class WearRow extends LinearLayout {
    private final TextView title;
    private final LinearLayout words;
    private TextView sub, tile;
    private ImageView lead, tail;
    private int leadRes, leadColor, tailRes, ink = WearUi.TEXT, fill = WearUi.CARD, line;
    private Toggle toggle;

    WearRow(Context c, CharSequence text) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(Math.max(WearUi.px(88), WearUi.touch(c)));
        int v = WearUi.px(10);
        setPaddingRelative(WearUi.px(22), v, WearUi.px(22), v);
        setLayoutParams(WearUi.wide());
        words = WearUi.column(c, 2);
        title = WearUi.clip(WearUi.text(c, text, 28, ink, 600), 1);
        words.addView(title, WearUi.wide());
        LayoutParams w = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        addView(words, w);
        back();
    }

    private void back() {
        setBackground(WearUi.press(fill, WearUi.px(44), line));
    }

    WearRow title(CharSequence text) {
        WearUi.set(title, text);
        return this;
    }

    WearRow sub(CharSequence text) {
        return sub(text, WearUi.MUTED);
    }

    /** The line under the title; without one the title stands alone. */
    WearRow sub(CharSequence text, int color) {
        boolean none = text == null || text.length() == 0;
        if (none && sub == null) return this;
        if (sub == null) {
            sub = WearUi.clip(WearUi.text(getContext(), "", 23, color, 400), 1);
            words.addView(sub, WearUi.wide());
        }
        sub.setVisibility(none ? GONE : VISIBLE);
        if (!none) WearUi.set(sub, text);
        if (sub.getCurrentTextColor() != color) sub.setTextColor(color);
        return this;
    }

    /** Titles that say all there is to say may take two lines. */
    WearRow twoLines() {
        WearUi.clip(title, 2);
        title.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        if (sub != null) WearUi.clip(sub, 2);
        return this;
    }

    WearRow icon(int res, int color) {
        if (tile != null) tile.setVisibility(GONE);
        if (lead == null) {
            lead = WearUi.icon(getContext(), res, 40, color);
            ((LayoutParams) lead.getLayoutParams()).setMarginEnd(WearUi.px(18));
            addView(lead, 0);
            begin();
        } else if (leadRes != res) {
            lead.setImageResource(res);
        }
        if (leadColor != color) lead.setColorFilter(color);
        lead.setVisibility(VISIBLE);
        leadRes = res;
        leadColor = color;
        return this;
    }

    /** An agent's round sign with its two letters. */
    WearRow tile(String letters, int color) {
        if (lead != null) lead.setVisibility(GONE);
        if (tile == null) {
            tile = WearUi.text(getContext(), letters, 21, WearUi.DARK, 700);
            tile.setGravity(Gravity.CENTER);
            tile.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams p = new LayoutParams(WearUi.px(52), WearUi.px(52));
            p.setMarginEnd(WearUi.px(18));
            addView(tile, 0, p);
            begin();
            leadColor = 0;
        }
        WearUi.set(tile, letters);
        if (leadColor != color) tile.setBackground(WearUi.shape(color, WearUi.px(26)));
        leadColor = color;
        tile.setVisibility(VISIBLE);
        return this;
    }

    /** With a sign the row begins a little further out. */
    private void begin() {
        setPaddingRelative(WearUi.px(18), getPaddingTop(), WearUi.px(22), getPaddingBottom());
    }

    WearRow tail(int res, int color) {
        if (tail == null) {
            tail = WearUi.icon(getContext(), res == 0 ? R.drawable.ms_check : res, 36, color);
            ((LayoutParams) tail.getLayoutParams()).setMarginStart(WearUi.px(8));
            addView(tail);
        } else if (res != 0 && tailRes != res) {
            tail.setImageResource(res);
        }
        tail.setColorFilter(color);
        tail.setVisibility(res == 0 ? GONE : VISIBLE);
        tailRes = res;
        return this;
    }

    /** Opens something more. */
    WearRow more() {
        return tail(R.drawable.ms_chevron_right, WearUi.MUTED);
    }

    WearRow fill(int color, int text) {
        fill = color;
        ink = text;
        title.setTextColor(text);
        back();
        return this;
    }

    WearRow ink(int color) {
        if (ink != color) title.setTextColor(color);
        ink = color;
        return this;
    }

    /** One of several to choose from: the one that counts has a line round it. */
    WearRow picked(boolean yes) {
        int want = yes ? WearUi.ORANGE : 0;
        if (want != line) {
            line = want;
            back();
        }
        setSelected(yes);
        return this;
    }

    WearRow to(Runnable tap) {
        WearUi.tap(this, tap);
        return this;
    }

    /** Makes it a switch, or moves the one it has. */
    WearRow toggle(boolean on) {
        if (toggle == null) {
            toggle = new Toggle(getContext());
            LayoutParams p = new LayoutParams(WearUi.px(66), WearUi.px(38));
            p.setMarginStart(WearUi.px(12));
            addView(toggle, p);
        }
        toggle.on = on;
        toggle.invalidate();
        return this;
    }

    boolean on() {
        return toggle != null && toggle.on;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(toggle != null ? "android.widget.Switch" : "android.widget.Button");
        if (toggle != null) {
            info.setCheckable(true);
            info.setChecked(toggle.on);
        }
    }

    private static final class Toggle extends View {
        boolean on;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Toggle(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight(), w = getWidth(), r = h / 2;
            paint.setColor(on ? WearUi.SWITCH_ON : WearUi.SWITCH_OFF);
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);
            paint.setColor(WearUi.LIGHT);
            boolean right = on != (getLayoutDirection() == LAYOUT_DIRECTION_RTL);
            canvas.drawCircle(right ? w - r : r, r, h * 14 / 38, paint);
        }
    }
}
