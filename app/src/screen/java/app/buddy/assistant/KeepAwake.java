package app.buddy.assistant;

import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * Long-task mode (a chat's "Keep the screen on while it works"): while such a chat runs, the screen stays on so the
 * phone doesn't lock under the agent, and when the run ends a notification says how it went (RunNotices). Also while a
 * model on this phone works on an answer, dimmed once nobody touches the phone (ScreenHost.heldBrightness).
 *
 * An accessibility service has no window of its own to keep the screen on with, and the screen wake locks are
 * deprecated, so it's a 1-pixel window nobody can see or touch with FLAG_KEEP_SCREEN_ON, like AutoPause's watcher
 * (no full-screen overlay: see ControlIndicator). It goes while the run is paused or stopped, and while the phone is
 * locked: the user locking it means they want it off (but see wanted: a background chat on some phones). Which chat
 * asked for it, and whether the app listens to the user, only the app knows: ScreenHost.holdScreen.
 *
 * Dimmed, the window has a brightness of its own (LayoutParams.screenBrightness): Android takes it from the topmost
 * window that has one, whatever its size, and goes back to the user's setting, which is never written, without it.
 */
final class KeepAwake {
    private final ScreenService svc;
    private View window;
    private WindowManager.LayoutParams params;

    KeepAwake(ScreenService svc) {
        this.svc = svc;
    }

    /** Something changed (a run, a pause, Stop, the lock; main thread): hold the screen on, or let it go. */
    void update() {
        if (wanted()) {
            add();
            light();
        } else {
            remove();
            if (ScreenHost.get().holdsLater()) main.postDelayed(again, LOOK_MS);
        }
    }

    /** Locked, the screen is held for a background chat at most this long: a phone in a pocket, a run that hangs. */
    private static final long LOCKED_MAX_MS = 30 * 60_000;
    /** Unlocked, whether it is to be held, and how bright, is looked at this often. */
    private static final long LOOK_MS = 5_000;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable again = this::update;
    /** When the screen was first held on a locked phone, in this stretch of holding (0: not held locked now). */
    private long heldAt;

    private boolean wanted() {
        main.removeCallbacks(again);
        ScreenHost host = ScreenHost.get();
        boolean locked = host.locked(), atWork = !RunControl.paused() && RunControl.revoked() == null;
        boolean hold = host.holdScreen(locked, atWork);
        if (!locked) {
            heldAt = 0;
            if (hold) main.postDelayed(again, LOOK_MS);
            return hold;
        }
        // Locked, the screen is let go: the user locking it means they want it off, and an agent on the real screen
        // can't act there anyway. Not for a chat on its hidden screen, on a phone where that screen sleeps with this
        // one (a Pixel 6a: issue #91): there a dark screen stops the task, so it stays on until the run ends, for
        // half an hour at most from when it was first held (a task that starts hours after the phone was locked
        // gets its half hour too)
        if (!hold) {
            heldAt = 0;
            return false;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (heldAt == 0) heldAt = now;
        if (now - heldAt >= LOCKED_MAX_MS) return false; // (until the screen has been off or the phone unlocked once)
        main.postDelayed(again, LOCKED_MAX_MS - (now - heldAt) + 500);
        return true;
    }

    private void add() {
        if (window != null) return;
        View v = new View(svc);
        v.setOnTouchListener((view, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE && svc.autoPauser().byUser(e)) {
                ScreenHost.get().heldTouched();
                light();
            }
            return false;
        });
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.END; // not where AutoPause's watcher is
        try {
            svc.getSystemService(WindowManager.class).addView(v, p);
            window = v;
            params = p;
        } catch (Exception ignored) { // then the screen sleeps as usual
        }
    }

    /** Dims the held screen, or gives it the user's brightness back. */
    private void light() {
        float b = ScreenHost.get().heldBrightness();
        if (window == null || params.screenBrightness == b) return;
        params.screenBrightness = b;
        try {
            svc.getSystemService(WindowManager.class).updateViewLayout(window, params);
        } catch (Exception ignored) {
        }
    }

    void remove() {
        main.removeCallbacks(again); // (also when the service goes: nothing looks again after it)
        if (window == null) return;
        try {
            svc.getSystemService(WindowManager.class).removeView(window);
        } catch (Exception ignored) {
        }
        window = null;
    }
}
