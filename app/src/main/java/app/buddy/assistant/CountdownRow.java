package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * On a card that approves itself (a notification rule's countdown), in the chat and in the bubble: the bar that runs
 * out, "Approves itself in 19 s", and "Wait for me", which stops it, as a tap anywhere on the row does. The caller keeps
 * the clock and says what is left with show; stopping it is the card's (Cards.stopCountdown), never an answer.
 */
final class CountdownRow extends LinearLayout {
    private final ProgressBar bar;
    private final TextView text;
    private int seconds = -1;

    CountdownRow(Context c, Runnable waitForMe) {
        super(c);
        setOrientation(VERTICAL);
        bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.CARD2));
        bar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); // (the words under it say it)
        addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(c, 6)));
        LinearLayout r = Ui.row(c);
        r.setPaddingRelative(0, Ui.dp(c, 6), 0, 0);
        text = Ui.text(c, "", 14, Ui.TEXT);
        text.setFontFeatureSettings("tnum");
        text.setPaddingRelative(0, 0, Ui.dp(c, 10), 0);
        r.addView(text, Ui.weight1());
        Button wait = Ui.button(c, c.getString(R.string.card_wait), false);
        r.addView(wait, Ui.wrap());
        addView(r, Ui.full());
        wait.setOnClickListener(v -> waitForMe.run());
        setOnClickListener(v -> waitForMe.run());
    }

    /** What is left of the whole countdown, in ms. */
    void show(long left, long of) {
        bar.setProgress(of <= 0 ? 0 : (int) (1000 * Math.max(0, left) / of));
        int s = (int) ((Math.max(0, left) + 999) / 1000);
        if (s == seconds) return;
        seconds = s;
        text.setText(getContext().getString(R.string.card_countdown_left, s));
    }
}
