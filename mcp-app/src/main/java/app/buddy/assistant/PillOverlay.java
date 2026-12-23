package app.buddy.assistant;

import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.buddy.assistant.Ui.*;

/**
 * "Paused", with Stop and Continue, over the app the user took the phone for, for as long as the pause is; or who uses the
 * phone, with Stop, where Android doesn't show the chip that says so.
 */
final class PillOverlay {
    enum Says { PAUSED, AT_WORK }

    private final ScreenService svc;
    private final OverlayCard window;
    private Says says;
    private boolean atTop;

    PillOverlay(ScreenService svc) {
        this.svc = svc;
        window = new OverlayCard(svc);
    }

    /** Puts it up or takes it down (null; main thread). top: which end of the screen a card leaves free. */
    void update(Says now, boolean top) {
        if (now == null) {
            window.hide();
        } else if (!window.up() || top != atTop || now != says) {
            says = now;
            atTop = top;
            window.show(view(), top); // (when it can't show, the pause still ends by Stop, Continue in the notice, or itself)
        }
    }

    void hide() {
        window.hide();
    }

    void passThrough(boolean on) {
        window.passThrough(on);
    }

    private OverlayCard.Root view() {
        Theme.load(svc);
        OverlayCard.Root root = new OverlayCard.Root(svc, () -> {
            if (window.up()) window.show(view(), atTop);
        });
        LinearLayout r = row(svc);
        r.setMinimumHeight(dp(svc, 64));
        r.setPaddingRelative(dp(svc, 14), dp(svc, 8), dp(svc, 8), dp(svc, 8));
        r.setBackground(rounded(svc, CARD, 32));
        r.addView(OverlayCard.appIcon(svc, svc.getPackageName(), 32));
        String text = says == Says.PAUSED ? svc.getString(R.string.mcp_paused)
                : svc.getString(R.string.mcp_using_title, McpScreenHost.client(McpCalls.last()));
        TextView t = OverlayCard.line(svc, text, 16, 22, 600, TEXT);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPaddingRelative(dp(svc, 12), 0, dp(svc, 8), 0);
        r.addView(t, weight1());
        TextView stop = OverlayCard.button(svc, R.string.control_stop, Theme.blend(ERR, CARD, 0.14f), ERR);
        stop.setPaddingRelative(dp(svc, 18), 0, dp(svc, 18), 0);
        stop.setOnClickListener(v -> svc.takeBackControl());
        r.addView(stop, wrap());
        if (says == Says.PAUSED) {
            TextView go = OverlayCard.button(svc, R.string.browser_continue, ACCENT, ON_ACCENT);
            go.setPaddingRelative(dp(svc, 20), 0, dp(svc, 20), 0);
            go.setOnClickListener(v -> svc.resume());
            LinearLayout.LayoutParams p = wrap();
            p.setMarginStart(dp(svc, 8));
            r.addView(go, p);
        }
        root.addView(r, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.setAccessibilityPaneTitle(text);
        return root;
    }
}
