package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.provider.Settings;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The watch app's look: its colours, its sizes, and the small parts all screens are made of. For the main thread. */
final class WearUi {
    static final int BLACK = 0xFF000000, CARD = 0xFF1D1B19, BUTTON = 0xFF2A2724, MINE = 0xFF4A3A2E;
    static final int TEXT = 0xFFF3EFE8, TEXT2 = 0xFFC9C3B9, MUTED = 0xFFA39D93, DARK = 0xFF1A1714, LIGHT = 0xFFFFF8F1;
    static final int ORANGE = 0xFFE07850, RED = 0xFFF0A090, OK = 0xFF5CC08A;
    static final int SWITCH_ON = 0xFFD0683F, SWITCH_OFF = 0xFF4A443D;

    /** The design is drawn for a round screen this wide; everything grows and shrinks with the screen's real width. */
    static final float DESIGN = 456;
    /** The smallest text, in sp, and the smallest side of what can be tapped, in dp: Google's rules for watch apps. */
    private static final float SMALLEST = 12, TOUCH = 48;
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    /** The screen's width in pixels, which is the circle's diameter, and how much of its height can be seen. */
    static int width = 320, height = 320;
    /** How far the bottom is cut off: 0 for a full circle, 1 for as much as in the design (43 of 456). */
    static float flat;

    private WearUi() {
    }

    static void size(int w, int usable) {
        width = w;
        height = usable;
        flat = Math.max(0, Math.min(1.5f, (w - usable) * DESIGN / w / 43));
    }

    /** A length of the design in pixels. */
    static int px(float design) {
        return Math.round(design * width / DESIGN);
    }

    /** The smallest side of what can be tapped, in pixels. */
    static int touch(Context c) {
        return (int) Math.ceil(TOUCH * c.getResources().getDisplayMetrics().density);
    }

    /** Between the design's value for a full circle and the one for a flat bottom. */
    static float low(float round, float cut) {
        return round + (cut - round) * Math.min(1, flat);
    }

    /** A text size of the design in sp, so that it also follows the size the user has set for texts. */
    static float sp(Context c, float design) {
        return Math.max(SMALLEST, design * width / DESIGN / c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, CharSequence s, float size, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(c, size));
        t.setTextColor(color);
        t.setTypeface(weight >= 700 ? Typeface.DEFAULT_BOLD : weight >= 500 ? MEDIUM : Typeface.DEFAULT);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Text in the middle, with the lines as far apart as in the design. */
    static TextView line(Context c, CharSequence s, float size, int color, int weight) {
        TextView t = text(c, s, size, color, weight);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        t.setLineSpacing(0, 1.12f);
        return t;
    }

    /** At most this many lines, with dots where it goes on. */
    static TextView clip(TextView t, int lines) {
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static ImageView icon(Context c, int res, float size, int color) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        if (color != 0) v.setColorFilter(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(px(size), px(size)));
        return v;
    }

    static ImageView face(Context c, int res, float size) {
        ImageView v = icon(c, res, size, 0);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    /** A round button with an icon; the label is for people who hear the screen. */
    static ImageView round(Context c, int res, float icon, int color, float size, int back, int label, Runnable tap) {
        ImageView v = disc(c, res, icon, color, size, back);
        int more = reach(v, px(size));
        int in = px((size - icon) / 2) + more;
        v.setPadding(in, in, in, in); // (after the background, which brings a padding of its own)
        v.setLayoutParams(new LinearLayout.LayoutParams(px(size) + 2 * more, px(size) + 2 * more));
        v.setContentDescription(c.getText(label));
        tap(v, tap);
        return v;
    }

    /** What a round button looks like. */
    static ImageView disc(Context c, int res, float icon, int color, float size, int back) {
        ImageView v = icon(c, res, size, color);
        int in = px((size - icon) / 2);
        v.setPadding(in, in, in, in);
        v.setBackground(press(back, px(size / 2), 0));
        return v;
    }

    /**
     * On a small watch a button is smaller than a finger: the view gets more room round what is drawn, on each side so much
     * (the answer), and its background keeps its size. Whoever places it takes that off again (beyond).
     */
    static int reach(View v, int side) {
        int more = Math.max(0, (touch(v.getContext()) - side + 1) / 2);
        if (more > 0) {
            Drawable drawn = v.getBackground();
            // (taken off first: a view that gets another background cuts the old one off from whatever holds it by then, and
            // the button wouldn't light up)
            v.setBackground(null);
            v.setBackground(new InsetDrawable(drawn, more));
        }
        return more;
    }

    /** How far a button's view goes beyond what is drawn of it. */
    static int beyond(View v) {
        Rect r = new Rect();
        return v.getBackground() instanceof InsetDrawable && v.getBackground().getPadding(r) ? r.top : 0;
    }

    /** How much further apart than the gap two buttons have to be, so that what can be tapped of them doesn't overlap. */
    static int wider(float gap, View a, View b) {
        return Math.max(0, beyond(a) + beyond(b) - px(gap));
    }

    /** Buttons side by side, with the gap between what is drawn of them, or more where fingers need it. */
    static LinearLayout buttons(Context c, float gap, View... all) {
        LinearLayout l = across(c, 0);
        View before = null;
        for (View b : all) {
            if (b == null) continue;
            if (before != null) ((LinearLayout.LayoutParams) b.getLayoutParams()).setMarginStart(px(gap) + wider(gap, before, b) - beyond(before) - beyond(b));
            l.addView(b);
            before = b;
        }
        return l;
    }

    static ImageView round(Context c, int res, float size, int label, Runnable tap) {
        return round(c, res, 40, TEXT, size, BUTTON, label, tap);
    }

    static void tap(View v, Runnable r) {
        v.setOnClickListener(r == null ? null : x -> r.run());
        if (r == null) v.setClickable(false);
    }

    /** A filled shape that lights up while it's pressed, with a line round it when line isn't 0. */
    static Drawable press(int fill, float radius, int line) {
        GradientDrawable shape = shape(fill, radius);
        if (line != 0) shape.setStroke(Math.max(2, px(3)), line);
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), shape, shape(0xFFFFFFFF, radius));
    }

