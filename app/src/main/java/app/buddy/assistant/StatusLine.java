package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * What an agent or a team does now, over the message box: a spinner (or an icon while it waits for the user), the words,
 * for how long under them, and Stop. The caller says what Stop does; another button (Auto's Next) goes before it with
 * addView(b, getChildCount() - 1).
 */
final class StatusLine extends LinearLayout {
    final Button stop;
    final TextView words, time;
    private final FrameLayout box;
    private final View spinner;
    private final ImageView mark;
    private int shown;
    private boolean pictured;

    StatusLine(Context c) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        setPaddingRelative(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
        setMinimumHeight(Ui.dp(c, 56));
        setBackground(Ui.outlined(c, Ui.CARD, 26, Ui.LINE, 1));
        box = new FrameLayout(c);
        spinner = Ui.spinner(c, 18);
        box.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(c, 18), Ui.dp(c, 18), Gravity.CENTER));
        mark = new ImageView(c);
        mark.setVisibility(GONE);
        box.addView(mark, new FrameLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20), Gravity.CENTER));
        addView(box, new LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
        LinearLayout texts = Ui.column(c);
        texts.setPaddingRelative(Ui.dp(c, 12), 0, Ui.dp(c, 8), 0);
        words = Ui.title(c, "", 14);
        words.setMaxLines(2);
        words.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(words);
        time = Ui.text(c, "", 12, Ui.MUTED);
        time.setFontFeatureSettings("tnum"); // (a running clock doesn't jump from side to side)
        time.setVisibility(GONE);
        texts.addView(time);
        addView(texts, Ui.weight1());
        stop = Ui.dangerButton(c, c.getString(R.string.chat_stop));
        stop.setBackground(Ui.rounded(c, Ui.ERR_SOFT, 22));
        addView(stop, new LayoutParams(LayoutParams.WRAP_CONTENT, Ui.dp(c, 44)));
    }

    /** What goes on, and under it for how long (null or empty: no second line). Cheap to call every second. */
    void say(String what, String under) {
        if (!what.contentEquals(words.getText())) words.setText(what);
        String u = under == null ? "" : under;
        if (!u.contentEquals(time.getText())) time.setText(u);
        time.setVisibility(!u.isEmpty() ? VISIBLE : pictured ? INVISIBLE : GONE);
    }

    /** A small live picture stands in place of the spinner (see LiveCard): the line keeps its height, whatever it says. */
    void pictured(boolean on) {
        if (on == pictured) return;
        pictured = on;
        box.setVisibility(on ? GONE : VISIBLE);
        words.setMaxLines(on ? 1 : 2);
        time.setMaxLines(on ? 1 : Integer.MAX_VALUE);
        time.setEllipsize(on ? android.text.TextUtils.TruncateAt.END : null);
    }

    /** An icon instead of the spinner (R.drawable, in the accent: it waits for the user); 0: the spinner again. */
    void mark(int icon) {
        if (icon == shown) return;
        shown = icon;
        spinner.setVisibility(icon == 0 ? VISIBLE : GONE);
        mark.setVisibility(icon == 0 ? GONE : VISIBLE);
        if (icon == 0) return;
        mark.setImageResource(icon);
        mark.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT_TEXT));
    }
}
