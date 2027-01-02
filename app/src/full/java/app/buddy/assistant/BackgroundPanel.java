package app.buddy.assistant;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import static app.buddy.assistant.Ui.*;

/**
 * In a chat that works in the background: a small live picture of the chat's own screen (tap it for a bigger one,
 * or, in a sheet of its own, a big one from the start) and "Show on my screen", which moves the app to the real screen and lets the chat go on there. It only looks:
 * touches never reach the background screen.
 */
final class BackgroundPanel extends LinearLayout {
    private static final long EVERY_MS = 1000;
    private final Activity a;
    private final Sessions.Session ses;
    private final ImageView picture;
    private final TextView app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean shown, large, loading;
    /** The panel is wanted (refresh), and an app is open on that screen (its last look): an empty one isn't shown. */
    private boolean wanted, hasApp;
    private final Runnable tick = this::load;
    /** How long after its last step on the screen the panel stays (then it folds away until the next one). */
    private static final long IDLE_MS = 60_000;
    /** Closed by the user: away until the agent uses the screen again (its phoneToolAt then). */
    private long closedAt = -1;
    /** Opened by the user (the chat's own card in Screens): it stays while the screen is there, idle or not. */
    private boolean always;
    /** The picture's height for a width of 1, once one came: the screen may lie on its side. */
    private float shape;
    private final LinearLayout side;
    private final TextView label;
    private final Button show;
    private android.widget.ImageButton close;

