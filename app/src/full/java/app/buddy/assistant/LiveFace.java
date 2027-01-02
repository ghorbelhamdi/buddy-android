package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Buddy on the bubble, moving (see FaceMoves for when): its own face, or a still picture of the user's, which moves as a
 * whole. Its own face's body and cheeks are a drawing (bubble_face_blank); eyes, mouth and dots are drawn here, at rest
 * exactly as in bubble_face and its sisters, which everything else goes on showing. Each frame is asked for by the drawing of the one before, so nothing runs while the
 * bubble is hidden or the screen is off. With the phone's animations off, or its battery saver on, it stands still.
 */
final class LiveFace extends Drawable implements Animatable {
    private static final int DARK = 0xFF4A3228, ACCENT = 0xFFE07850, TONGUE = 0xFFF07864;
    /** The user's picture, or null for Buddy's own face. */
    final Drawable picture;
    private final Drawable body;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final FaceMoves moves = new FaceMoves();
    private final FaceMoves.Pose pose = new FaceMoves.Pose();
    private final Runnable tick = this::onDue;
    private final PowerManager power;
    private boolean running;
    /** When the next frame is due, or NONE. */
    private long due = FaceMoves.NONE;
    private int alpha = 255;

    LiveFace(Context c, Drawable picture) {
        this.picture = picture;
        power = c.getSystemService(PowerManager.class);
        body = picture != null ? picture : c.getDrawable(R.drawable.bubble_face_blank).mutate();
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(DARK);
        pose.rest(moves.mood());
    }

    /** Shows the face of one of the still drawings; loop: it moves by itself, not only when greeted (start). */
    void show(int res, boolean loop) {
        FaceMoves.Mood m = res == R.drawable.bubble_face_thinking ? FaceMoves.Mood.WORKING
                : res == R.drawable.bubble_face_paused ? FaceMoves.Mood.PAUSED
                : res == R.drawable.bubble_face_fired ? FaceMoves.Mood.DRAGGED
                : res == R.drawable.bubble_face_brace ? FaceMoves.Mood.BRACED : FaceMoves.Mood.IDLE;
        // (without a frame due it had stopped for the animations or the battery saver: on again when they are)
        if (moves.set(m, loop, now()) || loop && due == FaceMoves.NONE && running && isVisible() && !still()) tick();
    }

    /** The phone's animations are off, or its battery saver is on. */
    boolean still() {
        return !ValueAnimator.areAnimatorsEnabled() || power != null && power.isPowerSaveMode();
    }

    void setCalm(boolean on) {
        moves.calm(on);
    }

    void cheer() {
        moves.cheer(now());
        tick();
    }

    private static long now() {
        return SystemClock.uptimeMillis();
    }

    /** Views run what is scheduled up to 10 ms early: at 120 Hz that would be a display frame too soon, 40 a second. */
    private void onDue() {
        if (due != FaceMoves.NONE && now() < due - 4) scheduleSelf(tick, due);
        else tick();
    }

    /** One frame. The next one is scheduled once this one is drawn (draw). */
    private void tick() {
        unscheduleSelf(tick);
        long now = now(), next = FaceMoves.NONE;
        if (running && isVisible() && !still()) next = moves.frame(now, pose);
        else pose.rest(moves.mood());
        due = next == FaceMoves.NONE ? next : now + next;
        invalidateSelf();
    }

    /** It comes on, or the phone was unlocked. */
    @Override
    public void start() {
        running = true;
        moves.greet(now());
        tick();
    }

    @Override
    public void stop() {
        running = false;
        tick();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (changed) tick(); // (hidden: the frame that was due is dropped)
        return changed;
    }

