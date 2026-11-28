package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** A small ring for a chat's top bar, filling up clockwise from the top (issue #99; it was a speedometer): how much of the plan's tighter window (5-hour or weekly) is used. */
final class UsageGauge extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private int percent;

    UsageGauge(Context c) {
        super(c);
        float w = 2.5f * c.getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{track, fill}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
    }

    void set(int percent) {
        this.percent = Math.max(0, Math.min(100, percent));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float size = Ui.dp(getContext(), 20), pad = track.getStrokeWidth() / 2;
        float left = (getWidth() - size) / 2f, top = (getHeight() - size) / 2f;
        box.set(left + pad, top + pad, left + size - pad, top + size - pad);
        int color = percent >= 80 ? Ui.ERR : Ui.ACCENT;
        track.setColor(Theme.withAlpha(Ui.MUTED, 0x55));
        fill.setColor(color);
        c.drawArc(box, 0, 360, false, track);
        if (percent > 0) c.drawArc(box, -90, 360 * percent / 100f, false, fill);
    }
}
