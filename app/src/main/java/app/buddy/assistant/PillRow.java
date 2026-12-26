package app.buddy.assistant;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The chat header's pills in one row that always fits: when a narrow screen, large text or a translation leaves no room,
 * pills give up their words in PillFit's order (TalkBack still says them), and nothing is cut off or scrolled away.
 */
final class PillRow extends LinearLayout {
    /** Of the title bar's width, at most this much, in %, when the row shares it (0: the row has its own line). */
    private final int share;
    /** A pill's icon beside words or a ▾, as ChatActivity.headPill makes it. */
    private static final int ICON_DP = 15;

    PillRow(Context c, int share) {
        super(c);
        this.share = share;
        setGravity(Gravity.CENTER_VERTICAL);
    }

    /** from: the PillFit step from which the pill is its icon only (PillFit.NAME_ONLY + 1: it keeps its words). */
    void add(LinearLayout pill, int from) {
        pill.setTag(R.id.pill_step, from);
        pill.setGravity(Gravity.CENTER);
        pill.setMinimumWidth(Ui.dp(getContext(), PillFit.LEAST_DP));
        addView(pill, ChatActivity.pillParams(getContext()));
    }

    @Override
    protected void onMeasure(int w, int h) {
        if (MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED) fit(MeasureSpec.getSize(w));
        super.onMeasure(w, h);
    }

    private void fit(int width) {
        if (share > 0) width = Math.min(width, getRootView().getWidth() > 0 ? getRootView().getWidth() * share / 100
                : getResources().getDisplayMetrics().widthPixels * share / 100);
        int room = width - getPaddingLeft() - getPaddingRight(), n = 0;
        for (int i = 0; i < getChildCount(); i++) if (getChildAt(i).getVisibility() != GONE) n++;
        if (n == 0) return;
        int[] full = new int[n], small = new int[n], step = new int[n];
        LinearLayout[] pill = new LinearLayout[n];
        for (int i = 0, k = 0; i < getChildCount(); i++) {
            if (getChildAt(i).getVisibility() == GONE) continue;
            pill[k] = (LinearLayout) getChildAt(i);
            step[k] = (Integer) pill[k].getTag(R.id.pill_step);
            full[k] = wide(pill[k], true);
            small[k] = wide(pill[k], false);
            k++;
        }
        int s = PillFit.step(room, full, small, step);
        for (int i = 0; i < n; i++) words(pill[i], s < step[i]);
        // the agent's name is the one that can be of any length: what the others leave is its room
        if (step[0] > PillFit.NAME_ONLY) {
            TextView t = ChatActivity.pillText(pill[0]);
            int most = PillFit.first(room, s, full, small, step, Ui.dp(getContext(), 72)) - (full[0] - textWide(t));
            if (t.getMaxWidth() != most) t.setMaxWidth(Math.max(0, most));
        }
    }

    /** A pill's width with its margins, with or without its words; what is in it is measured on its own, so nothing changes. */
    private int wide(LinearLayout pill, boolean words) {
        int w = pill.getPaddingLeft() + pill.getPaddingRight();
        for (int i = 0; i < pill.getChildCount(); i++) {
            View v = pill.getChildAt(i);
            LayoutParams p = (LayoutParams) v.getLayoutParams();
            if (v instanceof TextView) {
                if (words) w += textWide((TextView) v) + p.getMarginStart() + p.getMarginEnd();
            } else if (v.getVisibility() != GONE) {
                w += (i == 0 && v instanceof ImageView ? Ui.dp(getContext(), ICON_DP) : p.width)
                        + (i == 0 ? gap(pill, words) : p.getMarginStart() + p.getMarginEnd());
            }
        }
        LayoutParams p = (LayoutParams) pill.getLayoutParams();
        return Math.max(w, Ui.dp(getContext(), PillFit.LEAST_DP)) + p.getMarginStart() + p.getMarginEnd();
    }

    private static int textWide(TextView t) {
        return (int) Math.ceil(android.text.Layout.getDesiredWidth(t.getText(), t.getPaint())) + t.getPaddingLeft() + t.getPaddingRight();
    }

    /** After the pill's icon: 5 dp to what follows, none when it is alone. */
    private int gap(LinearLayout pill, boolean words) {
        if (!(pill.getChildAt(0) instanceof ImageView)) return ((LayoutParams) pill.getChildAt(0).getLayoutParams()).getMarginEnd();
        return words || pill.getChildAt(pill.getChildCount() - 1) instanceof ImageView && pill.getChildCount() > 2
                ? Ui.dp(getContext(), 5) : 0;
    }

    private void words(LinearLayout pill, boolean on) {
        TextView t = ChatActivity.pillText(pill);
        int want = on ? VISIBLE : GONE;
        if (t.getVisibility() == want) return;
        t.setVisibility(want);
        if (pill.getChildAt(0) instanceof ImageView) {
            LayoutParams p = (LayoutParams) pill.getChildAt(0).getLayoutParams();
            int gap = gap(pill, on);
            p.setMarginEnd(gap);
            p.width = p.height = Ui.dp(getContext(), gap == 0 ? 18 : ICON_DP); // (alone it is a little bigger)
            pill.getChildAt(0).setLayoutParams(p);
        }
    }
}
