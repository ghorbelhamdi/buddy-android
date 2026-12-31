package app.buddy.assistant;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

/**
 * The way back after "Show on my screen" (a chat) and "Bring to my screen" (a session outside Buddy): the app goes back
 * to a hidden screen with the page it shows, and the agent works on there. Unlike a take-over (TakeOver) the agent
 * isn't paused while the app is on the user's screen. The buttons are in the chat (BackgroundPanel), in the session's
 * row (FullChatUi.Outside), and on a small pill over the user's screen while the agent works there.
 *
 * No step of the agent may run while its app moves: a tap on its way would land on whatever is under the app. So the
 * app waits for the step under way, and those that come meanwhile are told (ScreenTurn.leave).
 */
final class ScreenReturn {
    /** How long the app waits for the step under way: longer, and a card waits for the user, or it is a long one. */
    private static final long STEP_MS = 6_000;
    /** The chat's row with the button stays this long after the last thing it did there, once its run is over. */
    private static final long IDLE_MS = 10 * 60_000L;

    /** An app on the user's screen: its task (-1: not known) and package (null: not known). */
    private static final class App {
        final int task;
        final String pkg;

        App(int task, String pkg) {
            this.task = task;
            this.pkg = pkg;
        }
    }

    /** What came to the user's screen: whose, the app it works in there, and when. */
    private static final class Out {
        final String key;
        volatile App app;
        /** The package in front after its last step (a dialog of another app in the same task, too). */
        volatile String seen;
        final long at = SystemClock.elapsedRealtime();
        /** The user swiped the pill away. */
        boolean noPill;

        Out(String key, int task, String app) {
            this.key = key;
            this.app = new App(task, app);
            this.seen = app;
        }
    }

    private static final Map<String, Out> OUT = new ConcurrentHashMap<>();
    private static final Set<String> BUSY = ConcurrentHashMap.newKeySet();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private ScreenReturn() {
    }

    /** Its app is on the user's screen from now on (main thread). task: -1 when Buddy doesn't know which it is there. */
    static void went(BuddyService svc, String key, int task, String app) {
        Out was = OUT.get(key);
        // (two taps at once: the second found the hidden screen empty, and knows nothing)
        if (was == null || task >= 0 || app != null) OUT.put(key, new Out(key, task, app));
        main.removeCallbacks(tick);
        main.postDelayed(tick, 600); // (the app is still opening)
    }

    /**
     * A step of it that acts on the user's screen went through, and still has its turn (tool thread): the app in front is
     * the one it works in now, so that one goes back. By its task: a permission dialog or a sign-in page of another app
     * belongs to the task it opened in. In a pause and after Stop it is the user who has the screen, maybe in an app of their
     * own that they went to while the step still waited: the one it had stays.
     */
    static void worked(String key, boolean opened) {
        Out o = key == null ? null : OUT.get(key);
        BuddyService svc = BuddyService.get();
        if (o == null || svc == null || usersNow()) return;
        String now = svc.foregroundPkg();
        if (now == null || now.equals(svc.getPackageName()) || now.equals("com.android.systemui")) return;
        App was = o.app;
        if (!opened && now.equals(o.seen) && was.task >= 0) return; // (opened: it can have a page in another's task, too)
        ResolveInfo home = svc.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
        if (home != null && home.activityInfo != null && now.equals(home.activityInfo.packageName)) return;
        int task = TakeOver.frontTask(svc);
        if (task < 0 || usersNow()) return; // (not known, or no longer the agent's: it keeps what it had)
        o.seen = now;
        if (task != was.task) o.app = new App(task, now);
    }

    private static boolean usersNow() {
        return RunControl.paused() || RunControl.revoked() != null;
    }

    /** The app of this chat (or outside session) is on the user's screen, and can go back. */
    static boolean out(Context c, String key) {
        Out o = key == null ? null : OUT.get(key);
        if (o == null || !Background.setUp(c)) return false;
        if (OutsideSessions.outside(key)) {
            return OutsideSessions.outsideOnScreen.contains(key) && !OutsideSessions.idle(key, 0)
                    && (OutsideSessions.ROUTINES.equals(key) || Prefs.outsideBackground(c));
        }
        Sessions.Session s = ChatHub.get(c).sessions.find(key);
        return s != null && !s.background
                && (s.running || SystemClock.elapsedRealtime() - Math.max(o.at, s.phoneToolAt) < IDLE_MS);
    }

