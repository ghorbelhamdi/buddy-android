package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * The running line with the live picture of the hidden screen or of the page an agent works on (WorkLine): the whole
 * picture at the left, beside it what the agent does and for how long, fold, see it big, and Stop. Its height is fixed,
 * whatever it says or shows. Folded, the running line (StatusLine) has the picture, tiny, in place of its spinner.
 */
final class LiveCard {
    private static final int HIGH = 158, PICTURE_WIDE = 104, PICTURE_HIGH = 136, TINY_WIDE = 34, TINY_HIGH = 44;

    final LinearLayout view;
    /** The one picture: in this card, in the folded line's place for it (see folded), or in another card (see lend). */
    final WorkView picture;
    /** The picture's place on the folded line, and the button there that opens the card. */
    final FrameLayout tiny;
    final ImageButton unfold;
    final ImageButton fold;
    final Button skip, stop;
    private final FrameLayout place;
    private final ImageButton bigger;
    private final TextView words, time;

    LiveCard(Context c, Runnable see) {
        view = row(c);
        view.setPaddingRelative(dp(c, 11), dp(c, 11), dp(c, 8), dp(c, 11));
        view.setBackground(outlined(c, CARD, 26, LINE, 1));
        view.setClipToOutline(true);
        view.setForeground(c.getDrawable(ripple(c, false)));
        picture = new WorkView(c, true);
        // (its place is the button, with the words for it)
        picture.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        place = place(c, see);
        place.setMinimumWidth(dp(c, 44));
        view.addView(place, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout side = column(c);
        side.setPaddingRelative(dp(c, 14), 0, 0, 0);
        LinearLayout top = row(c);
        top.setGravity(Gravity.TOP);
        LinearLayout texts = column(c);
        texts.setPaddingRelative(0, dp(c, 4), 0, 0);
        words = title(c, "", 15);
        // (large text: the card doesn't grow, so the second line gives way)
        words.setMaxLines(c.getResources().getConfiguration().fontScale > 1.3f ? 1 : 2);
        words.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(words);
        time = single(text(c, "", 13, MUTED));
        time.setFontFeatureSettings("tnum");
        texts.addView(time);
        top.addView(texts, weight1());
        fold = iconButton(c, R.drawable.ms_expand_more, c.getString(R.string.work_hide), TEXT2);
        top.addView(fold, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        side.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout foot = row(c);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        bigger = iconButton(c, R.drawable.ms_open_in_full, c.getString(R.string.work_see_big), TEXT2);
        bigger.setOnClickListener(v -> see.run());
        // (Stop is always whole: what is before it has the room left, and goes when that is too little for a finger)
        FrameLayout rest = new FrameLayout(c) {
            @Override
            protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                setVisibility(w < dp(getContext(), 44) ? INVISIBLE : VISIBLE);
            }
        };
        rest.addView(bigger, new FrameLayout.LayoutParams(dp(c, 44), dp(c, 44), Gravity.START));
        skip = WorkLine.pill(c, c.getString(R.string.auto_skip), ACCENT_TEXT, ACCENT_SOFT);
        skip.setContentDescription(c.getString(R.string.auto_skip_desc));
        skip.setPaddingRelative(dp(c, 12), 0, dp(c, 12), 0);
        skip.setSingleLine(true);
        skip.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, dp(c, 44), Gravity.END);
        kp.setMarginEnd(dp(c, 6));
        rest.addView(skip, kp);
        foot.addView(rest, new LinearLayout.LayoutParams(0, dp(c, 44), 1));
        stop = dangerButton(c, c.getString(R.string.chat_stop));
        stop.setBackground(rounded(c, ERR_SOFT, 22));
        foot.addView(stop, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(c, 44)));
        side.addView(foot, full());
        view.addView(side, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1));
        view.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, HIGH)));

        tiny = place(c, see);
        unfold = iconButton(c, R.drawable.ms_expand_less, c.getString(R.string.work_show), TEXT2);
        folded(false);
    }

    /** A place for the picture, which is the button to see it big. */
    private static FrameLayout place(Context c, Runnable see) {
        FrameLayout f = new FrameLayout(c);
        f.setContentDescription(c.getString(R.string.work_see_big));
        f.setOnClickListener(v -> see.run());
        f.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View v, AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(v, i);
                i.setClassName(Button.class.getName());
            }
        });
        return f;
    }

    /** The picture goes to the folded line's place, or to the card's. */
    void folded(boolean on) {
        if (on) move(tiny, TINY_WIDE, TINY_HIGH, 5, Gravity.CENTER);
        else move(place, PICTURE_WIDE, PICTURE_HIGH, 10, Gravity.CENTER);
    }

    /** The picture goes to the card of a run that searches the web (WebUi.Card): as wide as its place, from its top. */
    void lend(FrameLayout to) {
        move(to, 32, 200, 5, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
    }

    private void move(FrameLayout to, int wide, int high, int round, int gravity) {
        if (picture.getParent() == to) return;
        if (picture.getParent() != null) ((FrameLayout) picture.getParent()).removeView(picture);
        picture.whole(wide, high, round);
        to.addView(picture, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, gravity));
    }

    /** What the running line says, here. */
    void say(StatusLine line) {
        if (!line.words.getText().toString().contentEquals(words.getText())) words.setText(line.words.getText());
        if (!line.time.getText().toString().contentEquals(time.getText())) time.setText(line.time.getText());
        time.setTextColor(line.time.getCurrentTextColor());
        view.setContentDescription(line.getContentDescription());
    }

    /** Auto's Next is there: the button beside it gives its room (a tap on the picture does the same). */
    void next(boolean on) {
        skip.setVisibility(on ? View.VISIBLE : View.GONE);
        bigger.setVisibility(on ? View.GONE : View.VISIBLE);
    }
}
