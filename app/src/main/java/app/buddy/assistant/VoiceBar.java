package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * What the composer turns into while you talk (like a voice message in a messenger): cancel, a live
 * waveform of the microphone, a timer or status, and send. Words heard so far show above it. In a live voice call
 * (see CodexLive) it says "Live" and has End instead (cancel), the waveform shows both sides, the line what's said.
 */
final class VoiceBar extends LinearLayout {
    interface Actions {
        void cancel();

        void send();

        /** Stop: listening ends, the words go to the box, not sent. */
        void stop();
    }

    private final TextView heard, status;
    private final android.widget.ScrollView heardBox;
    private final Wave wave;
    /** The buttons, and what shows instead while the mic is held (not in a live call). */
    private LinearLayout controls, lockCol, topRow;
    private android.widget.FrameLayout lockBox;
    private TextView holdHint;
    private ImageView lockArrow;
    private LockIcon lockIcon;
    /** In the composer while held (useHintIn), or null: then the hint shows in this bar. */
    private HoldStrip strip;
    private ImageButton sendButton;
    private long started, pausedAt, stateSince;
    private Pen pen;
    private float micCx = -1, micCy;
    private LinearLayout pauseButton;
    private ImageButton trashButton;
    private Runnable clearAll;
    private boolean undoShown;
    private ImageButton redoButton;
    private Runnable onRedo;
    private boolean redoCan;

    void onRedo(Runnable r) {
        onRedo = r;
    }

    /** Redo can put something back (else it's dimmed). */
    void setRedo(boolean can) {
        if (redoButton == null) return;
        redoCan = can;
        redoButton.setVisibility(undoShown || can ? VISIBLE : GONE); // (beside Delete too, back there by Undo)
        redoButton.setEnabled(can);
        redoButton.setAlpha(can ? 1f : 0.35f);
    }

    void onClearAll(Runnable r) {
        clearAll = r;
    }
    private ImageView pauseIcon;
    private TextView pauseText;
    private String state; // null: recording (timer shows)
    /** The mic by hand's recording (ManualMic): a status shows as the pen; hands-free, as its words, as before. */
    private boolean byHand;

    /** This recording is the mic by hand's (until the next begin). */
    void byHand() {
        byHand = true;
        tick();
    }

    VoiceBar(Context c, Actions a) {
        this(c, a, false);
    }