    /** The app that came to the user's screen (its package), or null. */
    static String appOf(String key) {
        Out o = OUT.get(key);
        return o == null ? null : o.app.pkg;
    }

    /** back on a thread of its own, with a toast when it can't be done. then: on the main thread, with whether it went. */
    static void start(final Context c, final String key, final Consumer<Boolean> then) {
        new Thread(() -> {
            BuddyService svc = BuddyService.get();
            final String err = svc == null ? c.getString(R.string.background_needs_service) : back(svc, key);
            main.post(() -> {
                if (err != null) Toast.makeText(c.getApplicationContext(), err, Toast.LENGTH_LONG).show();
                if (then != null) then.accept(err == null);
            });
        }, "screen-return").start();
    }

    /** The app back to a hidden screen, where its agent goes on. Null once done, else why not, for the user. Blocks. */
    private static String back(final BuddyService svc, final String key) {
        final Out o = OUT.get(key);
        if (o == null || !out(svc, key)) return null;
        if (!BUSY.add(key)) return svc.getString(R.string.background_back_busy); // (a second tap: the first one says how it went)
        final boolean outside = OutsideSessions.outside(key), mine = TakeOver.BUSY.add(key);
        boolean gone = false;
        ScreenTurn.leave(key);
        RunControl.lookAgain(); // (a step that waits in the user's pause holds the app up no longer)
        try {
            long until = SystemClock.elapsedRealtime() + STEP_MS;
            while (ScreenTurn.busy(key)) {
                if (SystemClock.elapsedRealtime() > until) return svc.getString(R.string.background_back_busy);
                Thread.sleep(100);
            }
            String err;
            try {
                int display = Background.display(svc, key);
                App app = o.app;
                err = TakeOver.moveFromUser(svc, app.task, app.pkg, display);
            } catch (Background.Unavailable e) {
                err = e.getMessage();
            }
            if (err != null) {
                Background.close(svc, key);
                return err.equals(svc.getString(R.string.background_back_busy)) ? err : svc.getString(R.string.takeover_failed, err);
            }
            if (outside) {
                OutsideSessions.outsideUsed(key);
                OutsideSessions.outsideOnScreen.remove(key);
            }
            // (its next step looks which screen it works on: only once that is settled does left let it go on)
            final CountDownLatch done = new CountDownLatch(1);
            main.post(() -> {
                try {
                    OUT.remove(key, o);
                    ChatHub hub = ChatHub.get(svc);
                    Sessions.Session s = outside ? null : hub.sessions.find(key);
                    if (s != null) {
                        hub.setBackground(s, true);
                        if (!s.running) Background.rest(svc, key); // (as after any run: it sleeps, and closes soon)
                    }
                    ScreenTurn.drop(key); // (its last step there is over)
                    svc.leftRealScreen();
                    show();
                } finally {
                    done.countDown();
                }
            });
            done.await(); // (however long: a step that began before that would act on the user's screen)
            gone = true;
            HiddenMute.check(svc);
            return null;
        } catch (InterruptedException e) {
            return svc.getString(R.string.background_back_busy);
        } finally {
            ScreenTurn.left(key, gone);
            if (gone && !outside) quiet(svc, key);
            if (mine) TakeOver.BUSY.remove(key);
            BUSY.remove(key);
        }
    }

    /** A chat whose run is over has nobody to tell: its next run begins on that screen anyway. */
    private static void quiet(Context c, String chat) {
        Sessions.Session s = ChatHub.get(c).sessions.find(chat);
        if (s == null || !s.running) ScreenTurn.tell(chat);
    }

    // ------------------------------------------------------------------ the pill (main thread)

    private static View pill;
    private static WindowManager.LayoutParams at;
    private static BuddyService over;
    private static String pillKey;
    private static boolean through;
    private static final Runnable tick = ScreenReturn::show;

    /** The pill comes, stays or goes: over the user's screen while an agent works there whose app came from a hidden one. */
    static void show() {
        main.removeCallbacks(tick);
        BuddyService svc = BuddyService.get();
        if (svc == null) {
            hide();
            return;
        }
        Out now = null;
        for (Out o : OUT.values()) {
            if (!out(svc, o.key)) {
                OUT.remove(o.key, o); // (over: a later run of the chat isn't about this app)
                continue;
            }
            if (!o.noPill && works(svc, o.key) && (now == null || o.at > now.at)) now = o;
        }
        // not over Buddy itself (the chat and the Sessions page have the button), nor on the lock screen
        if (now == null || svc.getPackageName().equals(svc.foregroundPkg())
                || svc.getSystemService(KeyguardManager.class).isKeyguardLocked()) hide();
        else if (pill == null || over != svc || !now.key.equals(pillKey)) add(svc, now);
        if (!OUT.isEmpty()) main.postDelayed(tick, 1000);
    }

