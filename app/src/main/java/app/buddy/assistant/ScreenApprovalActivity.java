package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * What Approve on a card's notice opens, and Open on a question's: all of the card's text and its answers, see-through and
 * over the app in front, which is in front again once this closes. A notice's text may be cut, so the answer is given here,
 * by the user's own finger: no touch an accessibility service makes counts, and none while another app's window is over
 * this one.
 *
 * It answers the one card it was opened for, and closes when that card is gone. With the bubble, whose panel shows the
 * same card over any app, it only opens that.
 */
public final class ScreenApprovalActivity extends Activity {
    /** MotionEvent.FLAG_IS_ACCESSIBILITY_EVENT (hidden): a service made this touch. */
    private static final int FLAG_FROM_SERVICE = 0x800;
    private static final long LOOK_MS = 300;

    private long card;
    private TextView text;
    private final Runnable look = this::look;

    /**
     * Opens it for the card with this number. How it stands over the app in front without bringing this app's other
     * screens along is here, in close(), and in its entry in the manifest, and nowhere else.
     */
    static Intent intent(Context c, long card) {
        // (told apart by the identifier: an earlier card's notice still opens its own)
        return new Intent(c, ScreenApprovalActivity.class).setIdentifier("card-" + card).putExtra("card", card)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
    }

    private void close() {
        finishAndRemoveTask();
        overridePendingTransition(0, 0);
    }

    /** Is this card answered here? Not one that is Buddy's own screens' to answer, unless it is about the app in front. */
    static boolean shows(Cards.Card c) {
        return c.options == null ? c.smallScreen || !c.inBuddyOnly : c.open && !c.inBuddyOnly;
    }

    /** The card, while it is the one that waits; else null. */
    private Cards.Card current() {
        Cards.Card c = BuddyCore.get().cards().currentCard();
        return c != null && c.id == card && shows(c) ? c : null;
    }

    @Override
    protected void onCreate(Bundle state) {
        Theme.load(this);
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 31) getWindow().setHideOverlayWindows(true);
        card = getIntent().getLongExtra("card", 0);
        BuddyCore.get().keepRunning(); // (the user is here: Buddy's service may start now, if Android refused it before)
        Cards cards = BuddyCore.get().cards();
        if (cards.ownsNotices() && cards.confirming()) {
            cards.expand();
            close();
            return;
        }
        Cards.Card c = current();
        if (c == null) {
            Toast.makeText(this, R.string.tools_handoff_over, Toast.LENGTH_LONG).show();
            close();
            return;
        }
        Sessions.Session s = c.chat == null ? null : ChatHub.get(this).sessions.find(c.chat);
        LinearLayout box = column(this);
        box.setPaddingRelative(dp(this, 20), dp(this, 20), dp(this, 20), dp(this, 20));
        box.setBackground(rounded(this, CARD, 28));
        box.setClickable(true); // (a tap beside the buttons doesn't close it)
        TextView title = text(this, getString(R.string.card_locked_title, s != null ? s.label() : c.from != null ? c.from
                : getString(R.string.app_name)), 14, MUTED);
        title.setAccessibilityHeading(true);
        box.addView(title, full());
        text = text(this, "", 17, TEXT);
        text.setLineSpacing(0, 1.2f);
        ScrollView sv = new ScrollView(this);
        sv.setScrollbarFadingEnabled(false); // (that there is more to read before the OK)
        LinearLayout said = column(this);
        said.addView(text, full());
        sv.addView(said);
        LinearLayout.LayoutParams body = full();
        body.topMargin = dp(this, 8);
        body.weight = 1; // (gives way when the text is long: the buttons stay in sight)
        box.addView(sv, body);
        if (c.options != null) {
            for (String o : c.options) {
                LinearLayout.LayoutParams p = full();
                p.topMargin = dp(this, 10);
                said.addView(button(o, CARD2, TEXT, () -> BuddyCore.get().cards().pickFromApp(o)), p);
            }
        } else {
            LinearLayout buttons = row(this);
            buttons.addView(button(getString(R.string.card_deny), CARD2, TEXT, () -> BuddyCore.get().cards().answerFromApp(false)), weight1());
            LinearLayout.LayoutParams second = weight1();
            second.setMarginStart(dp(this, 10));
            buttons.addView(button(getString(R.string.card_approve), ACCENT, ON_ACCENT, () -> BuddyCore.get().cards().answerFromApp(true)), second);
            LinearLayout.LayoutParams under = full();
            under.topMargin = dp(this, 18);
            box.addView(buttons, under);
        }
        final float share = c.smallScreen ? 0.6f : 0.85f;

        FrameLayout all = new FrameLayout(this) {
            /** For a step on the screen a little over half of it at most, so that the app it is about stays in sight. */
            @Override
            protected void onMeasure(int w, int h) {
                super.onMeasure(w, h);
                int most = Math.round(getMeasuredHeight() * share);
                if (box.getMeasuredHeight() > most) box.measure(MeasureSpec.makeMeasureSpec(box.getMeasuredWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(most, MeasureSpec.EXACTLY));
            }
        };
        all.setFitsSystemWindows(true);
        all.setOnClickListener(v -> close());
        all.setContentDescription(getString(R.string.common_close));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        at.setMargins(dp(this, 12), 0, dp(this, 12), dp(this, 20));
        all.addView(box, at);
        setContentView(protect(all)); // no agent answers here
        look();
    }

    private View button(String label, int bg, int color, Runnable answer) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(color);
        b.setTypeface(sans(this, 600));
        b.setMinHeight(dp(this, 48));
        b.setStateListAnimator(null);
        b.setBackground(rounded(this, bg, 24));
        b.setOnTouchListener((v, e) -> {
            boolean covered = Ui.covered(e);
            if (!covered && (e.getFlags() & FLAG_FROM_SERVICE) == 0) return false;
            v.setPressed(false);
            if (covered && e.getActionMasked() == MotionEvent.ACTION_UP)
                Toast.makeText(v.getContext(), R.string.screen_card_covered, Toast.LENGTH_LONG).show();
            return true;
        });
        // (from Android 14 only services that help people see it, as a screen reader, which presses by an action)
        if (Build.VERSION.SDK_INT >= 34) b.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES);
        b.setOnClickListener(v -> {
            if (current() != null) answer.run(); // (only this card: it is the one in front)
            close();
        });
        return b;
    }

    /** Follows the card: what it says while a countdown runs, and its end. */
    private void look() {
        Cards.Card c = current();
        if (c == null) {
            close();
            return;
        }
        long[] end = BuddyCore.get().cards().countdown();
        String now = c.text;
        if (end != null && end[0] != 0) {
            int seconds = (int) Math.max(1, (end[0] - SystemClock.elapsedRealtime() + 999) / 1000);
            now = getString(R.string.rules_approval_auto, Rules.Rule.duration(this, seconds), c.text);
        }
        if (!now.contentEquals(text.getText())) text.setText(now);
        text.postDelayed(look, LOOK_MS);
    }

    /** The user went elsewhere: the card waits on, and so does its notice. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations() && !isFinishing()) close();
    }

    @Override
    protected void onDestroy() {
        if (text != null) text.removeCallbacks(look);
        super.onDestroy();
    }
}
