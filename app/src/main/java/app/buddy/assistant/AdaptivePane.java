package app.buddy.assistant;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static app.buddy.assistant.Ui.*;

/** A leading list beside a detail screen. The same detail stays attached while the window changes size. */
final class AdaptivePane {
    private final LinearLayout list;
    private boolean visible;
    private final ScrollView rail;

    // Leave at least 440dp for the detail and keep short landscape phone windows single-pane.
    static int railDp(int width, int height) {
        return width < 680 || height < 480 ? 0 : Math.max(240, Math.min(340, width / 3));
    }

    static int detailDp(Activity a) {
        android.graphics.Rect bounds = a.getWindowManager().getCurrentWindowMetrics().getBounds();
        float density = a.getResources().getDisplayMetrics().density;
        int width = Math.round(bounds.width() / density);
        return width - railDp(width, Math.round(bounds.height() / density));
    }

    static View wrap(Activity a, View detail, Consumer<AdaptivePane> populate) {
        ScrollView rail = new ScrollView(a);
        rail.setBackgroundColor(CARD);
        rail.setVisibility(View.GONE);
        LinearLayout root = new LinearLayout(a) {
            private AdaptivePane pane;
            private int lastWidth, lastHeight;

            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                if (widthSpec != lastWidth || heightSpec != lastHeight) {
                    lastWidth = widthSpec;
                    lastHeight = heightSpec;
                    // The root's width follows a fold even without a configuration callback. Its height may
                    // shrink for the keyboard, so use the window's full height for the landscape cutoff.
                    float density = a.getResources().getDisplayMetrics().density;
                    int width = Math.round(MeasureSpec.getSize(widthSpec) / density);
                    int height = Math.round(a.getWindowManager().getCurrentWindowMetrics().getBounds().height() / density);
                    int side = railDp(width, height);
                    rail.getLayoutParams().width = dp(a, side);
                    if (side > 0 && pane == null) {
                        pane = new AdaptivePane(a, rail);
                        rail.addView(pane.list);
                    }
                    if (pane != null && pane.visible != (side > 0)) {
                        pane.visible = side > 0;
                        rail.setVisibility(pane.visible ? View.VISIBLE : View.GONE);
                        if (pane.visible) populate.accept(pane);
                    }
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(detail.getFitsSystemWindows());
        detail.setFitsSystemWindows(false);
        root.addView(rail, new LinearLayout.LayoutParams(0, MATCH_PARENT));
        root.addView(detail, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        return root;
    }

    private AdaptivePane(Activity a, ScrollView rail) {
        this.rail = rail;
        int y = a.getIntent().getIntExtra("sidebar_y", 0);
        if (y > 0) rail.post(() -> rail.scrollTo(0, y));
        list = column(a);
        int pad = dp(a, 12);
        list.setPaddingRelative(pad, pad, pad, pad);
        TextView heading = title(a, a.getString(R.string.ui_nav_chats), 20);
        heading.setPaddingRelative(pad, pad, pad, pad);
        list.addView(heading, full());
    }

    int scrollY() { return rail.getScrollY(); }

    boolean isVisible() { return visible; }

    void clear() {
        list.removeViews(1, list.getChildCount() - 1);
    }

    void item(String label, boolean selected, Runnable open) {
        android.content.Context c = list.getContext();
        TextView link = title(c, label, 15);
        int pad = dp(c, 12);
        link.setPaddingRelative(pad, pad, pad, pad);
        link.setMinHeight(dp(c, 52));
        link.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        link.setMaxLines(2);
        link.setEllipsize(android.text.TextUtils.TruncateAt.END);
        link.setSelected(selected);
        if (selected) {
            link.setBackground(rounded(c, ACCENT_SOFT, 14));
            link.setTextColor(ACCENT_TEXT);
            link.post(() -> link.requestRectangleOnScreen(new android.graphics.Rect(0, 0, link.getWidth(), link.getHeight()), true));
        } else {
            link.setBackgroundResource(ripple(c, false));
            link.setOnClickListener(v -> open.run());
        }
        list.addView(link, full());
    }
}