    @Override
    public void draw(Canvas c) {
        if (due != FaceMoves.NONE) {
            unscheduleSelf(tick);
            scheduleSelf(tick, due);
        }
        Rect b = getBounds();
        int save = alpha == 255 ? c.save() : c.saveLayerAlpha(b.left, b.top, b.right, b.bottom, alpha);
        if (picture != null) { // (its shadow goes with it)
            float x = b.exactCenterX(), y = b.bottom - b.height() * 0.1f;
            c.translate(pose.shake * b.width() / 56f, 0);
            c.rotate(pose.tilt, x, y);
            c.scale(1, pose.tall, x, y);
        }
        body.setBounds(b);
        body.draw(c);
        if (picture != null) {
            c.restoreToCount(save);
            return;
        }
        c.translate(b.left, b.top);
        c.scale(b.width() / 56f, b.height() / 56f);
        c.translate(-26 + pose.shake, -29); // (the drawings' own coordinates)
        switch (moves.mood()) {
            case WORKING:
                eyes(c);
                fill.setColor(ACCENT);
                for (int i = 0; i < 3; i++) c.drawCircle(48 + 6 * i, 57 - pose.dots[i], 2.1f, fill);
                break;
            case PAUSED:
                eyes(c);
                fill.setColor(ACCENT);
                c.drawRoundRect(50.4f, 53, 52.6f, 61, 1.1f, 1.1f, fill);
                c.drawRoundRect(55.4f, 53, 57.6f, 61, 1.1f, 1.1f, fill);
                break;
            case BRACED:
                line.setStrokeWidth(2.6f);
                path.rewind();
                path.moveTo(41, 44);
                path.lineTo(48, 48);
                path.lineTo(41, 52);
                path.moveTo(67, 44);
                path.lineTo(60, 48);
                path.lineTo(67, 52);
                c.drawPath(path, line);
                line.setStrokeWidth(2.2f);
                path.rewind();
                path.moveTo(46, 59);
                float[] x = {2.7f, 2.7f, 2.6f, 2.7f, 2.7f, 2.6f};
                for (int i = 0; i < 6; i++) path.rLineTo(x[i], i % 2 == 0 ? -2 : 2);
                c.drawPath(path, line);
                break;
            case DRAGGED:
                eyes(c);
                c.scale(1, pose.mouth, 54, 53.5f);
                mouth(c, 8.5f, 53.5f, 5.6f, 4.7f, 9.2f);
                tongue(c, 4.5f, 60.2f, 1.3f, 1.4f, 2.8f, 2, 1.2f, 1.8f);
                break;
            default:
                eyes(c);
                c.scale(1, pose.mouth, 54, 54.5f);
                mouth(c, 6.5f, 54.5f, 4.2f, 3.6f, 7);
                tongue(c, 3.4f, 59.7f, 1, 1, 2.1f, 1.5f, 0.9f, 1.3f);
        }
        c.restoreToCount(save);
    }

    /** Both eyes: a happy arc, flattening to a line, which opens to a round eye. */
    private void eyes(Canvas c) {
        for (int i = 0; i < 2; i++) {
            float x = 45 + 18 * i, e = pose.eyes[i];
            if (e <= FaceMoves.EYE_LINE) {
                float k = e / FaceMoves.EYE_LINE, y = 48.5f - k; // (a line at 47.5, where the open eyes are)
                path.rewind();
                path.moveTo(x - 4, y);
                path.quadTo(x, 43.6f + 3.9f * k, x + 4, y);
                line.setStrokeWidth(2.5f);
                c.drawPath(path, line);
            } else {
                float k = (e - FaceMoves.EYE_LINE) / (1 - FaceMoves.EYE_LINE);
                float rx = 5.25f + (2.6f - 5.25f) * k, ry = 1.25f + (2.6f - 1.25f) * k;
                float cx = x + pose.lookX, cy = 47.5f + pose.lookY;
                fill.setColor(DARK);
                c.drawRoundRect(cx - rx, cy - ry, cx + rx, cy + ry, ry, ry, fill); // (round when rx is ry)
            }
        }
    }

    /** An open smile: flat on top, w to each side, h deep. */
    private void mouth(Canvas c, float w, float y, float side, float bottom, float h) {
        path.rewind();
        path.moveTo(54 - w, y);
        path.lineTo(54 + w, y);
        path.cubicTo(54 + w, y + side, 54 + bottom, y + h, 54, y + h);
        path.cubicTo(54 - bottom, y + h, 54 - w, y + side, 54 - w, y);
        path.close();
        fill.setColor(DARK);
        c.drawPath(path, fill);
    }

    private void tongue(Canvas c, float w, float y, float x1, float y1, float x2, float down, float u, float up) {
        path.rewind();
        path.moveTo(54 - w, y);
        path.cubicTo(54 - w + x1, y + y1, 54 - w + x2, y + down, 54, y + down);
        path.cubicTo(54 + w - x2, y + down, 54 + w - x1, y + y1, 54 + w, y);
        path.cubicTo(54 + w - x1, y - u, 54 + w - x2, y - up, 54, y - up);
        path.cubicTo(54 - w + x2, y - up, 54 - w + x1, y - u, 54 - w, y);
        path.close();
        fill.setColor(TONGUE);
        c.drawPath(path, fill);
    }

    @Override
    public int getIntrinsicWidth() {
        return body.getIntrinsicWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return body.getIntrinsicHeight();
    }

    @Override
    public void setAlpha(int a) {
        if (alpha == a) return;
        alpha = a;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter f) { // (the bubble never tints Buddy)
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
