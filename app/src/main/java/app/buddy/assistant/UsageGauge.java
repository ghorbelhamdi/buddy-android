package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * A ring in a chat's top bar (issue #99): how much of the agent's fullest count is LEFT, as every number beside it says.
 * It empties as the plan is used; nothing left is a red ring with no arc.
 */
final class UsageGauge extends View {
    /** Its colour at this use: the accent, amber from 80%, red when nothing is left (the sheet's bars too). */
    static int color(int used) {
        return used >= 100 ? Ui.ERR : used >= 80 ? Ui.WARN : Ui.ACCENT;
    }

    private static final int SIZE_DP = 20;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private int used;

    UsageGauge(Context c) {
        super(c);
        for (Paint p : new Paint[]{track, fill}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.5f * c.getResources().getDisplayMetrics().density);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
    }

    /** used: percent. */
    void set(int used) {
        this.used = Math.max(0, Math.min(100, used));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float size = Ui.dp(getContext(), SIZE_DP), pad = track.getStrokeWidth() / 2;
        float l = (getWidth() - size) / 2f, t = (getHeight() - size) / 2f;
        box.set(l + pad, t + pad, l + size - pad, t + size - pad);
        track.setColor(used >= 100 ? Ui.ERR : Theme.withAlpha(Ui.MUTED, 0x55));
        fill.setColor(color(used));
        c.drawArc(box, 0, 360, false, track);
        if (used < 100) c.drawArc(box, -90, 360 * (100 - used) / 100f, false, fill);
    }
}