    static GradientDrawable shape(int fill, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        return g;
    }

    static LinearLayout column(Context c, float gap) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        space(l, gap);
        return l;
    }

    static LinearLayout across(Context c, float gap) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER);
        space(l, gap);
        return l;
    }

    /** The same room between all children that show. */
    private static void space(LinearLayout l, float gap) {
        ShapeDrawable d = new ShapeDrawable();
        d.getPaint().setColor(Color.TRANSPARENT);
        d.setIntrinsicWidth(px(gap));
        d.setIntrinsicHeight(px(gap));
        l.setDividerDrawable(d);
        l.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
    }

    static LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Sets a text only when it's another one, so that a screen that is told of every change isn't laid out for nothing. */
    static void set(TextView t, CharSequence s) {
        if (!TextUtils.equals(t.getText(), s)) t.setText(s);
    }

    /** "#E89A7C" as a colour, or the other one when it's no such text. */
    static int color(String hex, int other) {
        if (hex == null || hex.isEmpty()) return other;
        try {
            return Color.parseColor(hex) | 0xFF000000;
        } catch (IllegalArgumentException e) {
            return other;
        }
    }

    /** An agent's colour, as in Buddy on the phone, for the answers of the phone that name an agent without it. */
    static int agent(String id) {
        switch (id) {
            case "codex": return 0xFF9DB3FF;
            case "opencode": return 0xFF7FD6A7;
            case "agy": return 0xFFBFA9FF;
            case "grok": return 0xFFD7D3CC;
            case "copilot": return 0xFF6FD3D9;
            case "pi": return 0xFFE8C46A;
            case "vibe": return 0xFFFF9D66;
            case "muse": return 0xFF8DB8FF;
            case "hermes": return 0xFFFFD75E;
            case "claude": return 0xFFE89A7C;
            default: return TEXT2;
        }
    }

    /** An agent's two letters, as in its sign on the phone; for one this watch app doesn't know, the first two of its id. */
    static String letters(String id) {
        switch (id) {
            case "codex": return "CX";
            case "opencode": return "OC";
            case "agy": return "AG";
            case "grok": return "GK";
            case "copilot": return "CP";
            case "vibe": return "MV";
            case "claude": return "CC";
            default: return id.substring(0, Math.min(2, id.length())).toUpperCase(java.util.Locale.ROOT);
        }
    }

    /** Whether the user has switched animations off. */
    static boolean still(Context c) {
        return Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1) == 0;
    }
}
