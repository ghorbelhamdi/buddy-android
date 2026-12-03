package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * A ring filling up clockwise from the top (issue #99; it was a speedometer): how much of the agent's fullest count is
 * used. Small in a chat's top bar; large, with what's left written inside, at the top of its usage sheet.
 */
final class UsageGauge extends View {
    /** Its colour at this use: the accent, amber from 80%, red when nothing is left (the sheet's bars too). */
    static int color(int used) {
        return used >= 100 ? Ui.ERR : used >= 80 ? 0xFFE5A15A : Ui.ACCENT;
    }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final int sizeDp;
    private final String left;
    private int percent;

    UsageGauge(Context c) {
        this(c, 20, 2.5f, null);
    }

    /** left: the word under the number inside ("left"), or null for a ring alone. */
    UsageGauge(Context c, int sizeDp, float strokeDp, String left) {
        super(c);
        this.sizeDp = sizeDp;
        this.left = left;
        float w = strokeDp * c.getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{track, fill}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        for (Paint p : new Paint[]{big, small}) p.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(Ui.sans(c, 600));
        big.setTextSize(sizeDp * 0.27f * c.getResources().getDisplayMetrics().density);
        small.setTypeface(Ui.sans(c, 400));
        small.setTextSize(sizeDp * 0.16f * c.getResources().getDisplayMetrics().density);
    }

    void set(int percent) {
        this.percent = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float size = Ui.dp(getContext(), sizeDp), pad = track.getStrokeWidth() / 2;
        float l = (getWidth() - size) / 2f, t = (getHeight() - size) / 2f;
        box.set(l + pad, t + pad, l + size - pad, t + size - pad);
        track.setColor(Theme.withAlpha(Ui.MUTED, 0x55));
        fill.setColor(color(percent));
        c.drawArc(box, 0, 360, false, track);
        if (percent > 0) c.drawArc(box, -90, 360 * percent / 100f, false, fill);
        if (left == null) return;
        big.setColor(Ui.TEXT);
        small.setColor(Ui.MUTED);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        c.drawText((100 - percent) + "%", cx, cy + big.getTextSize() * 0.2f, big);
        c.drawText(left, cx, cy + big.getTextSize() * 0.2f + small.getTextSize() * 1.25f, small);
    }
}
