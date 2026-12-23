package app.buddy.assistant;

import android.Manifest;
import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * What Buddy MCP's own screens have in common: no other app's window lies over them (Screen), only the user's finger presses the
 * buttons that let an app in, and they follow when screen access or a pair comes or goes.
 */
abstract class McpScreen extends Screen {
    /** The one the user sees, or null (main thread). */
    static McpScreen shown;

    /** Screen access or a pair came or went: the screen the user sees follows (main thread). */
    static void changed() {
        if (shown != null) shown.render();
    }

    /** Shows how things are now. */
    abstract void render();

    @Override
    protected void onPause() {
        if (shown == this) shown = null;
        super.onPause();
    }

    /**
     * Only the user's own finger presses b: no touch an accessibility service makes, and none while something covers this
     * screen, which they are told. TalkBack presses it by an action, not by a touch, and is one of the services that
     * still see the button on Android 14 and newer.
     */
    static void byHand(View b) {
        b.setOnTouchListener((v, e) -> {
            boolean covered = (e.getFlags() & (MotionEvent.FLAG_WINDOW_IS_OBSCURED | MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)) != 0;
            if (!covered && (e.getFlags() & OverlayCard.FLAG_FROM_ACCESSIBILITY) == 0) return false;
            v.setPressed(false);
            if (covered && e.getActionMasked() == MotionEvent.ACTION_UP) {
                Toast.makeText(v.getContext(), R.string.mcp_covered, Toast.LENGTH_LONG).show();
            }
            return true;
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            b.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES);
        }
    }

    // ------------------------------------------------------------------ the user's fingerprint or PIN

    /** Android's question for it is up. */
    private CancellationSignal unlock;

    /** The phone has a screen lock, so there is a fingerprint or a PIN to ask for. */
    final boolean hasLock() {
        return getSystemService(KeyguardManager.class).isDeviceSecure();
    }