    BackgroundPanel(Activity a, Sessions.Session ses) {
        super(a);
        this.a = a;
        this.ses = ses;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackground(rounded(a, CARD, 16));
        setPaddingRelative(dp(a, 10), dp(a, 10), dp(a, 12), dp(a, 10));
        picture = new ImageView(a);
        picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        picture.setBackground(rounded(a, CARD2, 10));
        picture.setClipToOutline(true);
        picture.setContentDescription(a.getString(R.string.background_preview));
        picture.setOnClickListener(v -> {
            large = !large;
            size();
            load();
        });
        addView(picture);
        side = column(a);
        side.setPaddingRelative(dp(a, 12), 0, 0, 0);
        label = text(a, a.getString(R.string.chat_background), 11, ACCENT_TEXT);
        label.setTypeface(sans(a, 600));
        label.setLetterSpacing(0.06f);
        side.addView(label);
        app = single(text(a, "", 13, MUTED));
        side.addView(app);
        show = button(a, a.getString(R.string.background_show), false);
        show.setMinHeight(dp(a, 44));
        show.setMinimumHeight(dp(a, 44));
        show.setSingleLine(false); // (beside the bigger picture it was cut to "Show on my sc")
        show.setMaxLines(2);
        show.setPaddingRelative(dp(a, 14), 0, dp(a, 14), 0);
        show.setOnClickListener(v -> {
            if (away) { // the app is on the user's screen: back to the hidden one
                show.setEnabled(false);
                ScreenReturn.start(a, ses.id, went -> {
                    show.setEnabled(true);
                    refresh();
                });
                return;
            }
            BuddyService svc = BuddyService.get();
            if (svc == null) return;
            show.setEnabled(false);
            new Thread(() -> {
                Background.bringToScreen(svc, ses);
                main.post(() -> {
                    show.setEnabled(true);
                    refresh();
                });
            }).start();
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(a, 8);
        side.addView(show, sp);
        addView(side, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        close = iconButton(a, R.drawable.ms_close, a.getString(R.string.bubble_close), MUTED);
        close.setOnClickListener(v -> { // away until the agent works on that screen again
            closedAt = ses.phoneToolAt;
            refresh();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
        cp.gravity = Gravity.TOP;
        addView(close, cp);
        size();
        setVisibility(GONE);
    }

    /** For a sheet the user opened to see it bigger: no folding when idle, no ×, and the picture as big as fits, over the rest. */
    void always() {
        always = true;
        close.setVisibility(GONE);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setBackground(null);
        setPaddingRelative(0, 0, 0, 0);
        picture.setOnClickListener(null);
        picture.setClickable(false);
        label.setVisibility(GONE);
        side.setPaddingRelative(0, dp(a, 10), 0, 0);
        side.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        app.setGravity(Gravity.CENTER_HORIZONTAL);
        app.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LayoutParams sp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(a, 8);
        show.setLayoutParams(sp);
        size();
        refresh();
    }

    private void size() {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        if (always) {
            // (the sheet's title, the app's name and the button keep their place under and over it)
            float tall = shape > 0 ? shape : Math.max(m.heightPixels, m.widthPixels) / (float) Math.min(m.heightPixels, m.widthPixels);
            int w = Math.min(m.widthPixels - dp(a, 48), Math.round(Math.max(dp(a, 140), m.heightPixels * 0.62f) / tall));
            picture.setLayoutParams(new LinearLayout.LayoutParams(w, Math.round(w * tall)));
            return;
        }
        int w = dp(a, large ? 150 : 34); // (small: a slim row, so a question under it keeps its buttons on screen)
        picture.setLayoutParams(new LinearLayout.LayoutParams(w, Math.round(w * (m.heightPixels / (float) m.widthPixels))));
    }

    /** The chat's screen is on show (the activity is in front) or not: the picture only updates while it is. */
    void setShown(boolean on) {
        shown = on;
        main.removeCallbacks(tick);
        main.removeCallbacks(again);
        if (on) refresh();
        else away();
    }

    /** The chat's run has the picture (its card), so this goes; not while its app is on the user's screen: the way back. */
    void hide() {
        if (!away()) setVisibility(GONE);
    }

    /** The chat's app is on the user's own screen: this is a row that says so then, with the button to send it back. */
    private boolean away;

    private boolean away() {
        boolean on = ScreenReturn.out(a, ses.id);
        if (on != away) {
            away = on;
            picture.setVisibility(on ? GONE : VISIBLE);
            if (!always) close.setVisibility(on ? GONE : VISIBLE);
            side.setPaddingRelative(always || on ? 0 : dp(a, 12), always ? dp(a, 10) : 0, 0, 0);
            label.setText(on ? R.string.background_on_yours : R.string.chat_background);
            if (always) label.setVisibility(on ? VISIBLE : GONE);
            show.setText(on ? R.string.background_back : R.string.background_show);
            if (!on) setVisibility(GONE); // (refresh says whether the picture is there)
        }
        if (on) {
            app.setText(name(ScreenReturn.appOf(ses.id)));
            setVisibility(VISIBLE);
            main.removeCallbacks(again); // (looked at again: that ends by itself, too)
            if (!a.isDestroyed()) main.postDelayed(again, 5000);
        }
        return on;
    }

    private String name(String pkg) {
        try {
            if (pkg != null) return String.valueOf(a.getPackageManager().getApplicationLabel(
                    a.getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception ignored) {
        }
        return pkg == null ? "" : pkg;
    }

    /** Is there a background screen to show for this chat right now? Then the panel shows and keeps its picture fresh. */
    void refresh() {
        if (away()) {
            wanted = false;
            main.removeCallbacks(tick);
            return;
        }
        if (!shown && !always) { // (the chat's run has the picture, or it isn't in front)
            wanted = false;
            return;
        }
        boolean on = ses.background && Background.displayOf(ses.id) != android.view.Display.DEFAULT_DISPLAY;
        // only while it's in use: a step on that screen in the last minute (a leader waiting for its team, or an agent
        // that only runs commands, kept it up for long), and not closed since its last step there
        long at = ses.phoneToolAt;
        if (on && !always && (at == 0 || android.os.SystemClock.elapsedRealtime() - at > IDLE_MS)) on = false;
        if (on && !always && closedAt >= 0 && at <= closedAt) on = false;
        // shown once an app is open there: before, an agent that only read the screen or ran commands showed a blank
        // picture (the hidden screen with nothing on it); a panel the user opened shows either way
        wanted = on;
        setVisibility(on && (hasApp || always) ? VISIBLE : GONE);
        main.removeCallbacks(tick);
        main.removeCallbacks(again);
        if (on && shown) load();
        // folded while the screen is there: looked at again in a while (the agent may use it again)
        else if (shown && ses.background && Background.displayOf(ses.id) != android.view.Display.DEFAULT_DISPLAY) main.postDelayed(again, 5000);
    }

    private final Runnable again = this::refresh;

    private void load() {
        main.removeCallbacks(tick);
        if (!shown || loading) return;
        if (!wanted) return;
        loading = true;
        final int width = always ? Math.max(dp(a, 150), picture.getLayoutParams().width) : dp(a, large ? 150 : 56) * 2;
        new Thread(() -> {
            BuddyService svc = BuddyService.get();
            byte[] jpg = Background.frame(a.getApplicationContext(), ses.id, width, 70);
            final Bitmap b = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            final String pkg = svc == null ? null : Background.appOn(svc, ses.id);
            final String label = name(pkg);
            main.post(() -> {
                loading = false;
                hasApp = pkg != null;
                if (!wanted) return;
                setVisibility(hasApp || always ? VISIBLE : GONE);
                if (b != null) {
                    picture.setImageBitmap(b);
                    float now = b.getHeight() / (float) b.getWidth();
                    if (always && Math.abs(now - shape) > 0.02f) {
                        shape = now;
                        size();
                    }
                }
                app.setText(label);
                if (Background.displayOf(ses.id) == android.view.Display.DEFAULT_DISPLAY
                        || (!always && android.os.SystemClock.elapsedRealtime() - ses.phoneToolAt > IDLE_MS)) {
                    refresh(); // its screen went (idle for long, or brought to the real one), or isn't in use now
                    return;
                }
                if (shown) main.postDelayed(tick, EVERY_MS);
            });
        }).start();
    }
}
