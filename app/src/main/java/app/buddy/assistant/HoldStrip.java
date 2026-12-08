package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * What the composer shows while its mic is held, like WhatsApp's: a red mic blinking, the time,
 * and "‹ Slide to cancel" with a shine running left across it. Slid away, the mic jumps into a bin that closes.
 */
final class HoldStrip extends LinearLayout {
    private final ImageView mic;
    private final Bin bin;
    private final TextView time;
    private final Shine hint;
    private ValueAnimator blink;

    HoldStrip(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClipChildren(false);
        FrameLayout spot = new FrameLayout(c);
        spot.setClipChildren(false);
        // (as big as the bar's own bin)
        mic = icon(c, R.drawable.ms_mic, VoiceBar.REC_RED, 28);
        spot.addView(mic, new FrameLayout.LayoutParams(dp(c, 28), dp(c, 28), Gravity.CENTER));
        bin = new Bin(c);
        bin.setVisibility(GONE);
        spot.addView(bin, new FrameLayout.LayoutParams(dp(c, 28), dp(c, 28), Gravity.CENTER));
        LayoutParams sp = new LayoutParams(dp(c, 32), dp(c, 32));
        sp.setMarginStart(dp(c, 8));
        addView(spot, sp);
        time = text(c, "0:00", 18, TEXT); // (as on WhatsApp: the app's sans, a little bigger)
        time.setTypeface(sans(c, 500));
        time.setFontFeatureSettings("tnum"); // (figures all as wide: the time doesn't jiggle)
        time.setSingleLine(true);
        LayoutParams tp = wrap();
        tp.setMarginStart(dp(c, 8));
        addView(time, tp);
        hint = new Shine(c);
        hint.setText("‹  " + c.getString(R.string.voice_bar_slide_cancel));
        hint.setTextSize(14);
        hint.setTypeface(sans(c, 400));
        hint.setSingleLine(true);
        hint.setGravity(Gravity.CENTER);
        hint.setPaddingRelative(0, 0, dp(c, 10), 0);
        // its lane starts right after the time and cuts it there: slid left, it goes on up to the time, then under it
        FrameLayout lane = new FrameLayout(c) {
            @Override
            protected void dispatchDraw(Canvas canvas) { // (clipChildren only cuts a child to its own box: cut here)
                canvas.save();
                canvas.clipRect(0, 0, getWidth(), getHeight());
                super.dispatchDraw(canvas);
                canvas.restore();
            }

            @Override
            protected void onLayout(boolean changed, int l, int t, int r, int b) {
                int w = r - l, h = b - t, cw = hint.getMeasuredWidth(), ch = hint.getMeasuredHeight();
                // at its end (by the mic: the right, or the left in a right-to-left layout); too long, it starts at its start
                int x = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? Math.min(0, w - cw) : Math.max(0, w - cw);
                hint.layout(x, (h - ch) / 2, x + cw, (h + ch) / 2);
            }
        };
        lane.addView(hint, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        LayoutParams lp = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
        lp.setMarginStart(dp(c, 40)); // (it goes out of sight some way after the time, as on WhatsApp)
        addView(lane, lp);
    }

    void setTime(String t) {
        time.setText(t);
    }

    /** Shown: the mic blinks and the hint shines; hidden: all stops and resets. */
    void running(boolean on) {
        if (blink != null) blink.cancel();
        blink = null;
        hint.run(on);
        mic.animate().cancel();
        bin.animate().cancel();
        time.animate().cancel();
        time.animate().setStartDelay(0);
        time.setAlpha(1f);
        if (lid != null) lid.cancel();
        mic.setAlpha(1f);
        mic.setTranslationY(0);
        mic.setRotation(0);
        mic.setScaleX(1f);
        mic.setScaleY(1f);
        mic.setVisibility(VISIBLE);
        bin.setVisibility(GONE);
        bin.setTranslationY(0);
        bin.setAlpha(1f);
        bin.setLid(0);
        slide(0);
        if (!on) return;
        blink = ValueAnimator.ofFloat(1f, 0.2f);
        blink.setDuration(550);
        blink.setRepeatMode(ValueAnimator.REVERSE);
        blink.setRepeatCount(ValueAnimator.INFINITE);
        blink.addUpdateListener(a -> mic.setAlpha((float) a.getAnimatedValue()));
        blink.start();
    }

    /** How far the thumb went toward cancelling, 0..1: the hint follows it and fades. */
    void slide(float left) {
        float d = getResources().getDisplayMetrics().density;
        hint.setTranslationX(MicRules.startward(getLayoutDirection() == LAYOUT_DIRECTION_RTL) * left * 110 * d); // with the thumb
        hint.setAlpha(1 - left * 0.5f);
    }

    private ValueAnimator lid;

    /**
     * Slid away, as on WhatsApp: the red mic jumps high up, turning round; a grey bin comes up in its place and opens
     * its lid; the mic falls in, the lid shuts, and the bin drops down out of sight; then {@code then}.
     */
    void binIt(Runnable then) {
        if (blink != null) blink.cancel();
        blink = null;
        hint.animate().alpha(0f).setDuration(150).start();
        time.setAlpha(0f); // the time stops and goes at once
        float d = getResources().getDisplayMetrics().density;
        mic.setAlpha(1f);
        mic.setRotation(0);
        bin.setLid(0);
        bin.setVisibility(VISIBLE);
        bin.setAlpha(0f);
        bin.setTranslationY(36 * d);
        // up, turning once all round
        // (about 1.6 s in all: 560 up, 440 down, 160 the lid, 80 + 360 the bin going)
        mic.animate().translationY(-125 * d).rotation(-360f).setDuration(560)
                .setInterpolator(new DecelerateInterpolator()).withEndAction(() -> {
                    // down into the bin, upright (the whole turn was made going up), getting smaller
                    mic.animate().translationY(0).scaleX(0.5f).scaleY(0.5f).setDuration(440)
                            .setInterpolator(new AccelerateInterpolator()).withEndAction(() -> {
                                mic.setVisibility(INVISIBLE); // in
                                animateLid(0f, 160, () -> // shut, then down out of sight
                                        bin.animate().translationY(90 * d).setStartDelay(80).setDuration(360)
                                                .setInterpolator(new AccelerateInterpolator()).withEndAction(() -> {
                                                    bin.animate().setStartDelay(0);
                                                    bin.setVisibility(GONE);
                                                    mic.setRotation(0);
                                                    mic.setScaleX(1f);
                                                    mic.setScaleY(1f);
                                                    mic.setTranslationY(0);
                                                    if (then != null) then.run();
                                                }).start());
                            }).start();
                }).start();
        // meanwhile the bin comes up where the mic was and opens
        bin.animate().translationY(0).alpha(1f).setStartDelay(160).setDuration(300)
                .setInterpolator(new DecelerateInterpolator()).withEndAction(() -> {
                    bin.animate().setStartDelay(0);
                    animateLid(1f, 200, null);
                }).start();
    }

    private void animateLid(float to, long ms, Runnable end) {
        if (lid != null) lid.cancel();
        lid = ValueAnimator.ofFloat(bin.lidOpen(), to);
        lid.setDuration(ms);
        lid.addUpdateListener(a -> bin.setLid((float) a.getAnimatedValue()));
        if (end != null) lid.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (!cancelled) end.run();
            }
        });
        lid.start();
    }

    /** A grey bin drawn in two parts, so its lid can open (turning up on its left end). */
    private static final class Bin extends android.view.View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float open;

        Bin(Context c) {
            super(c);
            p.setColor(MUTED);
        }

        float lidOpen() {
            return open;
        }

        void setLid(float f) {
            open = f;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float u = getWidth() / 24f; // (drawn on a 24-unit grid, like the icons)
            // body
            c.drawRoundRect(6 * u, 8.5f * u, 18 * u, 21 * u, 1.6f * u, 1.6f * u, p);
            // lid with its handle, up to 40 degrees open around its left end
            c.save();
            c.rotate(-40f * open, 4.5f * u, 7 * u);
            c.drawRoundRect(4.5f * u, 5.2f * u, 19.5f * u, 7 * u, 0.8f * u, 0.8f * u, p);
            c.drawRoundRect(9.5f * u, 3.4f * u, 14.5f * u, 5.6f * u, 0.8f * u, 0.8f * u, p);
            c.restore();
        }
    }

    /** Text with a darker band running right to left across it, in a loop. */
    private static final class Shine extends TextView {
        private ValueAnimator run;
        private float phase;

        /** The darker band running over the text. */
        /** The band: the text's grey taken halfway to the background (darker in the dark theme, lighter in the light). */
        private static int shadeColor() {
            int a = MUTED, b = BG;
            float k = 0.6f;
            int r = Math.round(((a >> 16) & 255) * (1 - k) + ((b >> 16) & 255) * k);
            int g = Math.round(((a >> 8) & 255) * (1 - k) + ((b >> 8) & 255) * k);
            int bl = Math.round((a & 255) * (1 - k) + (b & 255) * k);
            return 0xFF000000 | (r << 16) | (g << 8) | bl;
        }

        Shine(Context c) {
            super(c);
            setTextColor(MUTED);
        }

        @Override
        protected void onMeasure(int w, int h) { // its whole text, never cut short by its lane
            super.onMeasure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), h);
        }

        void run(boolean on) {
            if (run != null) run.cancel();
            run = null;
            phase = -1;
            setAlpha(1f);
            if (on) {
                run = ValueAnimator.ofFloat(0f, 1f);
                run.setDuration(1600); // (one pass every 1.6 s)
                run.setRepeatCount(ValueAnimator.INFINITE);
                run.setInterpolator(new LinearInterpolator());
                run.addUpdateListener(a -> {
                    phase = (float) a.getAnimatedValue();
                    invalidate();
                });
                run.start();
            }
            invalidate();
        }

        private final android.graphics.Paint shade = new android.graphics.Paint();

        {
            shade.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (phase < 0 || w <= 0) {
                super.onDraw(canvas);
                return;
            }
            // the text, then the band painted over its letters only (whatever the text's own paint does)
            float sx = getScrollX(), sy = getScrollY();
            int saved = canvas.saveLayer(sx, sy, sx + w, sy + h, null);
            super.onDraw(canvas);
            // upright and leaning a little, from past the right edge to past the left one
            float band = getTextSize() * 2.4f, x = sx + w + band - phase * (w + 2 * band);
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) x = 2 * sx + w - x - band; // (left to right there: toward cancel)
            float lean = 0.27f; // (about 15 degrees)
            int band0 = shadeColor(), clear = band0 & 0x00FFFFFF;
            shade.setShader(new LinearGradient(x, sy, x + band, sy + band * lean, new int[]{clear, band0, clear},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(sx, sy, sx + w, sy + h, shade);
            canvas.restoreToCount(saved);
        }
    }
}
