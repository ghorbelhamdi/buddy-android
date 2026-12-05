package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * The hold-to-record lock, drawn in two parts so its shackle can open a little: it rises,
 * its right leg coming out of the body, while the body stays.
 */
final class LockIcon extends View {
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG), shackle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arc = new Path();
    private float lift;

    LockIcon(Context c) {
        super(c);
        shackle.setStyle(Paint.Style.STROKE);
        shackle.setStrokeCap(Paint.Cap.ROUND);
        setColor(Ui.TEXT);
    }

    void setColor(int color) {
        body.setColor(color);
        shackle.setColor(color);
        invalidate();
    }

    /** How far (px) the shackle is up out of the body: 0 shut. */
    void setLift(float px) {
        if (px == lift) return;
        lift = px;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float u = getWidth() / 24f; // (drawn on a 24-unit grid, like the icons)
        c.drawRoundRect(5 * u, 10.5f * u, 19 * u, 21.5f * u, 2.4f * u, 2.4f * u, body);
        shackle.setStrokeWidth(2.3f * u);
        // the shackle only rises: its left leg stays in the body (it gets longer), its right one comes out
        arc.reset();
        arc.moveTo(8.3f * u, 11f * u + lift);
        arc.lineTo(8.3f * u, 7.4f * u);
        arc.arcTo(new RectF(8.3f * u, 3.7f * u, 15.7f * u, 11.1f * u), 180, 180);
        arc.lineTo(15.7f * u, 11f * u);
        c.save();
        c.translate(0, -lift);
        c.drawPath(arc, shackle);
        c.restore();
    }
}