    VoiceBar(Context c, Actions a, boolean live) {
        super(c);
        setOrientation(VERTICAL);
        heard = text(c, "", 14, MUTED);
        heard.setPaddingRelative(dp(c, 14), dp(c, 8), dp(c, 14), 0);
        // All the words, in a box of about four lines that keeps the latest in sight (it was the
        // first three lines only: a long dictation's new words weren't seen)
        heardBox = new Capped(c, heard.getLineHeight() * 4 + dp(c, 8));
        heardBox.setVerticalScrollBarEnabled(false);
        heardBox.addView(heard, new android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        heardBox.setVisibility(GONE);
        addView(heardBox, full());

        if (!live) { // Like WhatsApp's: the time and the waves, then Delete, Stop and Send
            LinearLayout main = row(c);
            main.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left = column(c);
            LinearLayout top = row(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.setPaddingRelative(dp(c, 14), dp(c, 4), dp(c, 8), 0);
            status = text(c, "", 16, TEXT); // The app's sans, a little bigger
            status.setTypeface(sans(c, 500));
            status.setFontFeatureSettings("tnum");
            status.setSingleLine(true);
            top.addView(status, wrap());
            pen = new Pen(c); // In the time's place while the words are being worked out
            pen.setVisibility(GONE);
            top.addView(pen, new LayoutParams(dp(c, 40), dp(c, 24)));
            wave = new Wave(c);
            LayoutParams wp = new LayoutParams(0, dp(c, 28), 1);
            wp.setMarginStart(dp(c, 12));
            top.addView(wave, wp);
            LayoutParams tp = full();
            tp.bottomMargin = dp(c, 7); // The time and waves (and the bar's top) a little higher
            left.addView(top, tp);
            topRow = top;
            controls = row(c);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            controls.setPaddingRelative(dp(c, 4), dp(c, 6), dp(c, 4), dp(c, 4));
            ImageButton trash = new ImageButton(c);
            trashButton = trash;
            trash.setImageResource(R.drawable.ms_delete);
            trash.setContentDescription(c.getString(R.string.voice_bar_delete));
            trash.setScaleType(ImageView.ScaleType.CENTER);
            trash.setImageTintList(ColorStateList.valueOf(REC_RED));
            trash.setBackground(oval(REC_RED_SOFT));
            trash.setOnClickListener(v -> a.cancel());
            trash.setOnLongClickListener(v -> { // Undo held down empties the whole box
                if (clearAll == null || !undoShown) return false;
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                clearAll.run();
                return true;
            });
            controls.addView(trash, new LayoutParams(dp(c, 46), dp(c, 46))); // (all three as tall, in one line)
            ImageButton redo = new ImageButton(c); // Beside Undo, grey: it puts back
            redoButton = redo;
            redo.setImageResource(R.drawable.ms_redo);
            redo.setContentDescription(c.getString(R.string.voice_bar_redo));
            redo.setScaleType(ImageView.ScaleType.CENTER);
            redo.setImageTintList(ColorStateList.valueOf(TEXT));
            redo.setBackground(oval(CARD2));
            redo.setOnClickListener(v -> {
                if (onRedo != null) onRedo.run();
            });
            redo.setVisibility(GONE);
            LayoutParams rp = new LayoutParams(dp(c, 46), dp(c, 46));
            rp.setMarginStart(dp(c, 8));
            controls.addView(redo, rp);
            LinearLayout stop = row(c);
            stop.setGravity(Gravity.CENTER);
            stop.setBackground(rounded(c, CARD2, 22));
            stop.setForeground(c.getDrawable(ripple(c, false)));
            stop.setContentDescription(c.getString(R.string.voice_bar_pause_info));
            pauseButton = stop;
            pauseIcon = icon(c, R.drawable.ic_pause, TEXT, 22);
            stop.addView(pauseIcon, new LayoutParams(dp(c, 22), dp(c, 22)));
            TextView stopText = text(c, c.getString(R.string.voice_bar_pause), 15, TEXT);
            pauseText = stopText;
            stopText.setPaddingRelative(dp(c, 6), 0, 0, 0);
            stop.addView(stopText, wrap());
            stop.setOnClickListener(v -> a.stop());
            LayoutParams stp = new LayoutParams(0, dp(c, 46), 1);
            stp.leftMargin = stp.rightMargin = dp(c, 10);
            controls.addView(stop, stp);
            ImageButton send = new ImageButton(c);
            sendButton = send;
            send.setImageResource(R.drawable.ms_arrow_upward);
            send.setContentDescription(c.getString(R.string.voice_stop_and_send));
            send.setScaleType(ImageView.ScaleType.CENTER);
            send.setImageTintList(ColorStateList.valueOf(ManualMic.symbol()));
            send.setBackground(oval(ACCENT));
            send.setOnClickListener(v -> a.send());
            controls.addView(send, new LayoutParams(dp(c, 46), dp(c, 46))); // (as big as the mic)
            left.addView(controls, full());
            // held: "‹ Slide to cancel" where the buttons were, and the lock above the mic
            holdHint = text(c, "‹  " + c.getString(R.string.voice_bar_slide_cancel), 14, MUTED);
            holdHint.setGravity(Gravity.CENTER);
            holdHint.setVisibility(GONE);
            left.addView(holdHint, new LayoutParams(LayoutParams.MATCH_PARENT, dp(c, 52)));
            main.addView(left, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            // the lock: a tall capsule over the mic that rises with the thumb, shrinks to a circle, lights up and goes
            lockBox = new android.widget.FrameLayout(c);
            lockBox.setClipChildren(false);
            lockCol = column(c);
            lockCol.setClipChildren(false); // (the shackle, up, goes past the lock's own box)
            lockCol.setClipToPadding(false);
            lockCol.setGravity(Gravity.CENTER_HORIZONTAL);
            lockCol.setBackground(outlined(c, CARD, PILL_W / 2, OUTLINE, 1)); // (the composer's colour)
            lockCol.setPaddingRelative(0, dp(c, 14), 0, 0);
            lockCol.setContentDescription(c.getString(R.string.voice_bar_lock));
            lockIcon = new LockIcon(c);
            lockCol.addView(lockIcon, new LayoutParams(dp(c, 26), dp(c, 26)));
            lockArrow = icon(c, R.drawable.ms_expand_less, MUTED, 22);
            LayoutParams ap = new LayoutParams(dp(c, 22), dp(c, 22));
            ap.topMargin = dp(c, 14);
            lockCol.addView(lockArrow, ap);
            lockBox.addView(lockCol, new android.widget.FrameLayout.LayoutParams(dp(c, PILL_W), dp(c, PILL_H),
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            lockBox.setVisibility(GONE);
            LayoutParams lp = new LayoutParams(dp(c, PILL_W), dp(c, PILL_H + 20));
            lp.gravity = Gravity.BOTTOM; // (held, the bar has no height: the lock stands up from its bottom)
            main.setClipChildren(false);
            setClipChildren(false);
            lp.setMarginStart(dp(c, 6));
            lp.setMarginEnd(dp(c, 0));
            main.addView(lockBox, lp);
            addView(main, full());
            reachBottom(); // (no lit border)
            return;
        }
        LinearLayout row = row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        if (live) {
            View dot = new View(c);
            dot.setBackground(oval(ERR));
            LayoutParams dp = new LayoutParams(dp(c, 10), dp(c, 10));
            dp.setMarginStart(dp(c, 12));
            dp.setMarginEnd(dp(c, 6));
            row.addView(dot, dp);
            row.addView(monoText(c, c.getString(R.string.live_label), 12, ERR), wrap());
        }
        wave = new Wave(c);
        wave.call = true; // (only a live call's bar is built here)
        LayoutParams wp = new LayoutParams(0, dp(c, 32), 1);
        wp.leftMargin = wp.rightMargin = dp(c, 6);
        row.addView(wave, wp);
        status = monoText(c, "", 12, MUTED);
        status.setSingleLine(true);
        row.addView(status, wrap());
        if (live) {
            android.widget.Button end = button(c, c.getString(R.string.live_end), false);
            end.setTextColor(ERR);
            end.setBackground(rounded(c, ERR_SOFT, 10));
            end.setMinHeight(dp(c, 34));
            end.setMinimumHeight(dp(c, 34));
            end.setPaddingRelative(dp(c, 14), 0, dp(c, 14), 0);
            end.setOnClickListener(v -> a.cancel());
            LayoutParams ep = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(c, 34));
            ep.setMarginStart(dp(c, 8));
            ep.setMarginEnd(dp(c, 4));
            row.addView(end, ep);
            addView(row, full());
            setBackground(outlined(c, CARD, 26, ERR, 1));
            return;
        }
    }

    /** Recording starts now (or once a status like "Starting Claude…" is cleared). */
    void begin(String initialState) {
        started = System.currentTimeMillis();
        pausedAt = stateSince = 0;
        if (sendButton != null) sendButton.setImageTintList(ColorStateList.valueOf(ManualMic.symbol()));
        state = initialState;
        byHand = false;
        wave.live = initialState == null;
        heard.setText("");
        heardBox.setVisibility(GONE);
        hold(false);
        wave.reset();
        tick();
    }

    /** The timer counts from this moment (System.currentTimeMillis), e.g. when a live call started. */
    void since(long t) {
        started = t;
        tick();
    }

    void setState(String s) {
        if (controls != null) { // The time stands still while a status shows, then goes on
            long now = System.currentTimeMillis();
            if (s != null && state == null) stateSince = now;
            else if (s == null && state != null && stateSince != 0) {
                started += now - stateSince;
                stateSince = 0;
            }
        } else if (s == null && state != null) started = System.currentTimeMillis();
        state = s;
        wave.live = s == null;
        tick();
    }

    /** A live call's status (Listening…, Speaking…): shown beside the timer, the waveform stays live. */
    void setLiveStatus(String s) {
        liveStatus = s;
        tick();
    }

    private String liveStatus;

    void setHeard(String t) {
        heard.setText(t);
        heardBox.setVisibility(t == null || t.isEmpty() ? GONE : VISIBLE);
        heardBox.post(() -> heardBox.scrollTo(0, Math.max(0, heard.getHeight() - heardBox.getHeight()))); // the latest words
    }

    private static final int PILL_W = 54, PILL_H = 150;
    /** The recording's red (the bin, the held mic): livelier than the theme's error colour. */
    static final int REC_RED = 0xFFEF4452, REC_RED_SOFT = 0x29EF4452;
    /** The capsule's bottom, above the held mic's centre: tucked behind the mic, as on WhatsApp. */
    private static final int LOCK_GAP = 28;
    /** How far up the thumb goes to lock (as in ManualMic.attach), in dp. */
    static final int LOCK_DIST = 185; // (its last place: high up)
    /** How far the thumb goes up to lock: less than the lock itself travels, so it springs ahead of the thumb. */
    static final int LOCK_THUMB = 100;
    /** Past this much of the thumb's way it's locked: the lock snaps the rest of its way at once. */
    static final float LOCK_AT = 0.85f;
    /** How far the thumb goes left to delete. */
    static final int CANCEL_DIST = 110;

    /**
     * While held, the composer's own row (this box, by the thumb) shows the red mic, the time and
     * "‹ Slide to cancel"; this bar keeps only the words and the lock.
     */
    void useHintIn(android.widget.FrameLayout box) {
        if (controls == null) return;
        strip = new HoldStrip(getContext());
        strip.setVisibility(GONE);
        box.setClipChildren(false);
        box.setClipToPadding(false); // (the mic jumps out of it into the bin)
        box.addView(strip, new android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL));
    }

    /** The mic is held (the hint to slide and the lock show) or not (the buttons show). */
    void hold(boolean on) {
        if (controls == null) return;
        controls.setVisibility(on ? GONE : VISIBLE);
        if (strip != null) {
            holdHint.setVisibility(GONE);
            topRow.setVisibility(on ? GONE : VISIBLE);
            strip.setVisibility(on ? VISIBLE : GONE);
            strip.running(on);
            if (on) setBackground(null); // held: only the lock floats
            else reachBottom();
            if (on) heardBox.setVisibility(GONE); // (the words show in the box itself)
        } else holdHint.setVisibility(on ? VISIBLE : GONE);
        lockBox.setVisibility(on ? VISIBLE : GONE);
        if (!on) anchor(null);
        if (!fading) {
            lockCol.animate().cancel();
            lockCol.animate().setStartDelay(0); // (lockIt's delay would stay for the next animation)
            lockCol.setAlpha(1f);
            lockCol.setScaleX(1f);
            lockCol.setScaleY(1f);
        }
        holdProgress(0, 0);
        idle(false);
        if (on && !fading) intro();
    }

    // ------------------------------------------------------------------ the lock's look while held

    private float riseY, bobY, idleScale = 1f;
    private android.animation.ValueAnimator idleLoop;

    private void applyLockY() {
        if (!fading) lockCol.setTranslationY(riseY + bobY);
    }

    /** Pressed: the empty capsule at once; the lock rises into it from the mic (0.42 s); then it all idles. */
    private void intro() {
        float d = getResources().getDisplayMetrics().density;
        lockIcon.animate().cancel();
        lockArrow.animate().cancel();
        lockIcon.setTranslationY((PILL_H + LOCK_GAP - 27) * d); // (from the mic's centre, under the capsule)
        lockIcon.setAlpha(0f);
        lockArrow.setAlpha(0f);
        lockArrow.setTranslationY(0);
        lockIcon.animate().translationY(0).alpha(1f).setDuration(420)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).withEndAction(() -> {
                    if (lockBox.getVisibility() == VISIBLE && !fading) idle(true);
                }).start();
        lockArrow.animate().alpha(1f).setStartDelay(210).setDuration(260).withEndAction(() ->
                lockArrow.animate().setStartDelay(0)).start();
    }

    /**
     * Waiting at the top (period 1.25 s): the capsule bounces a few dp like a ball (arches, "nnnn"), the lock's body with
     * it and its shackle the other way (up as they come down); the arrow with them and on its own twice as fast.
     */
    private void idle(boolean on) {
        if (idleLoop != null) idleLoop.cancel();
        idleLoop = null;
        bobY = 0;
        idleScale = 1f;
        lockIcon.setLift(0);
        lockArrow.setTranslationY(0);
        applyLockY();
        if (!on) return;
        final float d = getResources().getDisplayMetrics().density;
        final long from = android.os.SystemClock.uptimeMillis();
        idleLoop = android.animation.ValueAnimator.ofFloat(0f, 1f);
        idleLoop.setDuration(1250);
        idleLoop.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        idleLoop.setInterpolator(new android.view.animation.LinearInterpolator());
        idleLoop.addUpdateListener(a -> {
            float p = (float) a.getAnimatedValue(), q = (2 * p) % 1f;
            // (eased in over the first 0.4 s, so nothing jumps; and gone while dragged)
            float k = idleScale * Math.min(1f, (android.os.SystemClock.uptimeMillis() - from) / 400f);
            float h = 4 * p * (1 - p), amp = 2.5f * d * k; // a ball's bounce: 0 on the ground, 1 at the top
            bobY = -h * amp;
            applyLockY();
            lockIcon.setLift(2 * amp * (1 - h)); // (as much the other way: still up out of the body)
            lockArrow.setTranslationY(-4 * q * (1 - q) * 2.5f * d * k);
        });
        idleLoop.start();
    }

    // ------------------------------------------------------------------ the composer: the lock in it, its edge

    private View composer;
    private android.animation.ValueAnimator spring;

    /**
     * The composer the mic is in. The lock goes inside it, first, so it's drawn over the composer
     * but under its mic; and its right edge can follow the mic slid left.
     */
    void useComposer(android.view.ViewGroup box) {
        if (lockBox == null) return;
        composer = box;
        if (lockBox.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) lockBox.getParent()).removeView(lockBox);
        float d = getResources().getDisplayMetrics().density;
        box.addView(lockBox, 0, new LinearLayout.LayoutParams(Math.round(PILL_W * d), 0)); // (no room of its own)
    }

    private void setSqueeze(float px) {
        if (composer == null) return;
        android.graphics.drawable.Drawable bg = composer.getBackground();
        if (!(bg instanceof Squeeze)) {
            if (bg == null || px == 0) return;
            bg = new Squeeze(bg);
            composer.setBackground(bg);
        }
        ((Squeeze) bg).set(Math.round(px), rtl());
    }

    /** A right-to-left layout (Arabic): the mic at the composer's left, "slide to cancel" to the right. */
    private boolean rtl() {
        return getLayoutDirection() == LAYOUT_DIRECTION_RTL;
    }

    /** Let go (or deleted): the composer's edge springs back with the mic. */
    void springBack() {
        if (composer == null || !(composer.getBackground() instanceof Squeeze)) return;
        final Squeeze bg = (Squeeze) composer.getBackground();
        if (bg.inset == 0) return;
        if (spring != null) spring.cancel();
        spring = android.animation.ValueAnimator.ofInt(bg.inset, 0);
        spring.setDuration(420);
        spring.setInterpolator(new android.view.animation.OvershootInterpolator(2f));
        spring.addUpdateListener(a -> bg.set((int) a.getAnimatedValue(), bg.rtl));
        spring.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                bg.set(0, bg.rtl);
                spring = null;
            }
        });
        spring.start();
    }

    /** A background drawn short of its end side (its right, or its left in a right-to-left layout) by {@code inset} px. */
    private static final class Squeeze extends android.graphics.drawable.DrawableWrapper {
        int inset;
        boolean rtl;

        Squeeze(android.graphics.drawable.Drawable d) {
            super(d);
        }

        void set(int px, boolean rtl) {
            if (px == inset && rtl == this.rtl) return;
            inset = px;
            this.rtl = rtl;
            apply();
            invalidateSelf();
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect b) {
            apply();
        }

        private void apply() {
            android.graphics.Rect b = getBounds();
            if (getDrawable() != null) {
                getDrawable().setBounds(b.left + (rtl ? inset : 0), b.top, b.right - (rtl ? 0 : inset), b.bottom);
            }
        }
    }

    private View anchorMic;
    private final android.view.ViewTreeObserver.OnPreDrawListener follow = () -> {
        placeLock();
        return true;
    };

    /** Held, the lock stands over this mic, centred on it (it follows the row's changes). */
    void anchor(View mic) {
        if (lockBox == null) return;
        getViewTreeObserver().removeOnPreDrawListener(follow);
        anchorMic = mic;
        if (mic == null) {
            lockBox.setTranslationX(0);
            lockBox.setTranslationY(0);
            return;
        }
        getViewTreeObserver().addOnPreDrawListener(follow);
        placeLock();
    }

    private void placeLock() {
        View mic = anchorMic;
        if (mic == null || !(mic.getParent() instanceof View) || lockBox.getWidth() == 0) return;
        int[] a = new int[2], b = new int[2];
        ((View) mic.getParent()).getLocationOnScreen(a); // (the mic's own place, not where it's dragged or grown)
        float mx = a[0] + mic.getLeft() + mic.getWidth() / 2f, my = a[1] + mic.getTop() + mic.getHeight() / 2f;
        lockBox.getLocationOnScreen(b);
        float bx = b[0] - lockBox.getTranslationX(), by = b[1] - lockBox.getTranslationY();
        float d = getResources().getDisplayMetrics().density;
        float tx = mx - (bx + lockBox.getWidth() / 2f), ty = my - LOCK_GAP * d - (by + lockBox.getHeight());
        if (Math.abs(tx - lockBox.getTranslationX()) > 0.5f) lockBox.setTranslationX(tx);
        if (Math.abs(ty - lockBox.getTranslationY()) > 0.5f) lockBox.setTranslationY(ty);
        // the strip reaches over the hidden buttons up to near the held mic, so its hint ends right by it
        if (strip != null && strip.getParent() instanceof View
                && strip.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
            View box = (View) strip.getParent();
            int[] s = new int[2];
            box.getLocationOnScreen(s);
            // (the big circle's side toward the strip: its left, or its right in a right-to-left layout, the strip then
            // reaching left from the box's left edge)
            boolean rtl = rtl();
            float half = mic.getWidth() * ManualMic.HELD_SCALE / 2f + 6 * d;
            int over = rtl ? Math.max(0, Math.round(s[0] - (mx + half)))
                    : Math.max(0, Math.round(mx - half - (s[0] + box.getWidth())));
            android.view.ViewGroup.MarginLayoutParams lp = (android.view.ViewGroup.MarginLayoutParams) strip.getLayoutParams();
            int l = rtl ? -over : 0, r = rtl ? 0 : -over;
            if (lp.leftMargin != l || lp.rightMargin != r) {
                lp.leftMargin = l;
                lp.rightMargin = r;
                strip.setLayoutParams(lp);
            }
        }
    }

    /** How far the held mic went toward the lock (up) and toward deleting (left), 0..1 each. */
    void holdProgress(float up, float left) {
        if (controls == null) return;
        float d = getResources().getDisplayMetrics().density;
        // the capsule rises with the thumb and shortens toward a circle; its arrow fades
        if (!fading) { // (fading away in the window's overlay after locking: left as it is)
            android.view.ViewGroup.LayoutParams p = lockCol.getLayoutParams();
            // it rises and shortens at once, all the way, a circle at the end (its bottom leaves the thumb), as on WhatsApp;
            // ahead of the thumb (it travels twice as far), never slowing down; the last bit it snaps (lockIt)
            float swing = up;
            lastUp = up;
            float round = swing;
            int h = Math.round((PILL_H - (PILL_H - PILL_W) * round) * d);
            if (p.height != h) {
                p.height = h;
                lockCol.setLayoutParams(p);
            }
            riseY = -swing * LOCK_DIST * d;
            applyLockY();
            lockArrow.setAlpha(Math.max(0f, 1 - round * 1.6f));
            lockIcon.setColor(up >= 1 ? ACCENT : TEXT);
            idleScale = Math.max(0f, 1 - up * 5); // (dragged, the bounce dies away)
            if (spring == null) setSqueeze(left * CANCEL_DIST * d); // the composer's end edge goes along with the mic
        }
        if (strip != null) strip.slide(left);
        else {
            holdHint.setTranslationX(MicRules.startward(rtl()) * left * 60 * d);
            holdHint.setAlpha(1 - left * 0.7f);
        }
    }

    /** Send comes in where the mic was (it shrank away as the lock closed). */
    void popSend() {
        if (sendButton == null) return;
        sendButton.setScaleX(0.3f);
        sendButton.setScaleY(0.3f);
        sendButton.setAlpha(0f);
        sendButton.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
    }

    private boolean fading;
    private int ticks;

    /**
     * Locked: {@code then} at once (the bar goes under the composer with Send, where the mic was), while the circle
     * stays where it is (in the window's overlay), lights up in the theme colour, beats twice and goes.
     */
    void lockIt(Runnable then) {
        if (controls == null || fading || !(getRootView() instanceof android.view.ViewGroup)) {
            then.run();
            return;
        }
        // the rest of its way at once, faster and faster, then locked
        android.animation.ValueAnimator snap = android.animation.ValueAnimator.ofFloat(lastUp, 1f);
        snap.setDuration(Math.max(40, Math.round((1 - lastUp) * 600)));
        snap.setInterpolator(new android.view.animation.AccelerateInterpolator());
        snap.addUpdateListener(a -> holdProgress((float) a.getAnimatedValue(), 0));
        snap.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                locked(then);
            }
        });
        snap.start();
    }

    private float lastUp;

    private void locked(Runnable then) {
        holdProgress(1, 0);
        final android.view.ViewGroup host = (android.view.ViewGroup) getRootView();
        final android.view.ViewGroup.LayoutParams lp = lockCol.getLayoutParams();
        fading = true;
        host.getOverlay().add(lockCol); // (kept in the same place on the screen)
        then.run();
        // lit, it beats twice (slowly, about 1.25 s), then goes
        idle(false);
        lockIcon.setLift(0);
        lockIcon.setColor(ACCENT);
        // (it ends on the second beat's peak, at its biggest)
        android.animation.ValueAnimator beat = android.animation.ValueAnimator.ofFloat(0f, 0.75f);
        beat.setDuration(940);
        beat.addUpdateListener(a -> {
            float s = 1f + 0.16f * (float) Math.abs(Math.sin(2 * Math.PI * (float) a.getAnimatedValue()));
            lockCol.setScaleX(s);
            lockCol.setScaleY(s);
        });
        beat.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                lockCol.animate().scaleX(0.7f).scaleY(0.7f).alpha(0f).setDuration(160).withEndAction(() -> {
                    host.getOverlay().remove(lockCol);
                    lockCol.setAlpha(1f);
                    lockCol.setScaleX(1f);
                    lockCol.setScaleY(1f);
                    fading = false;
                    lockBox.addView(lockCol, lp);
                    holdProgress(0, 0);
                }).start();
            }
        });
        beat.start();
    }

    /** Slid away: the mic falls into the bin (in the composer's strip); then {@code then}. */
    void binIt(Runnable then) {
        idle(false);
        springBack();
        lockBox.setVisibility(INVISIBLE);
        if (strip != null && strip.getVisibility() == VISIBLE) strip.binIt(then);
        else then.run();
    }

    /** A ScrollView no taller than max. */
    private static final class Capped extends android.widget.ScrollView {
        private final int max;

        Capped(Context c, int max) {
            super(c);
            this.max = max;
        }

        @Override
        protected void onMeasure(int w, int h) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
        }
    }

    void level(float v) {
        wave.level = Math.max(wave.level, v);
    }

    /** Paused (Resume instead of Pause; the time and the waves stand still) or recording. */
    void paused(boolean on) {
        if (pauseButton == null) return;
        long now = System.currentTimeMillis();
        if (on && pausedAt == 0) {
            pausedAt = state != null && stateSince != 0 ? stateSince : now; // (the time it showed last)
            state = null; // (no "Transcribing…" left standing)
            stateSince = 0;
            showTime(pausedAt);
        } else if (!on && pausedAt != 0) {
            started += now - pausedAt;
            pausedAt = 0;
        }
        pauseIcon.setImageResource(on ? R.drawable.ms_mic_fill : R.drawable.ic_pause);
        pauseText.setText(on ? R.string.voice_bar_resume : R.string.voice_bar_pause);
        // (TalkBack reads the button's description, not its text: it says Resume too)
        pauseButton.setContentDescription(getContext().getString(on ? R.string.voice_bar_resume : R.string.voice_bar_pause_info));
        wave.live = !on;
        wave.invalidate();
    }

    /**
     * The bar's card: rounded all round, where the text box stands (it used to reach down to the window's edge,
     * square there: that looked cut off).
     */
    private void reachBottom() {
        float d = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(26 * d);
        setBackground(card = g);
        if (basePadBottom < 0) basePadBottom = getPaddingBottom();
        setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(), basePadBottom + Math.round(2 * d));
        requestLayout();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        // (as before: only the composer's bar with its card, not a live call's bar nor the held mic)
        if (card == null || getBackground() != card || !isAttachedToWindow()) return;
        View root = getRootView();
        // Send where the mic was, a few dp left of it (easier for the thumb); by the row's padding, so Pause stays
        // centred between Delete and Send and all three stay in one line
        if (sendButton != null && micCx >= 0 && sendButton.getWidth() > 0 && controls.getVisibility() == VISIBLE) {
            float d = getResources().getDisplayMetrics().density;
            int[] sb = new int[2];
            sendButton.getLocationOnScreen(sb);
            // (a few dp toward the composer's start: left, or right in a right-to-left layout, where the row's end
            // padding is on its left)
            int s = MicRules.startward(rtl());
            int move = Math.round(micCx + s * 4 * d - (sb[0] + sendButton.getWidth() / 2f)); // (+: to the right)
            int pad = Math.max(0, controls.getPaddingEnd() + s * move);
            if (Math.abs(pad - controls.getPaddingEnd()) > 1) {
                controls.setPaddingRelative(controls.getPaddingStart(), controls.getPaddingTop(), pad,
                        controls.getPaddingBottom());
            }
            // and a few dp up; Delete and Pause follow it, all in one line. (Not from where the mic was on the
            // screen: with the keyboard open then, the bar lands lower once it hides, and the row went over the time.)
            controls.setTranslationY(-4 * d);
        }
        for (android.view.ViewParent p = getParent(); p instanceof android.view.ViewGroup; p = p.getParent()) {
            ((android.view.ViewGroup) p).setClipChildren(false); // (the held mic's lock stands up out of the bar)
            ((android.view.ViewGroup) p).setClipToPadding(false);
            if (p == root) break;
        }
    }

    private int basePadBottom = -1;
    /** The card reachBottom gave it (the held mic has none: only its lock shows). */
    private android.graphics.drawable.Drawable card;

    /** A pen writing a little wavy line, over and over. */
    private static final class Pen extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private android.animation.ValueAnimator anim;
        private float t;

        Pen(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setColor(MUTED);
            body.setStyle(Paint.Style.STROKE);
            body.setStrokeCap(Paint.Cap.ROUND);
            body.setColor(TEXT);
        }

        void run(boolean on) {
            if (on == (anim != null)) return;
            if (anim != null) anim.cancel();
            anim = null;
            if (on) {
                anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(1400);
                anim.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                anim.setInterpolator(new android.view.animation.LinearInterpolator());
                anim.addUpdateListener(a -> {
                    t = (float) a.getAnimatedValue();
                    invalidate();
                });
                anim.start();
            }
            setVisibility(on ? VISIBLE : GONE);
        }

        private float wave(float x, float w, float h) {
            return h * 0.72f + (float) Math.sin(x / w * 5 * Math.PI) * h * 0.12f;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
            float x0 = 2 * d, x1 = w - 8 * d, p = Math.min(1f, t / 0.85f); // (the last bit: a pause, then again)
            float x = x0 + (x1 - x0) * p;
            line.setStrokeWidth(1.6f * d);
            path.reset();
            path.moveTo(x0, wave(x0, w, h));
            for (float i = x0; i <= x; i += d) path.lineTo(i, wave(i, w, h));
            c.drawPath(path, line);
            float y = wave(x, w, h);
            // the pen: its tip on the line, leaning right, with a little nib
            body.setStrokeWidth(3.2f * d);
            c.drawLine(x + 2.2f * d, y - 2.2f * d, x + 8 * d, y - 12 * d, body);
            body.setStrokeWidth(1.4f * d);
            c.drawLine(x, y, x + 2.4f * d, y - 2.6f * d, body);
        }
    }

    /** Delete (the first dictation) or Undo (a later one: back to how it was before it). */
    void setUndo(boolean undo) {
        if (trashButton == null) return;
        undoShown = undo;
        if (redoButton != null) redoButton.setVisibility(undo || redoCan ? VISIBLE : GONE);
        trashButton.setImageResource(undo ? R.drawable.ms_undo : R.drawable.ms_delete);
        trashButton.setContentDescription(getContext().getString(undo ? R.string.voice_bar_undo : R.string.voice_bar_delete));
    }

    /** How long it has recorded, as shown (ms). */
    long elapsed() {
        long until = pausedAt != 0 ? pausedAt : state != null && stateSince != 0 ? stateSince : System.currentTimeMillis();
        return Math.max(0, until - started);
    }

    /** The waves as they are now (for {@link #restore}). */
    Object waveSnapshot() {
        return wave.snapshot();
    }

    /** Paused, back to an earlier time and waves (Undo). */
    void restore(long elapsedMs, Object waves) {
        if (pausedAt == 0) return;
        started = pausedAt - elapsedMs;
        showTime(pausedAt);
        if (waves != null) wave.restore(waves);
    }

    /** Where the mic was (on the screen), so Send stands there once recording. */
    void micAt(float x, float y) {
        micCx = x;
        micCy = y;
        requestLayout();
    }

    private void showTime(long until) {
        long s = Math.max(0, until - started) / 1000;
        String time = String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
        status.setText(time);
        status.setVisibility(VISIBLE);
        if (pen != null) pen.run(false);
        if (strip != null) strip.setTime(time);
    }

    private void tick() {
        if (pausedAt != 0) return; // (paused: the time stands still)
        if (state != null && pen != null && byHand) { // A pen writing, in the time's place
            status.setVisibility(GONE);
            pen.setContentDescription(state); // (what it stands for, for TalkBack)
            pen.run(true);
            return;
        }
        if (pen != null) {
            pen.run(false);
            status.setVisibility(VISIBLE);
        }
        if (state != null) {
            status.setText(state);
        } else {
            long s = (System.currentTimeMillis() - started) / 1000;
            String time = String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
            status.setText(liveStatus == null ? time : liveStatus + "  " + time);
            if (strip != null) strip.setTime(time);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (getVisibility() == VISIBLE) {
                if (pausedAt == 0 && (controls == null || ++ticks % 2 == 0)) wave.push(); // A bar every 140 ms (live calls as before)
                tick();
            }
            postDelayed(this, 70);
        }
    };

    /** Bars scrolling right to left, one per tick, height = the loudest level heard in that tick. */
    private static final class Wave extends View {
        private final float[] bars = new float[64];
        private int head, count;
        float level;
        boolean live = true;
        /** A live call's (Codex live): its waves in the theme's colour, as before. */
        boolean call;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Wave(Context c) {
            super(c);
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        void reset() {
            java.util.Arrays.fill(bars, 0);
            level = 0;
            count = 0;
            invalidate();
        }

        Object snapshot() {
            return new Object[]{bars.clone(), head, count};
        }

        void restore(Object o) {
            Object[] s = (Object[]) o;
            float[] b = (float[]) s[0];
            System.arraycopy(b, 0, bars, 0, Math.min(b.length, bars.length));
            head = (Integer) s[1];
            count = (Integer) s[2];
            lastPush = 0;
            invalidate();
        }

        /** When the last bar came and how often they come, so they glide between two. */
        private long lastPush;
        private float every = 140;

        void push() {
            long now = android.os.SystemClock.uptimeMillis();
            if (lastPush != 0) every = Math.max(50, Math.min(400, every * 0.7f + (now - lastPush) * 0.3f));
            lastPush = now;
            bars[head] = live ? level : 0;
            head = (head + 1) % bars.length;
            if (count < bars.length) count++;
            level = 0;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), mid = h / 2f;
            float step = getResources().getDisplayMetrics().density * 5;
            int n = Math.min(Math.min(bars.length, count), (int) (w / step)); // (empty at first: they come from the right)
            p.setStrokeWidth(step * 0.5f);
            p.setColor(!live ? MUTED : call ? ACCENT : (TEXT & 0x00FFFFFF) | 0xD0000000); // white going a little grey
            // gliding left between two bars (a whole step when the next is due: it then comes in exactly there)
            float frac = lastPush == 0 ? 1f : Math.min(1f, (android.os.SystemClock.uptimeMillis() - lastPush) / every);
            c.save();
            c.translate(-frac * step, 0);
            for (int i = 0; i < n; i++) {
                float v = bars[(head - n + i + bars.length * 2) % bars.length];
                float half = v * (h / 2f); // silence: just a dot (the line's round ends)
                float x = w - (n - i) * step + step / 2f;
                c.drawLine(x, mid - half, x, mid + half, p);
            }
            c.restore();
            if (frac < 1f) postInvalidateOnAnimation();
        }
    }
}
