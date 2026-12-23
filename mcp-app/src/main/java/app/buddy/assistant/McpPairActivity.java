package app.buddy.assistant;

import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.text.LineBreaker;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * "Let Buddy Code use your screen?". Buddy Code starts it once it has asked over the service, and what it shows comes from
 * that request alone: any app can start this screen, but without a request that waits it closes before it draws anything.
 * It gives back that the user allowed it or not, nothing else.
 */
public final class McpPairActivity extends McpScreen {
    /** The one with a request, or null (main thread). */
    private static McpPairActivity open;

    /** What it asks about: kept when Android makes this screen anew, until it is answered or a newer request comes. */
    private PairBook.Request asked;
    private FrameLayout page;
    private ScrollView scroll;
    /** The user said yes: what is left is Android's question about notices, over the empty screen. */
    private boolean allowed;

    /** Another request came: a dialog for an older one closes (main thread). */
    static void closeOutdated() {
        if (open != null && McpScreenHost.pairs().outdated(open.asked)) open.finish();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Pairs pairs = McpScreenHost.pairs();
        asked = state == null ? pairs.take() : saved(state);
        allowed = state != null && state.getBoolean("allowed");
        if (allowed) setResult(RESULT_OK); // (Android gives its answer to this new screen)
        if (asked == null || pairs.outdated(asked)) {
            finish();
            return;
        }
        open = this;
        page = new FrameLayout(this);
        page.setBackgroundColor(0x9E000000);
        setContentView(protect(page)); // only the user decides here, never an agent
        // the shade goes over the whole screen, and the sheet keeps clear of the bars
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);
        View decor = getWindow().getDecorView(); // (the way Theme sets it: Android listens to one of the two ways)
        decor.setSystemUiVisibility(decor.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        page.setOnApplyWindowInsetsListener((v, in) -> {
            Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top + dp(this, 24), i.right, 0);
            if (page.getChildCount() > 0) clearOf(page.getChildAt(0), i.bottom);
            return in;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = this;
        render(); // (screen access may be on now)
        backFromSettings();
    }

    @Override
    protected void onDestroy() {
        if (open == this) open = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------------ the request, over this screen's end and new start

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (asked == null) return;
        out.putBoolean("allowed", allowed);
        out.putString("pkg", asked.caller.pkg);
        out.putString("digest", asked.caller.digest);
        out.putInt("uid", asked.caller.uid);
        out.putLong("installed", asked.installed);
        out.putLong("at", asked.at);
    }

    /** Only Android gives this back, never the app that started the screen. */
    private static PairBook.Request saved(Bundle s) {
        String pkg = s.getString("pkg"), digest = s.getString("digest");
        if (pkg == null || digest == null) return null;
        return new PairBook.Request(new CallerRules.Caller(s.getInt("uid"), pkg, digest), s.getLong("installed"), s.getLong("at"));
    }

    // ------------------------------------------------------------------ what it shows

    @Override
    void render() {
        if (allowed) return;
        Pairs pairs = McpScreenHost.pairs();
        PackageInfo app = pairs.info(asked.caller.pkg);
        if (app == null) { // (uninstalled meanwhile)
            finish();
            return;
        }
        int y = scroll == null ? 0 : scroll.getScrollY();
        page.removeAllViews();
        LinearLayout sheet = column(this);
        sheet.setPaddingRelative(dp(this, 24), dp(this, 12), dp(this, 24), dp(this, 32));
        sheet.setBackground(corners(this, CARD, 28, 28, 0, 0));
        View handle = new View(this);
        handle.setBackground(rounded(this, OUTLINE, 2));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(this, 36), dp(this, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(this, 24);
        sheet.addView(handle, hp);
        // the text scrolls on a short screen, the buttons stay in sight
        scroll = new ScrollView(this);
        scroll.addView(about(pairs, app));
        LinearLayout.LayoutParams sp = full();
        sp.weight = 1;
        sheet.addView(scroll, sp);
        LinearLayout buttons = row(this);
        TextView no = OverlayCard.button(this, R.string.mcp_pair_no, CARD2, TEXT), yes = OverlayCard.button(this, R.string.setup_allow, ACCENT, ON_ACCENT);
        no.setOnClickListener(v -> finish()); // (the answer is no unless it is set)
        byHand(yes);
        yes.setOnClickListener(v -> {
            if (hasLock()) unlock(getString(R.string.mcp_pair_title, pairs.label(app)), this::pair);
            else pair();
        });
        buttons.addView(no, weight1());
        LinearLayout.LayoutParams second = weight1();
        second.setMarginStart(dp(this, 10));
        buttons.addView(yes, second);
        sheet.addView(buttons, below(24));
        page.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        page.requestApplyInsets();
        if (y > 0) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void clearOf(View sheet, int bar) {
        sheet.setPaddingRelative(sheet.getPaddingStart(), sheet.getPaddingTop(), sheet.getPaddingEnd(), Math.max(dp(this, 32), bar + dp(this, 16)));
    }

    private View about(Pairs pairs, PackageInfo app) {
        String pkg = asked.caller.pkg;
        LinearLayout c = column(this);
        LinearLayout icons = row(this);
        icons.setGravity(Gravity.CENTER);
        icons.addView(OverlayCard.appIcon(this, pkg, 60));
        for (int i = 0; i < 3; i++) {
            View dot = dot(this, MUTED, 6);
            ((LinearLayout.LayoutParams) dot.getLayoutParams()).setMarginStart(dp(this, i == 0 ? 15 : 8));
            icons.addView(dot);
        }
        View own = appIcon(60);
        ((LinearLayout.LayoutParams) own.getLayoutParams()).setMarginStart(dp(this, 15));
        icons.addView(own);
        c.addView(icons, full());
        TextView title = middle(getString(R.string.mcp_pair_title, pairs.label(app)), 22, 29, 600, TEXT);
        title.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED);
        title.setAccessibilityHeading(true);
        c.addView(title, below(20));
        c.addView(middle(getString(pairs.fromPlay(pkg) ? R.string.mcp_pair_from_play : R.string.mcp_pair_from_other), 14, 20, 400, MUTED), below(4));
        c.addView(middle(pkg, 14, 20, 400, MUTED), full());
        c.addView(middle(getString(R.string.mcp_certificate, CallerRules.brief(asked.caller.digest)), 14, 20, 400, MUTED), full());
        if (pairs.changed(asked.caller)) c.addView(changedCertificate(), below(16));

        if (Edition.accessibilityEnabled(this)) {
            c.addView(can(R.drawable.mcp_eye, R.string.mcp_pair_see), below(24));
            c.addView(can(R.drawable.mcp_tap, R.string.mcp_pair_tap), below(14));
            c.addView(can(R.drawable.mcp_open, R.string.mcp_pair_open), below(14));
            c.addView(line(R.string.mcp_pair_when, 14, 20, 400, TEXT2), below(20));
        } else { // what the first page says about the accessibility service, before its settings open from here
            c.addView(point(R.drawable.mcp_eye, R.string.mcp_setup_read, R.string.mcp_setup_read_info), below(24));
            c.addView(point(R.drawable.mcp_tap, R.string.mcp_setup_tap, R.string.mcp_setup_tap_info), below(16));
            c.addView(can(R.drawable.mcp_open, R.string.mcp_pair_open), below(16));
            c.addView(point(R.drawable.mcp_shield, R.string.mcp_setup_ask, R.string.mcp_setup_ask_info), below(16));
            c.addView(turnOnHere(), below(20));
        }
        c.addView(line(R.string.mcp_pair_linux, 14, 20, 400, TEXT2), below(12));
        return c;
    }

    private View changedCertificate() {
        LinearLayout r = row(this);
        r.setGravity(Gravity.TOP);
        r.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        r.setBackground(rounded(this, ERR_SOFT, 16));
        r.addView(icon(this, R.drawable.mcp_alert, ERR, 22));
        TextView t = line(R.string.mcp_pair_changed, 14, 20, 400, TEXT);
        t.setPaddingRelative(dp(this, 12), 0, 0, 0);
        r.addView(t, weight1());
        return r;
    }

    /** Screen access is off: it can be turned on from here, and Allow doesn't wait for it. */
    private View turnOnHere() {
        LinearLayout box = column(this);
        box.setPaddingRelative(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 8));
        box.setBackground(rounded(this, CARD2, 18));
        box.addView(line(R.string.mcp_access_off, 16, 22, 600, TEXT), full());
        box.addView(line(R.string.mcp_pair_off, 14, 20, 400, TEXT2), below(2));
        box.addView(line(R.string.mcp_setup_android, 14, 20, 400, TEXT2), below(8));
        box.addView(turnOn(), below(14));
        box.addView(greyedOut(), below(4));
        return box;
    }

    /** A thing its agents can do. */
    private View can(int icon, int what) {
        LinearLayout r = row(this);
        r.addView(icon(this, icon, ACCENT_TEXT, 24));
        TextView t = line(what, 16, 24, 400, TEXT);
        t.setPaddingRelative(dp(this, 16), 0, 0, 0);
        r.addView(t, weight1());
        return r;
    }

    private TextView middle(String s, int sp, int lineSp, int weight, int color) {
        TextView t = line(0, sp, lineSp, weight, color);
        t.setText(s);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        return t;
    }

    // ------------------------------------------------------------------ the answer

    private void pair() {
        if (isFinishing()) return; // (a newer request just closed it)
        if (!McpScreenHost.pairs().pair(asked)) {
            Toast.makeText(this, R.string.mcp_pair_gone, Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        setResult(RESULT_OK);
        if (noticesAllowed()) {
            finish();
            return;
        }
        allowed = true;
        page.removeAllViews();
        askForNotices();
    }

    /** Whatever the answer was: Buddy Code hears that it may use the screen. */
    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (allowed) finish();
    }
}
