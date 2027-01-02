package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Buddy on the bubble, moving (see FaceMoves for when): its own face, or a still picture of the user's, which moves as a
 * whole. Its own face's body and cheeks are a drawing (bubble_face_blank); eyes, mouth and dots are drawn here, at rest
 * exactly as in bubble_face and its sisters, which everything else goes on showing. As a hologram (Settings) either
 * floats over a light, with a line going over it, sparks, and rings of its own in place of RingView's. Each frame is asked for by the drawing of the one before, so nothing runs while the
 * bubble is hidden or the screen is off. With the phone's animations off, or its battery saver on, it stands still.
 */
final class LiveFace extends Drawable implements Animatable {
    private static final int DARK = 0xFF4A3228, ACCENT = 0xFFE07850, TONGUE = 0xFFF07864, HOLO = 0xFF22BDF5, HOLO_LIGHT = 0xFFB8F0FF;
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
    private boolean rings;
    /** Told when a moving hologram stands still for the battery saver: something else has to show that an agent works. */
    private final Runnable stilled;
    private final Paint beam = new Paint(Paint.ANTI_ALIAS_FLAG), light = new Paint(Paint.ANTI_ALIAS_FLAG), scan = new Paint(),
            arc = new Paint(Paint.ANTI_ALIAS_FLAG), spark = new Paint(Paint.ANTI_ALIAS_FLAG);

