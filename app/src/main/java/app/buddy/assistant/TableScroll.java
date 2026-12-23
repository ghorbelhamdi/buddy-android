package app.buddy.assistant;

import android.content.Context;
import android.text.Layout;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.TableLayout;
import android.widget.TextView;

/**
 * A reply's table (Ui.tableView): its columns share the width there is and their text wraps, a little smaller when that
 * makes it fit; only a table that can't fit then keeps its natural widths and scrolls sideways.
 */
final class TableScroll extends HorizontalScrollView {
    private final TableLayout table;
    private final int cols, line;
    private int fittedFor = -1;
    private boolean fitting;

    TableScroll(Context c, TableLayout table, int cols, int line) {
        super(c);
        this.table = table;
        this.cols = cols;
        this.line = line;
        addView(table, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    @Override
    public void requestLayout() {
        if (!fitting) fittedFor = -1; // a cell changed (a formula was drawn, another text size)
        super.requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int room = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && room > 0 && room != fittedFor) {
            fitting = true;
            try {
                fit(room);
            } finally {
                fitting = false;
            }
            fittedFor = room;
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    private void fit(int room) {
        int inside = room - line * (cols + 1);
        int[] w = columns(inside, 14, 10, false);
        if (w == null) w = columns(inside, 13, 6, false);
        if (w == null) w = columns(inside, 12, 5, true);
        if (w == null) look(14, 10, false);
        for (int r = 0; r < table.getChildCount(); r++) for (int k = 0; k < cols; k++) {
            TextView tv = cell(r, k);
            if (w != null) {
                tv.setWidth(w[k]);
            } else {
                tv.setMinWidth(0);
                tv.setMaxWidth(Ui.dp(getContext(), 240));
            }
        }
    }

    private void look(int sp, int side, boolean hyphens) {
        int s = Ui.dp(getContext(), side), v = Ui.dp(getContext(), 7);
        for (int r = 0; r < table.getChildCount(); r++) for (int k = 0; k < cols; k++) {
            cell(r, k).setTextSize(sp);
            cell(r, k).setPaddingRelative(s, v, s, v);
            cell(r, k).setHyphenationFrequency(hyphens ? Layout.HYPHENATION_FREQUENCY_NORMAL : Layout.HYPHENATION_FREQUENCY_NONE);
        }
    }

    /** The columns' widths at this text size and side padding; null: they don't fit. hyphens: long words may be split. */
    private int[] columns(int inside, int sp, int side, boolean hyphens) {
        look(sp, side, hyphens);
        int pad = 2 * Ui.dp(getContext(), side);
        int longest = Ui.dp(getContext(), hyphens ? 64 : 120), easy = Ui.dp(getContext(), hyphens ? 48 : 64);
        int[] least = new int[cols], natural = new int[cols];
        for (int r = 0; r < table.getChildCount(); r++) for (int k = 0; k < cols; k++) {
            TextView tv = cell(r, k);
            CharSequence s = tv.getText();
            int whole = (int) Math.ceil(Layout.getDesiredWidth(s, tv.getPaint())) + 1 + pad;
            natural[k] = Math.max(natural[k], whole);
            for (int i = 0, end; i < s.length() && least[k] < whole; i = end) {
                end = TableFit.pieceEnd(s, i);
                int stop = end > i + 1 && Character.isWhitespace(s.charAt(end - 1)) ? end - 1 : end;
                int piece = (int) Math.ceil(Layout.getDesiredWidth(s, i, stop, tv.getPaint())) + 1;
                least[k] = Math.max(least[k], Math.min(piece, longest) + pad); // (a long address breaks anywhere)
            }
        }
        for (int k = 0; k < cols; k++) {
            natural[k] = Math.max(natural[k], pad);
            least[k] = Math.max(least[k], Math.min(easy, natural[k]));
        }
        return TableFit.widths(least, natural, inside);
    }

    private TextView cell(int r, int k) {
        return (TextView) ((ViewGroup) table.getChildAt(r)).getChildAt(k);
    }
}