    private static boolean works(Context c, String key) {
        if (OutsideSessions.outside(key)) return true; // (its turn there ends by itself, see out)
        Sessions.Session s = ChatHub.get(c).sessions.find(key);
        return s != null && s.running;
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static void add(final BuddyService svc, final Out o) {
        hide();
        final LinearLayout p = new LinearLayout(svc) {
            private float downX, downY;
            private int fromX, fromY;
            private boolean moved;

            /** A tap is the button; a drag moves the pill up or down, and to the side takes it away. */
            @Override
            public boolean onTouchEvent(MotionEvent e) {
                if (this != pill) return true; // (taken away under the finger)
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        fromX = at.x;
                        fromY = at.y;
                        moved = false;
                        break;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!moved && Math.hypot(dx, dy) < ViewConfiguration.get(getContext()).getScaledTouchSlop()) break;
                        if (!moved) setPressed(false);
                        moved = true;
                        at.x = fromX + Math.round(dx);
                        at.y = Math.max(0, fromY - Math.round(dy)); // (counted from the bottom)
                        place(this);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!moved) break;
                        if (e.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(at.x) > dp(getContext(), 90)) {
                            o.noPill = true;
                            show();
                        } else {
                            at.x = 0;
                            place(this);
                        }
                        return true;
                    default:
                }
                return moved || super.onTouchEvent(e);
            }

            @Override
            public CharSequence getAccessibilityClassName() {
                return Button.class.getName();
            }

            @Override
            public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(i);
                i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS);
            }

            @Override
            public boolean performAccessibilityAction(int action, Bundle args) {
                if (action != AccessibilityNodeInfo.ACTION_DISMISS) return super.performAccessibilityAction(action, args);
                o.noPill = true;
                show();
                return true;
            }
        };
        p.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF21F1B17);
        bg.setStroke(dp(svc, 1), 0x33FFFFFF);
        bg.setCornerRadius(dp(svc, 24));
        p.setBackground(bg);
        p.setMinimumHeight(dp(svc, 48));
        p.setPaddingRelative(dp(svc, 16), dp(svc, 6), dp(svc, 18), dp(svc, 6));
        ImageView icon = new ImageView(svc);
        icon.setImageResource(R.drawable.ms_layers);
        icon.setColorFilter(0xFFFFFFFF);
        p.addView(icon, new LinearLayout.LayoutParams(dp(svc, 20), dp(svc, 20)));
        TextView t = new TextView(svc);
        t.setText(R.string.background_back);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(14);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPaddingRelative(dp(svc, 10), 0, 0, 0);
        p.addView(t);
        p.setContentDescription(svc.getString(R.string.background_back));
        p.setOnClickListener(v -> {
            p.setEnabled(false);
            p.setAlpha(0.6f);
            start(svc, o.key, went -> {
                p.setEnabled(true);
                p.setAlpha(through ? 0f : 1f);
            });
        });
        WindowManager.LayoutParams l = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | (through ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
                PixelFormat.TRANSLUCENT);
        l.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        l.y = dp(svc, 88);
        if (through) p.setAlpha(0f);
        try {
            svc.getSystemService(WindowManager.class).addView(p, l);
            pill = p;
            at = l;
            over = svc;
            pillKey = o.key;
        } catch (Exception ignored) { // no pill: the chat and the Sessions page have the button
        }
    }

    private static void place(View p) {
        if (p != pill || over == null) return;
        try {
            over.getSystemService(WindowManager.class).updateViewLayout(p, at);
        } catch (Exception ignored) {
        }
    }

    private static void hide() {
        if (pill != null && over != null) {
            try {
                over.getSystemService(WindowManager.class).removeView(pill);
            } catch (Exception ignored) { // (its service is gone, and its windows with it)
            }
        }
        pill = null;
        at = null;
        over = null;
        pillKey = null;
    }

    /** Out of the way while the agent touches the screen or looks at it, as the bubble (Bubble.setPassThrough). */
    static void passThrough(boolean on) {
        through = on;
        if (pill == null) return;
        pill.setAlpha(on ? 0f : pill.isEnabled() ? 1f : 0.6f);
        if (on) at.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else at.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        place(pill);
    }
}