    LiveFace(Context c, Drawable picture, Runnable stilled) {
        this.picture = picture;
        this.stilled = stilled;
        power = c.getSystemService(PowerManager.class);
        body = picture != null ? picture : c.getDrawable(R.drawable.bubble_face_blank).mutate();
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(DARK);
        // the hologram's light, in the drawing's 56 by 56, its middle bottom at 0,0
        light.setShader(new RadialGradient(0, 0, 18, new int[]{0xFFD8F8FF, HOLO, HOLO & 0xFFFFFF}, new float[]{0, 0.35f, 1}, Shader.TileMode.CLAMP));
        beam.setShader(new LinearGradient(0, 2, 0, -40, HOLO & 0x77FFFFFF, HOLO & 0xFFFFFF, Shader.TileMode.CLAMP));
        scan.setShader(new LinearGradient(0, -9, 0, 1, new int[]{HOLO & 0xFFFFFF, HOLO & 0x99FFFFFF, HOLO_LIGHT, HOLO & 0xFFFFFF},
                new float[]{0, 0.8f, 0.9f, 1}, Shader.TileMode.CLAMP));
        scan.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)); // (only on Buddy)
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setColor(HOLO);
        spark.setColor(HOLO);
        moves.rest(pose);
    }

    /**
     * Shows the face of one of the still drawings. loop: it moves by itself, not only when greeted (start); holo: as a
     * hologram; rings: that has its rings at work.
     */
    void show(int res, boolean loop, boolean holo, boolean rings) {
        if (this.rings != rings) {
            this.rings = rings;
            invalidateSelf();
        }
        FaceMoves.Mood m = res == R.drawable.bubble_face_thinking ? FaceMoves.Mood.WORKING
                : res == R.drawable.bubble_face_paused ? FaceMoves.Mood.PAUSED
                : res == R.drawable.bubble_face_fired ? FaceMoves.Mood.DRAGGED
                : res == R.drawable.bubble_face_brace ? FaceMoves.Mood.BRACED : FaceMoves.Mood.IDLE;
        // (without a frame due it had stopped for the animations or the battery saver: on again when they are)
        if (moves.set(m, loop, holo, now()) || loop && due == FaceMoves.NONE && running && isVisible() && !still()) tick();
    }

    /** It is a hologram that moves now: its floating and its rings say that an agent works. */
    boolean hologram() {
        return moves.holo() && moves.loops() && !still();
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
        else {
            if (due != FaceMoves.NONE && running && isVisible() && moves.holo() && moves.loops()) stilled.run();
            moves.rest(pose);
        }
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
        int whole = c.save();
        float unit = Math.max(b.width(), b.height()) / 56f, work = Math.max(0, pose.glow - FaceMoves.HOLO_REST) / (1 - FaceMoves.HOLO_REST);
        if (pose.glow > 0) under(c, b, unit, work);
        c.translate(0, -pose.rise * unit);
        float room = 6 * unit; // (a lean, a picture's shadow)
        int save = alpha == 255 && pose.scan < 0 ? c.save()
                : c.saveLayerAlpha(b.left - room, b.top - room, b.right + room, b.bottom + room, alpha);
        buddy(c, b);
        c.restoreToCount(save);
        c.restoreToCount(whole);
        if (pose.glow > 0 && work > 0) sparks(c, b, unit, work);
    }

    /** The light it floats over, and at work its rings, behind it. */
    private void under(Canvas c, Rect b, float unit, float work) {
        int save = c.save();
        c.translate(b.exactCenterX(), b.bottom);
        c.scale(unit, unit);
        path.rewind();
        path.moveTo(-11, 2);
        path.lineTo(-25, -40);
        path.lineTo(25, -40);
        path.lineTo(11, 2);
        path.close();
        beam.setAlpha(Math.round(alpha * pose.glow));
        c.drawPath(path, beam);
        c.translate(0, 2);
        c.scale(1, 0.24f);
        light.setAlpha(Math.round(alpha * (0.3f + 0.7f * pose.glow)));
        c.drawCircle(0, 0, 18, light);
        c.restoreToCount(save);
        if (!rings || work == 0 || moves.mood() != FaceMoves.Mood.WORKING) return;
        save = c.save();
        c.translate(b.exactCenterX(), b.exactCenterY());
        c.scale(unit, unit);
        float turn = now() % 36_000 / 10f; // (degrees: once round in 3.6 s, and whole again every 36 s)
        arc.setAlpha(Math.round(alpha * 0.9f * work));
        arc.setStrokeWidth(1.5f);
        for (int i = 0; i < 2; i++) c.drawArc(-34, -34, 34, 34, turn + 180 * i, 62, false, arc);
        arc.setStrokeWidth(0.9f);
        arc.setAlpha(Math.round(alpha * 0.6f * work));
        c.drawArc(-36.5f, -36.5f, 36.5f, 36.5f, 40 - turn / 2, 110, false, arc);
        for (int i = 0; i < 9; i++) { // a scale, as on a dial
            double at = Math.toRadians(200 - turn / 2 + 9 * i);
            float x = (float) Math.cos(at), y = (float) Math.sin(at);
            c.drawLine(x * 35.2f, y * 35.2f, x * (i % 4 == 0 ? 38 : 36.8f), y * (i % 4 == 0 ? 38 : 36.8f), arc);
        }
        c.restoreToCount(save);
    }

    /** Small stars going up in the light. */
    private void sparks(Canvas c, Rect b, float unit, float work) {
        int save = c.save();
        c.translate(b.exactCenterX(), b.bottom);
        c.scale(unit, unit);
        float t = now() % 100_000 / 1000f;
        for (int i = 0; i < 7; i++) {
            float way = (t * 0.45f + i * 0.37f) % 1, size = 2.6f - 1.3f * way - (i % 3) * 0.4f;
            float x = (i % 2 == 0 ? -1 : 1) * (17 + 2.6f * i % 9 + 7 * way), y = 2 - 48 * way;
            spark.setAlpha(Math.round(alpha * work * (float) Math.sin(Math.PI * way)));
            path.rewind();
            path.moveTo(x, y - size);
            path.quadTo(x, y, x + size, y);
            path.quadTo(x, y, x, y + size);
            path.quadTo(x, y, x - size, y);
            path.quadTo(x, y, x, y - size);
            c.drawPath(path, spark);
        }
        c.restoreToCount(save);
    }

    /** Buddy itself, and the line that goes over it. */
    private void buddy(Canvas c, Rect b) {
        int save = c.save();
        face(c, b);
        c.restoreToCount(save);
        if (pose.scan < 0) return;
        float unit = Math.max(b.width(), b.height()) / 56f;
        c.translate(b.exactCenterX(), b.top + (b.height() + 12 * unit) * pose.scan);
        c.scale(unit, unit);
        scan.setAlpha(Math.round(200 * Math.min(1, pose.glow)));
        c.drawRect(-34, -9, 34, 1, scan);
    }

    private void face(Canvas c, Rect b) {
        if (picture != null) { // (its shadow goes with it)
            float x = b.exactCenterX(), y = b.bottom - b.height() * 0.1f;
            c.translate(pose.shake * b.width() / 56f, 0);
            c.rotate(pose.tilt, x, y);
            c.scale(1, pose.tall, x, y);
        }
        body.setBounds(b);
        body.draw(c);
        if (picture != null) return;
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
