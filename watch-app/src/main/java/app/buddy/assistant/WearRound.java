package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.view.WindowInsets;
import android.widget.FrameLayout;

/**
 * What every screen lies in. The circle is as wide as the window; on a watch whose circle is cut off at the bottom, that
 * part is either missing from the window or reported as an inset, and in both cases the screen ends above it. A window that
 * is higher than wide keeps a square in its middle.
 */
final class WearRound extends FrameLayout {
    /** The part that can be seen: screens put their views in here. */
    final FrameLayout area;
    /** Called when the size is known, before the first layout, and again if it ever changes. */
    private final Runnable sized;
    private int inset, w = -1, usable = -1;
    /** Only a build for testing sets these: a bottom that is cut off by so many of the design's 456, and a round edge. */
    private float cut;
    private Path edge;

    WearRound(Context c, Runnable sized) {
        super(c);
        this.sized = sized;
        setBackgroundColor(WearUi.BLACK);
        area = new FrameLayout(c);
        addView(area);
    }

    void pretend(float cut) {
        this.cut = cut;
        edge = new Path();
        w = -1;
        requestLayout();
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        int bottom = insets.getSystemWindowInsetBottom();
        if (bottom != inset) {
            inset = bottom;
            requestLayout();
        }
        return insets;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        // (the bar at the bottom of a phone, on which a build for testing runs, is no part of the square)
        int seen = Math.min(width, height - (height > width ? 0 : inset)) - Math.round(cut * width / WearUi.DESIGN);
        if (width > 0 && seen > 0 && (width != w || seen != usable)) {
            w = width;
            usable = seen;
            WearUi.size(width, seen);
            if (edge != null) {
                edge.reset();
                edge.addCircle(width / 2f, width / 2f, width / 2f, Path.Direction.CW);
            }
            sized.run();
        }
        area.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.max(0, seen), MeasureSpec.EXACTLY));
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int from = Math.max(0, (bottom - top - (right - left)) / 2);
        area.layout(0, from, right - left, from + area.getMeasuredHeight());
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (edge == null) {
            super.dispatchDraw(canvas);
            return;
        }
        int save = canvas.save();
        canvas.translate(0, area.getTop());
        canvas.clipPath(edge);
        canvas.translate(0, -area.getTop());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }
}