    /**
     * Does what follows once the user gave their fingerprint or PIN: a press of a button alone could be another app's, one
     * with an accessibility service. title: what they agree to with it. On a phone without a screen lock nothing happens.
     */
    final void unlock(String title, Runnable then) {
        if (!hasLock() || unlock != null) return;
        CancellationSignal now = unlock = new CancellationSignal();
        new BiometricPrompt.Builder(this).setTitle(title)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(now, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        if (unlock != now) return; // (this screen is gone, or being made anew)
                        unlock = null;
                        then.run();
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence why) {
                        if (unlock != now) return;
                        unlock = null;
                        if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                            Toast.makeText(McpScreen.this, why, Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    @Override
    protected void onDestroy() {
        if (unlock != null) {
            CancellationSignal up = unlock;
            unlock = null;
            up.cancel();
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ notifications

    private static final int REQ_NOTICES = 1;
    /** Where it is kept that Android's question was asked: from then on only the user's tap asks again. */
    private static final String ASKED = "screens";

    final boolean noticesAllowed() {
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    /** They can show: allowed, not switched off in Android's settings, and neither is the channel the one with Stop is on. */
    final boolean noticesOn() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = nm.getNotificationChannel(RunNotices.CHANNEL); // null until the first one was posted
        return noticesAllowed() && nm.areNotificationsEnabled()
                && (ch == null || ch.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    final boolean asked() {
        return getSharedPreferences(ASKED, MODE_PRIVATE).getBoolean("asked_notices", false);
    }

    final void askForNotices() {
        getSharedPreferences(ASKED, MODE_PRIVATE).edit().putBoolean("asked_notices", true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTICES);
    }

    // ------------------------------------------------------------------ screen access

    final View point(int icon, int title, int info) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.TOP);
        r.addView(icon(this, icon, ACCENT_TEXT, 24));
        LinearLayout tx = texts(getString(title), getString(info), 20);
        tx.setPaddingRelative(dp(this, 16), 0, 0, 0);
        r.addView(tx, weight1());
        return r;
    }

    final TextView turnOn() {
        TextView b = button(R.string.mcp_turn_on, ACCENT, ON_ACCENT, 16, 600, 52);
        byHand(b);
        b.setOnClickListener(v -> {
            Prefs.setA11yConsent(this); // they tapped it under what the service does
            wentToTurnOn = true;
            open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
        return b;
    }

    final TextView greyedOut() {
        TextView b = button(R.string.mcp_greyed, 0, ACCENT_TEXT, 15, 500, 48);
        b.setOnClickListener(v -> denied());
        return b;
    }

    /** How to lift Android's block on the accessibility of an app installed from a file. */
    private void denied() {
        confirmSheet(this, getString(R.string.mcp_greyed), getString(R.string.rules_access_restricted),
                getString(R.string.setup_app_info), false, true, () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()))));
    }

    /** The user went to Android's settings to turn screen access on. */
    private static boolean wentToTurnOn;

    /**
     * Back from Android's settings with screen access still off: most likely Android denied it, as it does for every
     * app installed from a file. Its menu entry that lifts the block is only there after that, so this can't come first.
     */
    final void backFromSettings() {
        if (!wentToTurnOn) return;
        wentToTurnOn = false;
        // (listed there already: it connects at any moment)
        if (!Edition.accessibilityEnabled(this) && !McpAccessService.listed(this, getPackageName())) denied();
    }

    /** One of Android's settings pages; its front page on a phone that doesn't have that one. */
    final void open(Intent settings) {
        try {
            startActivity(settings);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    /** A text; lineSp is the height of its lines, which grows with the user's font size as the text does. */
    final TextView line(int res, int sp, int lineSp, int weight, int color) {
        TextView t = text(this, res == 0 ? "" : getString(res), sp, color);
        t.setTypeface(sans(this, weight));
        t.setLineHeight(Math.round(t.getTextSize() * lineSp / sp));
        return t;
    }

    final TextView line(String s, int color) {
        TextView t = line(0, 14, 20, 400, color);
        t.setText(s);
        return t;
    }

    final LinearLayout texts(String title, String info, int infoLineSp) {
        LinearLayout tx = column(this);
        TextView t = line(0, 16, 22, 500, TEXT);
        t.setText(title);
        tx.addView(t, full());
        TextView i = line(0, 14, infoLineSp, 400, MUTED);
        i.setText(info);
        tx.addView(i, below(2));
        return tx;
    }

    final TextView small(String s) {
        TextView t = line(0, 14, 20, 400, MUTED);
        t.setText(s);
        return t;
    }

    /** A button with fully round ends; bg 0: only its text. A long label takes a second line rather than being cut. */
    final TextView button(int res, int bg, int color, int sp, int weight, int heightDp) {
        TextView b = new android.widget.Button(this);
        b.setText(res);
        b.setAllCaps(false);
        b.setTextSize(sp);
        b.setTextColor(color);
        b.setTypeface(sans(this, weight));
        b.setGravity(Gravity.CENTER);
        b.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 8));
        b.setMinHeight(dp(this, heightDp));
        b.setMinimumHeight(dp(this, heightDp));
        b.setStateListAnimator(null);
        int r = heightDp / 2;
        b.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.withAlpha(color, 0x33)),
                bg == 0 ? null : rounded(this, bg, r), rounded(this, 0xFFFFFFFF, r)));
        return b;
    }

    final LinearLayout.LayoutParams below(int dp) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, dp);
        return p;
    }

    /**
     * The app's icon with rounded corners, not in the shape the launcher gives its icons. The drawables have the margin
     * around them that launchers cut, and the mark is drawn smaller than it looks here, so it stays in a round mask:
     * the picture is that much larger than what shows of it.
     */
    final View appIcon(int sizeDp) {
        Drawable d = new LayerDrawable(new Drawable[]{getDrawable(R.drawable.ic_mcp_background), getDrawable(R.drawable.ic_mcp_foreground)});
        ImageView i = new ImageView(this);
        i.setImageDrawable(d);
        FrameLayout f = new FrameLayout(this);
        int all = Math.round(dp(this, sizeDp) * (108f / 72) / 0.926f);
        f.addView(i, new FrameLayout.LayoutParams(all, all, Gravity.CENTER));
        f.setBackground(rounded(this, 0xFF3F7BEE, Math.round(sizeDp * 0.26f)));
        f.setClipToOutline(true);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(this, sizeDp), dp(this, sizeDp)));
        return f;
    }

    // ------------------------------------------------------------------ pieces

    final TextView label(int res) {
        TextView t = line(res, 14, 18, 500, MUTED);
        t.setPaddingRelative(dp(this, 16), dp(this, 20), dp(this, 16), dp(this, 8));
        t.setAccessibilityHeading(true);
        return t;
    }

    final LinearLayout card() {
        LinearLayout g = group(this);
        g.setBackground(rounded(this, CARD, 22));
        return g;
    }

    /** A row that opens something. */
    final View link(int icon, int color, String title, String info, View.OnClickListener onClick) {
        return link(icon(this, icon, color, 24), title, info, onClick);
    }

    final View link(View lead, String title, String info, View.OnClickListener onClick) {
        LinearLayout r = row(this);
        r.setMinimumHeight(dp(this, 64));
        r.setPaddingRelative(dp(this, 16), dp(this, 10), dp(this, 16), dp(this, 10));
        r.setBackgroundResource(ripple(this, false));
        r.addView(lead);
        LinearLayout tx = texts(title, info, 19);
        tx.setPaddingRelative(dp(this, 16), 0, dp(this, 16), 0);
        r.addView(tx, weight1());
        r.addView(icon(this, R.drawable.mcp_chevron, MUTED, 18));
        r.setOnClickListener(onClick);
        return r;
    }

    /** A switch, which only the user's own finger flips. */
    final View toggle(String title, String info, boolean on, Toggle flipped) {
        LinearLayout r = switchRow(this, title, info, on, flipped);
        byHand(r);
        return r;
    }

    /** The top of a page that was opened from another: Back and its title. */
    final View top(String title) {
        LinearLayout r = row(this);
        View back = icon(this, R.drawable.mcp_back, TEXT, 48);
        int p = dp(this, 12);
        back.setPadding(p, p, p, p);
        back.setContentDescription(getString(R.string.perms_back));
        back.setBackgroundResource(ripple(this, true));
        back.setOnClickListener(v -> finish());
        r.addView(back);
        TextView t = line(0, 20, 28, 600, TEXT);
        t.setText(title);
        t.setPaddingRelative(dp(this, 8), 0, 0, 0);
        t.setAccessibilityHeading(true);
        r.addView(t, weight1());
        return r;
    }

    /** The title of a sheet. */
    final TextView heading(int res) {
        TextView t = line(res, 20, 28, 600, TEXT);
        t.setAccessibilityHeading(true);
        return t;
    }

    /** Buttons side by side, or one alone. */
    final LinearLayout side(View... buttons) {
        LinearLayout r = row(this);
        for (View b : buttons) {
            LinearLayout.LayoutParams p = weight1();
            if (r.getChildCount() > 0) p.setMarginStart(dp(this, 10));
            r.addView(b, p);
        }
        return r;
    }
}
