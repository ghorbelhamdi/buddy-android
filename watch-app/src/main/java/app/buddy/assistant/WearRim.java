package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * The ring round the edge: a piece for each chat that works, in its agent's colour, the time that is left on a card, or
 * how loud the microphone hears. On a watch with a flat bottom the ring leaves out the part that can't be seen: what is
 * drawn as going round jumps over it, so a clock never seems to stand still there.
 *
 * It moves by about fifteen pictures a second, and not at all while nobody can see it.
 */
final class WearRim extends View implements Runnable {
    private static final int FRAME_MS = 66, CLOCK_MS = 200, TURN_MS = 7000;
    private static final int TRACK = WearUi.CARD;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ring = new RectF();
    private int[] colors = new int[8];
    private float[] from = new float[8], length = new float[8];
    private int count;
    private float radius = 219, thick = 10;
    private boolean track = true, turns, runs;
    private long ends, lasts;
    private float loud = 1;

    WearRim(Context c) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    WearRim size(float radius, float thick) {
        this.radius = radius;
        this.thick = thick;
        return this;
    }

    WearRim track(boolean on) {
        track = on;
        return this;
    }

    WearRim clear() {
        count = 0;
        ends = 0;
        invalidate();
        return this;
    }

    /** A piece that starts so many degrees from the top, clockwise. */
    WearRim arc(int color, float start, float degrees) {
        if (count < colors.length) {
            colors[count] = color;
            from[count] = start;
            length[count++] = degrees;
        }
        invalidate();
        return this;
    }

    /** Whether the pieces go round. */
    WearRim turning(boolean on) {
        turns = on;
        wake();
        return this;
    }

    /** One piece that gets shorter until the time is over: left and all are in milliseconds. */
    WearRim clock(int color, long left, long all) {
        clear().arc(color, 0, 0);
        ends = SystemClock.elapsedRealtime() + left;
        lasts = Math.max(1, all);
        wake();
        return this;
    }

    /** How loud it is, from 0 to 1. */
    void loud(float level) {
        if (Math.abs(level - loud) < 0.04f) return;
        loud = level;
        invalidate();
    }

    private boolean moves() {
        return (turns && count > 0 || ends > 0) && isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown()
                && hasWindowFocus(); // (under another screen it is still "visible", and would use up the battery there)
    }

    private void wake() {
        if (runs || !moves()) return;
        runs = true;
        postDelayed(this, FRAME_MS);
    }

    @Override
    public void run() {
        runs = false;
        if (!moves()) return;
        invalidate();
        if (WearUi.still(getContext()) && ends == 0) return;
        runs = true;
        postDelayed(this, turns ? FRAME_MS : CLOCK_MS);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        wake();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(this);
        runs = false;
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        wake();
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        wake();
    }

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        wake();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float middle = WearUi.width / 2f, r = radius * WearUi.width / WearUi.DESIGN;
        ring.set(middle - r, middle - r, middle + r, middle + r);
        paint.setStrokeWidth(thick * WearUi.width / WearUi.DESIGN);
        // half of what is hidden at the bottom, in degrees
        float below = WearUi.height - paint.getStrokeWidth() / 2 - middle;
        float hidden = below >= r ? 0 : (float) Math.toDegrees(Math.acos(Math.max(0, below / r)));
        if (track) piece(canvas, TRACK, 0, 360, hidden);
        float turned = turns && !WearUi.still(getContext()) ? SystemClock.uptimeMillis() % TURN_MS * 360f / TURN_MS : 0;
        if (ends > 0) length[0] = 360f * Math.max(0, Math.min(1, (ends - SystemClock.elapsedRealtime()) / (float) lasts));
        for (int i = 0; i < count; i++) {
            if (length[i] > 0) piece(canvas, colors[i], from[i] + turned, length[i], hidden);
        }
    }

    /** Draws degrees of the ring as if the hidden part didn't exist: 360 are all that can be seen. */
    private void piece(Canvas canvas, int color, float start, float degrees, float hidden) {
        paint.setColor(color);
        if (loud < 1) paint.setAlpha(color == TRACK ? 255 : Math.round(255 * (0.45f + 0.55f * loud)));
        if (hidden == 0) {
            if (degrees >= 360) canvas.drawCircle(ring.centerX(), ring.centerY(), ring.width() / 2, paint);
            else canvas.drawArc(ring, start - 90, degrees, false, paint);
            return;
        }
        float half = 180 - hidden, scale = half / 180;
        start = (start % 360 + 360) % 360 * scale;
        float end = start + Math.min(360, degrees) * scale;
        // the two sides in turn: right, left, and both again for a piece that goes over the top
        for (int i = 0; i < 4; i++) {
            float a = Math.max(start, i * half), b = Math.min(end, (i + 1) * half);
            if (b > a) canvas.drawArc(ring, a + (i % 2 == 1 ? 2 * hidden : 0) - (i > 1 ? 2 * half : 0) - 90, b - a, false, paint);
        }
    }
}
