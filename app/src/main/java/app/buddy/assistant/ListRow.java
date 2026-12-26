package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A row of a group (see Ui.rowGroup): a title, a short line under it, a value at the end ("Auto", "3 on") and a chevron.
 * Its text starts 16dp in, as a switch row's does; an icon or a tile goes before it with Ui.lead. The line and the value
 * can be written later, when they take a while to find out. Made with Ui.linkRow.
 */
final class ListRow extends LinearLayout {
    private final TextView sub, value;

    ListRow(Context c, String title, String line, String now, View.OnClickListener open) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(Ui.dp(c, 52));
        setPaddingRelative(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, open == null ? 16 : 12), Ui.dp(c, 12));
        LinearLayout texts = Ui.column(c);
        texts.addView(Ui.title(c, title, 15));
        sub = Ui.text(c, "", 13, Ui.MUTED);
        sub.setPaddingRelative(0, Ui.dp(c, 2), 0, 0);
        texts.addView(sub);
        addView(texts, Ui.weight1());
        value = Ui.text(c, "", 14, Ui.TEXT2);
        value.setGravity(Gravity.END);
        value.setMaxLines(2);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        value.setMaxWidth(c.getResources().getDisplayMetrics().widthPixels * 2 / 5); // (the title keeps the larger part)
        value.setPaddingRelative(Ui.dp(c, 12), 0, 0, 0);
        addView(value, Ui.wrap());
        if (open != null) {
            ImageView go = Ui.icon(c, R.drawable.ms_chevron_right, Ui.MUTED, 22);
            if (Ui.rtl(c)) go.setScaleX(-1);
            ((LayoutParams) go.getLayoutParams()).setMarginStart(Ui.dp(c, 6));
            addView(go);
            setBackgroundResource(Ui.ripple(c, false));
            setOnClickListener(open);
        }
        sub(line);
        value(now);
    }

    /** The short line under the title; null or empty: none. */
    void sub(CharSequence s) {
        write(sub, s);
    }

    /** The value at the end; null or empty: none. */
    void value(CharSequence s) {
        write(value, s);
    }

    /** The same in another colour (Ui.OK, Ui.WARN): a state, not a choice. */
    void value(CharSequence s, int color) {
        value.setTextColor(color);
        write(value, s);
    }

    private static void write(TextView t, CharSequence s) {
        boolean none = s == null || s.length() == 0;
        t.setText(none ? "" : s);
        t.setVisibility(none ? GONE : VISIBLE);
    }
}
