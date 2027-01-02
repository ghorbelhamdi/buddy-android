package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Shared look for the app screens: theme colours (set by {@link Theme}), type, and building blocks. */
final class Ui {
    // Palette: filled by Theme.load() from the appearance settings (dark/light, accent, surface).
    static int BG = 0xFF121110, CARD = 0xFF1D1B19, CARD2 = 0xFF2A2724, TEXT = 0xFFF3EFE8, MUTED = 0xFFA39D93,
            TEXT2 = 0xFFC9C3B9,       // secondary text: previews, body copy under titles
            ACCENT = 0xFFD97757, USER = 0xFF4A3A2E,
            OK = 0xFF5CC08A, ERR = 0xFFE58A7A, WARN = 0xFFE8A04C, // readable as small text on BG, CARD and CARD2
            ON_ACCENT = 0xFF1A1714,   // text on ACCENT
            ACCENT_TEXT = 0xFFD97757, // accent used as text on BG/CARD (darker in light mode)
            NAV = 0xFF24221F,         // the floating bottom nav pill
            CODE = 0xFF0F0E0D,        // terminal/code block background
            CODE_TEXT = 0xFFF4EFE6,
            LINE = 0x0FF4EFE6,        // dividers
            OUTLINE = 0x1FF4EFE6,     // chip/input borders
            ACCENT_SOFT = 0x29D97757,
            ERR_SOFT = 0x1FE58A7A;
    static boolean DARK = true;

    private static final Map<String, Typeface> FONTS = new HashMap<>();

    private Ui() {
    }

    // ------------------------------------------------------------------ basics

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Is the app's language written from right to left? (For a drawable that points somewhere: layouts turn by themselves.) */
    static boolean rtl(Context c) {
        return c.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    /** The app's language, for changing the case of text the user sees (Turkish i/İ). */
    static java.util.Locale locale(Context c) {
        return c.getResources().getConfiguration().getLocales().get(0);
    }

    /** Geist at a weight (400…700); falls back to the system font. */
    static Typeface sans(Context c, int weight) {
        return font(c, "fonts/Geist.ttf", weight, weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    /** Geist Mono at a weight; falls back to the system monospace. */
    static Typeface mono(Context c, int weight) {
        return font(c, "fonts/GeistMono.ttf", weight, Typeface.MONOSPACE);
    }

    private static Typeface font(Context c, String path, int weight, Typeface fallback) {
        String k = path + weight;
        Typeface t = FONTS.get(k);
        if (t == null) {
            try {
                t = new Typeface.Builder(c.getAssets(), path).setFontVariationSettings("'wght' " + weight).build();
            } catch (Exception e) {
                t = fallback;
            }
            if (t == null) t = fallback;
            FONTS.put(k, t);
        }
        return t;
    }

    static TextView text(Context c, String s, int sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(sans(c, 400));
        return t;
    }

    static TextView title(Context c, String s, int sp) {
        TextView t = text(c, s, sp, TEXT);
        t.setTypeface(sans(c, 600));
        return t;
    }

    static TextView monoText(Context c, String s, int sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(mono(c, 400));
        return t;
    }

    /** The quiet "free · limited" tag beside an agent's name in the pickers (Account.freeTier). */
    static TextView freeTag(Context c) {
        TextView tag = monoText(c, c.getString(R.string.agent_tag_free), 11, MUTED);
        tag.setPaddingRelative(dp(c, 6), dp(c, 1), dp(c, 6), dp(c, 1));
        tag.setBackground(rounded(c, CARD2, 6));
        return tag;
    }

    /** A small "Scheduled" over a message Buddy sent at the chat's scheduled time (see Schedules). */
    static LinearLayout scheduledTag(Context c) {
        LinearLayout tag = row(c);
        tag.setGravity(Gravity.CENTER_VERTICAL);
        tag.addView(icon(c, R.drawable.ms_schedule, MUTED, 14));
        TextView tt = monoText(c, c.getString(R.string.schedule_marker), 11, MUTED);
        tt.setPaddingRelative(dp(c, 4), 0, 0, 0);
        tag.addView(tt);
        return tag;
    }

    /** "edited", small under a message the user edited (issue #44). */
    static TextView editedMark(Context c) {
        TextView ed = monoText(c, c.getString(R.string.chat_edited), 11, MUTED);
        ed.setPaddingRelative(0, dp(c, 3), dp(c, 6), 0);
        return ed;
    }

    /**
     * A sent message's file in Linux tools: its name and where it is, as an attachment's chip looks. openFolder: a tap,
     * with the folder it is in.
     */
    static View linuxFileChip(Context c, String path, java.util.function.Consumer<String> openFolder) {
        LinearLayout chip = row(c);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPaddingRelative(dp(c, 10), dp(c, 8), dp(c, 12), dp(c, 8));
        chip.setBackground(corners(c, USER, 16, 16, 6, 16));
        chip.addView(icon(c, R.drawable.ms_terminal, TEXT, 20));
        LinearLayout tx = column(c);
        tx.setPaddingRelative(dp(c, 8), 0, 0, 0);
        TextView name = single(text(c, path.substring(path.lastIndexOf('/') + 1), 14, TEXT));
        name.setMaxWidth(dp(c, 220));
        tx.addView(name);
        tx.addView(single(text(c, c.getString(R.string.chat_attach_in_linux), 12, TEXT2)));
        chip.addView(tx);
        chip.setOnClickListener(v -> openFolder.accept(path.substring(0, Math.max(1, path.lastIndexOf('/'))))); // its folder
        return chip;
    }

    /** Where a small mark over a user's message goes (Scheduled, who it went to): at its end, close to it. */
    static LinearLayout.LayoutParams overMessage(Context c) {
        LinearLayout.LayoutParams p = wrap();
        p.gravity = Gravity.END;
        p.topMargin = dp(c, 12);
        p.bottomMargin = -dp(c, 8);
        return p;
    }

    static TextView single(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static GradientDrawable rounded(Context c, int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable outlined(Context c, int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = rounded(c, fill, radiusDp);
        d.setStroke(dp(c, strokeDp), stroke);
        return d;
    }

    /**
     * The text cursor and the selection handles of a field in Buddy's accent. Without this they come from the phone's
     * own theme, whatever Buddy's appearance is set to: near-black on Buddy's dark surfaces on some phones (issue #117).
     * Every text field calls this where it's built.
     */
    static void caret(android.widget.EditText et) {
        Context c = et.getContext();
        GradientDrawable bar = new GradientDrawable();
        bar.setColor(ACCENT_TEXT);
        bar.setCornerRadius(dp(c, 1));
        bar.setSize(dp(c, 2), dp(c, 18)); // the width counts; the field stretches it to the line's height
        et.setTextCursorDrawable(bar);
        android.graphics.drawable.Drawable h = tinted(et.getTextSelectHandle());
        if (h != null) et.setTextSelectHandle(h);
        h = tinted(et.getTextSelectHandleLeft());
        if (h != null) et.setTextSelectHandleLeft(h);
        h = tinted(et.getTextSelectHandleRight());
        if (h != null) et.setTextSelectHandleRight(h);
        et.setHighlightColor(Theme.withAlpha(ACCENT, 0x55));
    }

    private static android.graphics.drawable.Drawable tinted(android.graphics.drawable.Drawable d) {
        if (d == null) return null;
        d = d.mutate();
        d.setTint(ACCENT_TEXT);
        return d;
    }

    /** Per-corner radii in dp: top-left, top-right, bottom-right, bottom-left. */
    static GradientDrawable corners(Context c, int color, int tl, int tr, int br, int bl) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        float a = dp(c, tl), b = dp(c, tr), e = dp(c, br), f = dp(c, bl);
        d.setCornerRadii(new float[]{a, a, b, b, e, e, f, f});
        return d;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(color));
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return i;
    }

    static View dot(Context c, int color, int sizeDp) {
        View v = new View(c);
        v.setBackground(oval(color));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp));
        p.gravity = Gravity.CENTER_VERTICAL;
        v.setLayoutParams(p);
        return v;
    }

    static int ripple(Context c, boolean borderless) {
        TypedValue tv = new TypedValue();
        c.getTheme().resolveAttribute(borderless ? android.R.attr.selectableItemBackgroundBorderless
                : android.R.attr.selectableItemBackground, tv, true);
        return tv.resourceId;
    }

    /** A transparent icon button with a round ripple; 48dp touch target. */
    static ImageButton iconButton(Context c, int icon, String description) {
        return iconButton(c, icon, description, TEXT);
    }

    static ImageButton iconButton(Context c, int icon, String description, int tint) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setContentDescription(description);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setBackgroundResource(ripple(c, true));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return b;
    }

    /**
     * The scroll view in a frame, with a round arrow over its lower edge that jumps to the end: there while the end
     * is most of a screen away or more, gone near it (a long chat is a long way to scroll back down). toEnd does the
     * jump; null is a plain scroll to the end. The frame goes where the scroll view would.
     */
    static android.widget.FrameLayout withJumpToEnd(Context c, final android.widget.ScrollView sv, final Runnable toEnd) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(c);
        f.addView(sv, new android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        final ImageButton b = new ImageButton(c); // (built here: the bubble's panel has no theme for iconButton's ripple)
        b.setImageResource(R.drawable.ms_arrow_upward);
        b.setRotation(180);
        b.setImageTintList(ColorStateList.valueOf(TEXT));
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setContentDescription(c.getString(R.string.jump_to_end));
        b.setBackground(outlined(c, CARD2, 20, OUTLINE, 1));
        b.setElevation(dp(c, 6));
        b.setVisibility(android.view.View.GONE);
        android.widget.FrameLayout.LayoutParams p = new android.widget.FrameLayout.LayoutParams(dp(c, 40), dp(c, 40),
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = dp(c, 12);
        f.addView(b, p);
        final Runnable sync = () -> {
            int left = sv.getChildCount() == 0 ? 0 : sv.getChildAt(0).getHeight() - sv.getScrollY() - sv.getHeight();
            b.setVisibility(sv.getHeight() > 0 && left > sv.getHeight() * 3 / 4 ? android.view.View.VISIBLE : android.view.View.GONE);
        };
        final android.view.ViewTreeObserver.OnScrollChangedListener scrolled = sync::run;
        sv.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(android.view.View v) {
                v.getViewTreeObserver().addOnScrollChangedListener(scrolled);
            }

            @Override
            public void onViewDetachedFromWindow(android.view.View v) {
                v.getViewTreeObserver().removeOnScrollChangedListener(scrolled);
            }
        });
        if (sv.isAttachedToWindow()) sv.getViewTreeObserver().addOnScrollChangedListener(scrolled);
        sv.addOnLayoutChangeListener((v, l, t, r, bo, ol, ot, or, ob) -> sync.run()); // (what it holds grew or shrank)
        b.setOnClickListener(v -> {
            if (toEnd != null) toEnd.run();
            else sv.post(() -> sv.smoothScrollTo(0, sv.getChildCount() == 0 ? 0 : sv.getChildAt(0).getHeight()));
        });
        return f;
    }

    static Button button(Context c, String label, boolean primary) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTextColor(primary ? ON_ACCENT : TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(sans(c, 600));
        b.setPaddingRelative(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        b.setMinHeight(dp(c, 44));
        b.setMinimumHeight(dp(c, 44));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setBackground(rounded(c, primary ? ACCENT : CARD2, 14));
        return b;
    }

    static Button outlinedButton(Context c, String label, int color) {
        Button b = button(c, label, false);
        b.setTextColor(color);
        b.setBackground(outlined(c, 0x00000000, 14, Theme.withAlpha(color, 0x80), 1));
        return b;
    }

    /** The red action: Stop, Delete, Turn off, Deny. */
    static Button dangerButton(Context c, String label) {
        Button b = button(c, label, false);
        b.setTextColor(ERR);
        b.setBackground(rounded(c, ERR_SOFT, 14));
        return b;
    }

    /** An action in words alone, at the end of a heading ("Set all"): accent, 44dp high. */
    static Button textAction(Context c, String label, View.OnClickListener l) {
        Button b = button(c, label, false);
        b.setTextColor(ACCENT_TEXT);
        b.setBackgroundResource(ripple(c, false));
        b.setPaddingRelative(dp(c, 10), 0, dp(c, 10), 0);
        b.setOnClickListener(l);
        return b;
    }

    static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weight1() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    // ------------------------------------------------------------- components

    /** 13sp/600 muted sentence-case label above a group of cards; padding 20/20/20/8. */
    static TextView sectionLabel(Context c, String s) {
        TextView t = text(c, s, 13, MUTED);
        t.setTypeface(sans(c, 600));
        t.setPaddingRelative(dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 8));
        t.setAccessibilityHeading(true);
        return t;
    }

    /** The same with something at its end: a textAction ("Set all") or a quiet text ("96 GB free"). */
    static LinearLayout sectionLabel(Context c, String s, View end) {
        LinearLayout r = row(c);
        TextView t = sectionLabel(c, s);
        t.setPaddingRelative(0, 0, dp(c, 12), 0);
        r.addView(t, weight1());
        r.addView(end, wrap());
        boolean tap = end.hasOnClickListeners(); // (a button brings its own 44dp and the space around its words)
        r.setPaddingRelative(dp(c, 20), dp(c, tap ? 8 : 20), dp(c, tap ? 10 : 20), dp(c, tap ? 0 : 8));
        return r;
    }

    /** A screen's large title (34sp, tight), as on Chats and Settings. */
    static TextView largeTitle(Context c, String s) {
        TextView t = text(c, s, 34, TEXT);
        t.setTypeface(sans(c, 600));
        t.setLetterSpacing(-0.02f);
        t.setPaddingRelative(dp(c, 20), dp(c, 12), dp(c, 20), dp(c, 4));
        return t;
    }

    /**
     * A rounded CARD group holding rows, with a hairline between them (an inset list). Rows keep their own padding
     * and ripple; the group clips them to its corners.
     */
    static LinearLayout group(Context c) {
        LinearLayout g = column(c);
        g.setBackground(rounded(c, CARD, 20));
        g.setClipToOutline(true);
        return g;
    }

    /** Adds a row to a {@link #group(Context)}, with a divider above every row but the first. */
    static void addToGroup(Context c, LinearLayout group, View row) {
        addToGroup(c, group, row, 68); // a chat row: under the text, not the 40dp tile
    }

    /** As above, the divider starting textStartDp in: where the row's text begins. */
    static void addToGroup(Context c, LinearLayout group, View row, int textStartDp) {
        if (group.getChildCount() > 0) {
            View line = new View(c);
            line.setBackgroundColor(LINE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMarginStart(dp(c, textStartDp));
            group.addView(line, lp);
        }
        group.addView(row, full());
    }

    /**
     * A rounded group that draws the thin lines between its rows itself: add them with addView(row), and a row that is
     * hidden (GONE) takes its line with it. bg: CARD on a page, BG in a sheet. textStartDp: where the rows' text begins,
     * and so the lines: 16 for plain link and switch rows, 50 with an icon before them, 68 with a tile (see lead).
     * On a page it goes in with inset(c).
     */
    static LinearLayout rowGroup(Context c, int bg, int textStartDp) {
        LinearLayout g = group(c);
        g.setBackground(rounded(c, bg, bg == CARD ? 20 : 18));
        GradientDrawable line = new GradientDrawable();
        line.setColor(LINE);
        line.setSize(1, Math.max(1, dp(c, 1)));
        int in = dp(c, textStartDp);
        boolean rtl = rtl(c);
        g.setDividerDrawable(new android.graphics.drawable.InsetDrawable(line, rtl ? 0 : in, 0, rtl ? in : 0, 0));
        g.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        return g;
    }

    /** Layout params for a card or group inset 16dp from the screen's sides. */
    static LinearLayout.LayoutParams inset(Context c) {
        LinearLayout.LayoutParams p = full();
        p.leftMargin = p.rightMargin = dp(c, 16);
        return p;
    }

    /** Each agent's own color (as text on BG/CARD): Claude Code clay, Codex blue, OpenCode green, Antigravity violet,
     *  Grok grey, Copilot teal, Pi amber, Mistral Vibe orange, Muse Code blue, Hermes gold. */
    static int agentColor(String backend) {
        return agentColor(backend, DARK);
    }

    /** The same on a dark or a light ground, whatever the phone's theme is (a watch is always dark). */
    static int agentColor(String backend, boolean dark) {
        if ("vibe".equals(backend)) return dark ? 0xFFFF9D66 : 0xFFB8470A;
        if ("hermes".equals(backend)) return dark ? 0xFFFFD75E : 0xFF7A5C00;
        if ("muse".equals(backend)) return dark ? 0xFF8DB8FF : 0xFF1F5FD1;
        if ("codex".equals(backend)) return dark ? 0xFF9DB3FF : 0xFF3C5FCC;
        if ("opencode".equals(backend)) return dark ? 0xFF7FD6A7 : 0xFF23855A;
        if ("agy".equals(backend)) return dark ? 0xFFBFA9FF : 0xFF6A4FD0;
        if ("grok".equals(backend)) return dark ? 0xFFD7D3CC : 0xFF5A554E;
        if ("copilot".equals(backend)) return dark ? 0xFF6FD3D9 : 0xFF0F7C84;
        if ("pi".equals(backend)) return dark ? 0xFFE8C46A : 0xFF8A6A12;
        return dark ? 0xFFE89A7C : 0xFFB4532F;
    }

    /** 40×40 tile with "CC" (Claude Code), "CX" (Codex), "OC" (OpenCode), "AG" (Antigravity), "GK" (Grok), "CP"
     *  (Copilot), "PI" (Pi), "MV" (Mistral Vibe), "MU" (Muse Code) or "HE" (Hermes), in the agent's color. */
    static TextView agentTile(Context c, String backend) {
        TextView t = text(c, "codex".equals(backend) ? "CX" : "opencode".equals(backend) ? "OC"
                : "agy".equals(backend) ? "AG" : "grok".equals(backend) ? "GK" : "copilot".equals(backend) ? "CP"
                : "pi".equals(backend) ? "PI" : "vibe".equals(backend) ? "MV" : "muse".equals(backend) ? "MU"
                : "hermes".equals(backend) ? "HE" : "CC",
                13, agentColor(backend));
        t.setTypeface(sans(c, 700));
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(c, Theme.withAlpha(agentColor(backend), 0x29), 14));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)));
        return t;
    }

    /**
     * Opens a web address in the phone's browser. A phone with none (or none enabled) says so in a toast: starting
     * the link there throws, which took the whole screen down (issue #52).
     */
    static void openLink(Context c, String url) {
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
            if (!(c instanceof android.app.Activity)) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            android.widget.Toast.makeText(c, R.string.ui_no_app_for_link, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** Outlined mono chip with a trailing expand icon. */
    static LinearLayout chip(Context c, String s) {
        LinearLayout l = row(c);
        l.setPaddingRelative(dp(c, 10), dp(c, 4), dp(c, 6), dp(c, 4));
        l.setBackground(rounded(c, CARD, 14));
        TextView t = single(monoText(c, s, 12, TEXT2));
        l.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1)); // a chip short of room shortens its text, not the icon
        ImageView i = icon(c, R.drawable.ms_expand_more, MUTED, 16);
        l.addView(i);
        return l;
    }

    /** The bubble's "Linux tools" chip, beside its model chip: a terminal icon and the name (see paintLinuxChip). */
    static LinearLayout linuxChip(Context c) {
        LinearLayout l = row(c);
        l.setPaddingRelative(dp(c, 6), dp(c, 3), dp(c, 8), dp(c, 3));
        l.addView(icon(c, R.drawable.ms_terminal, MUTED, 14));
        TextView t = single(monoText(c, c.getString(R.string.chat_linux_tools), 12, MUTED));
        t.setPaddingRelative(dp(c, 4), 0, 0, 0);
        l.addView(t);
        return l;
    }

    /** On: accent, like the agent pickers' "default" tag; off: outlined and muted, like the model chip. */
    static void paintLinuxChip(Context c, LinearLayout chip, boolean on) {
        int color = on ? ACCENT_TEXT : MUTED;
        ((ImageView) chip.getChildAt(0)).setImageTintList(ColorStateList.valueOf(color));
        ((TextView) chip.getChildAt(1)).setTextColor(color);
        chip.setBackground(rounded(c, on ? ACCENT_SOFT : CARD, 14));
        chip.setSelected(on); // for TalkBack: on reads as selected
    }

    /**
     * The line under the bubble's header that says how the chat asks before its agent's actions (see Session.approvals),
     * and opens the choice: a shield, "Approvals · App by app", a chevron. Paint it with paintApprovals.
     */
    static LinearLayout approvalsLine(Context c) {
        LinearLayout l = row(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setMinimumHeight(dp(c, 44));
        l.setPaddingRelative(dp(c, 16), dp(c, 6), dp(c, 12), dp(c, 6));
        l.addView(icon(c, R.drawable.ms_shield_person, MUTED, 15));
        TextView t = single(text(c, "", 13, MUTED));
        t.setPaddingRelative(dp(c, 8), 0, dp(c, 4), 0);
        l.addView(t, weight1());
        l.addView(icon(c, R.drawable.ms_expand_more, MUTED, 16));
        return l;
    }

    /** The choice's short name: App by app, Routine allowed, Always ask. */
    static String approvalsName(Context c, String choice) {
        return c.getString("routine".equals(choice) ? R.string.chat_approvals_routine
                : "strict".equals(choice) ? R.string.chat_approvals_strict : R.string.chat_approvals_ask);
    }

    /** App by app: quiet. Any other choice stands out in the accent, so it can't be on without being seen. */
    static void paintApprovals(Context c, LinearLayout line, String choice) {
        boolean own = !choice.isEmpty();
        int color = own ? ACCENT_TEXT : MUTED;
        ((ImageView) line.getChildAt(0)).setImageTintList(ColorStateList.valueOf(color));
        TextView t = (TextView) line.getChildAt(1);
        t.setText(c.getString(R.string.chat_approvals) + " · " + approvalsName(c, choice));
        t.setTextColor(color);
        t.setTypeface(sans(c, own ? 600 : 400));
        ((ImageView) line.getChildAt(2)).setImageTintList(ColorStateList.valueOf(color));
        line.setBackgroundColor(own ? ACCENT_SOFT : 0x00000000);
    }

    /** A red note with a warning icon (what could go wrong with a setting). */
    static LinearLayout warning(Context c, String s) {
        LinearLayout w = row(c);
        w.setGravity(Gravity.TOP);
        w.setPaddingRelative(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        w.setBackground(rounded(c, ERR_SOFT, 14));
        w.addView(icon(c, R.drawable.ms_warning, ERR, 18));
        TextView t = text(c, s, 13, ERR);
        t.setPaddingRelative(dp(c, 10), 0, 0, 0);
        w.addView(t, weight1());
        return w;
    }

    /** Lays its children out in rows, left to right (right to left in RTL), wrapping when one doesn't fit: chips. */
    static final class Flow extends ViewGroup {
        private final int gap;

        Flow(Context c, int gapDp) {
            super(c);
            gap = dp(c, gapDp);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int max = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                measureChild(v, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + v.getMeasuredWidth() > max) {
                    x = 0;
                    y += rowH + gap;
                    rowH = 0;
                }
                x += v.getMeasuredWidth() + gap;
                rowH = Math.max(rowH, v.getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), y + rowH + getPaddingTop() + getPaddingBottom());
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int max = r - l - getPaddingLeft() - getPaddingRight();
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int x = 0, y = getPaddingTop(), rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                int w = v.getMeasuredWidth(), h = v.getMeasuredHeight();
                if (x > 0 && x + w > max) {
                    x = 0;
                    y += rowH + gap;
                    rowH = 0;
                }
                int left = rtl ? r - l - getPaddingRight() - x - w : getPaddingLeft() + x;
                v.layout(left, y, left + w, y + h);
                x += w + gap;
                rowH = Math.max(rowH, h);
            }
        }
    }

    /** A plain flat row with a ripple (for list rows). */
    static LinearLayout listRow(Context c) {
        LinearLayout r = row(c);
        r.setPaddingRelative(dp(c, 20), dp(c, 12), dp(c, 20), dp(c, 12));
        r.setBackgroundResource(ripple(c, false));
        r.setGravity(Gravity.TOP);
        return r;
    }

    interface Toggle {
        void onToggle(boolean on);
    }

    /** Accessibility extra that marks a view (and everything inside it) as off-limits to agents. */
    static final String PROTECTED = "app.buddy.protected";

    /**
     * Agents may never tap or type in this view, even when "Let agents tap Buddy's screens" is on (see ScreenGuard.offLimits).
     * Invisible to the user and to screen readers: it's only an extra on the accessibility node.
     */
    static <T extends View> T protect(T v) {
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.getExtras().putBoolean(PROTECTED, true);
            }
        });
        return v;
    }

    /**
     * Is another app's window over Buddy's screen where this touch is? Up to Android 11 also one anywhere on the screen; from
     * 12 on those are kept off (setHideOverlayWindows) but for a small video or call window, which may stay in its corner.
     */
    static boolean covered(MotionEvent e) {
        int over = MotionEvent.FLAG_WINDOW_IS_OBSCURED | (android.os.Build.VERSION.SDK_INT >= 31 ? 0 : MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED);
        return (e.getFlags() & over) != 0;
    }

    /** A touch on v counts only while no other app's window covers it, which the user is told. For what gives an agent a yes. */
    static <T extends View> T uncovered(T v) {
        v.setOnTouchListener((b, e) -> {
            if (!covered(e)) return false;
            b.setPressed(false);
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                android.widget.Toast.makeText(b.getContext(), R.string.screen_card_covered, android.widget.Toast.LENGTH_LONG).show();
            }
            return true;
        });
        return v;
    }

    /** A row that folds what is under it open and shut on a tap: screen readers hear which it is, and do either. */
    static <T extends View> T folds(T row, boolean open) {
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(open ? android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                        : android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, android.os.Bundle args) {
                if (action == (open ? android.view.accessibility.AccessibilityNodeInfo.ACTION_COLLAPSE
                        : android.view.accessibility.AccessibilityNodeInfo.ACTION_EXPAND)) return host.performClick();
                return super.performAccessibilityAction(host, action, args);
            }
        });
        return row;
    }

    /** Title + subtitle with a switch at the end. */
    static LinearLayout switchRow(Context c, String title, String sub, boolean on, Toggle l) {
        return new SwitchRow(c, title, sub, on, l);
    }

    /**
     * A switch row whose short line is not the whole story: an (i) before the switch opens a sheet with the full text
     * (what it costs, what it opens up). A sentence the user must know before they turn it on belongs in the short line.
     */
    static SwitchRow infoSwitchRow(Activity a, String title, String sub, String full, boolean on, Toggle l) {
        SwitchRow r = new SwitchRow(a, title, sub, on, l);
        r.addView(infoButton(a, title, full), 1);
        return r;
    }

    /** The (i) that opens a text's full version (see infoSheet); 44dp wide, for the end of a row or a heading. */
    static ImageButton infoButton(Activity a, String title, String full) {
        ImageButton i = iconButton(a, R.drawable.ms_info, a.getString(R.string.common_more_about, title), MUTED);
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        i.setPadding(dp(a, 12), dp(a, 14), dp(a, 12), dp(a, 14)); // (a 20dp glyph)
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 48));
        p.setMarginEnd(dp(a, 4));
        i.setLayoutParams(p);
        i.setOnClickListener(v -> infoSheet(a, title, full));
        return i;
    }

    /** A sheet that only explains: a title, the full text (it scrolls), Close. */
    static void infoSheet(Activity a, String title, CharSequence full) {
        LinearLayout c = column(a);
        sheetTitle(c, title, null);
        TextView t = text(a, "", 15, TEXT2);
        t.setText(full);
        t.setLineSpacing(dp(a, 3), 1f);
        t.setPaddingRelative(0, dp(a, 10), 0, dp(a, 18));
        c.addView(t, full());
        Button close = button(a, a.getString(R.string.common_close), false);
        Dialog d = footerSheet(a, c, sheetButtons(a, close), false);
        close.setOnClickListener(v -> d.dismiss());
        d.show();
    }

    /** See switchRow. Screen readers hear a switch and whether it is on. */
    static final class SwitchRow extends LinearLayout {
        private final FrameLayout track;
        private final View knob;
        private TextView line;
        private boolean on;

        private SwitchRow(Context c, String title, String sub, boolean on, Toggle l) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            setPaddingRelative(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
            setBackgroundResource(ripple(c, false));
            LinearLayout texts = column(c);
            texts.addView(title(c, title, 15));
            if (sub != null && !sub.isEmpty()) {
                line = text(c, sub, 13, MUTED);
                line.setPaddingRelative(0, dp(c, 2), dp(c, 12), 0);
                texts.addView(line);
            }
            addView(texts, weight1());
            track = new FrameLayout(c);
            knob = new View(c);
            track.addView(knob);
            addView(track, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 28)));
            set(on);
            setOnClickListener(v -> {
                set(!this.on);
                l.onToggle(this.on);
            });
        }

        /** Shows it on or off without telling the listener (a change that was called off, or came from elsewhere). */
        void set(boolean on) {
            this.on = on;
            Context c = getContext();
            track.setBackground(rounded(c, on ? ACCENT : CARD2, 14));
            knob.setBackground(oval(on ? ON_ACCENT : MUTED));
            FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(dp(c, 20), dp(c, 20),
                    Gravity.CENTER_VERTICAL | (on ? Gravity.END : Gravity.START));
            kp.leftMargin = kp.rightMargin = dp(c, 4);
            knob.setLayoutParams(kp);
        }

        /** Another short line under the title of a row that has one (how it stands has changed). */
        void line(int text) {
            line.setText(text);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info); // (a delegate's too, as protect's)
            info.setClassName("android.widget.Switch");
            info.setCheckable(true);
            info.setChecked(on);
        }
    }

    /** A row that opens something (see ListRow): title, short line, value, chevron; line and value may be null. */
    static ListRow linkRow(Context c, String title, String sub, String value, View.OnClickListener open) {
        return new ListRow(c, title, sub, value, open);
    }

    /** Puts an icon or a tile before a link or switch row's text: a 22dp icon starts the text 50dp in, a 40dp tile 68. */
    static <T extends LinearLayout> T lead(T row, View v) {
        ViewGroup.LayoutParams was = v.getLayoutParams();
        LinearLayout.LayoutParams p = was == null ? wrap() : new LinearLayout.LayoutParams(was.width, was.height);
        p.setMarginEnd(dp(row.getContext(), 12));
        row.addView(v, 0, p);
        return row;
    }

    /** A 36×36 tile with an icon in a colour of its own, on that colour's soft shade: what a row is about, at a glance. */
    static View tintTile(Context c, int res, int color) {
        FrameLayout ic = new FrameLayout(c);
        ic.setBackground(rounded(c, Theme.withAlpha(color, 0x29), 11));
        ic.addView(icon(c, res, color, 20), new FrameLayout.LayoutParams(dp(c, 20), dp(c, 20), Gravity.CENTER));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36));
        p.setMarginEnd(dp(c, 12));
        ic.setLayoutParams(p);
        return ic;
    }

    /** A group of rows inside a sheet (the sheet is CARD: the group is a shade apart), under a small label. */
    static LinearLayout sheetGroup(Context c, LinearLayout into, String label) {
        TextView t = text(c, label, 12, MUTED);
        t.setTypeface(sans(c, 600));
        t.setPaddingRelative(dp(c, 4), dp(c, 16), dp(c, 4), dp(c, 8));
        into.addView(t, full());
        LinearLayout g = column(c);
        g.setBackground(rounded(c, BG, 18)); // (BG, not CARD2: a switch that is off is CARD2)
        g.setClipToOutline(true);
        into.addView(g, full());
        return g;
    }

    /** The same with thin lines between its rows (see rowGroup). label: null for none. */
    static LinearLayout sheetGroup(Context c, LinearLayout into, String label, int textStartDp) {
        LinearLayout.LayoutParams p = full();
        if (label == null) {
            p.topMargin = dp(c, 14);
        } else {
            TextView t = text(c, label, 12, MUTED);
            t.setTypeface(sans(c, 600));
            t.setPaddingRelative(dp(c, 4), dp(c, 16), dp(c, 4), dp(c, 8));
            t.setAccessibilityHeading(true);
            into.addView(t, full());
        }
        LinearLayout g = rowGroup(c, BG, textStartDp);
        into.addView(g, p);
        return g;
    }

    /** A sheet's title, and the line under it (null: none). */
    static void sheetTitle(LinearLayout into, String title, String sub) {
        Context c = into.getContext();
        TextView t = title(c, title, 19);
        t.setAccessibilityHeading(true);
        into.addView(t, full());
        if (sub == null || sub.isEmpty()) return;
        TextView s = text(c, sub, 14, TEXT2);
        s.setPaddingRelative(0, dp(c, 6), 0, 0);
        into.addView(s, full());
    }

    /** A small one-line segmented control (fits next to an app name): 44dp to touch, though what shows of it is lower. */
    static LinearLayout compact(android.content.Context c, String[][] options, String selected, Pick l) {
        LinearLayout box = row(c);
        box.setBackground(new android.graphics.drawable.InsetDrawable(rounded(c, BG, 10), 0, dp(c, 6), 0, dp(c, 6))); // (it stands on a CARD)
        box.setPaddingRelative(dp(c, 2), 0, dp(c, 2), 0); // (after the background, which brings a padding of its own)
        for (String[] o : options) {
            boolean on = o[0].equals(selected);
            TextView t = text(c, o[1], 12, on ? TEXT : MUTED);
            t.setSingleLine(true);
            t.setTypeface(sans(c, on ? 600 : 500));
            t.setGravity(Gravity.CENTER);
            if (on) t.setBackground(new android.graphics.drawable.InsetDrawable(rounded(c, CARD2, 8), 0, dp(c, 8), 0, dp(c, 8)));
            else t.setBackgroundResource(ripple(c, false));
            t.setPaddingRelative(dp(c, 9), 0, dp(c, 9), 0);
            t.setMinHeight(dp(c, 44));
            t.setMinWidth(dp(c, 44));
            t.setSelected(on);
            t.setOnClickListener(v -> {
                if (!on) l.onPick(o[0]);
            });
            box.addView(t);
        }
        return box;
    }

    interface Pick {
        void onPick(String value);
    }

    /** Segmented control: options are {value, label}. */
    static LinearLayout segmented(Context c, String[][] options, String selected, boolean monoLabels, Pick l) {
        return segmented(c, options, selected, monoLabels, l, null, null);
    }

    /**
     * Like {@link #segmented(Context, String[][], String, boolean, Pick)}, but the options in {@code disabled} are
     * dimmed and can't be picked: tapping one calls {@code whyNot} (e.g. to say what to set up first).
     */
    static LinearLayout segmented(Context c, String[][] options, String selected, boolean monoLabels, Pick l,
                                  java.util.Set<String> disabled, Pick whyNot) {
        LinearLayout box = row(c);
        box.setPaddingRelative(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        box.setBackground(rounded(c, BG, 14));
        for (String[] o : options) {
            boolean on = o[0].equals(selected);
            TextView t = text(c, o[1], 14, on ? TEXT : MUTED);
            t.setTypeface(monoLabels ? mono(c, on ? 600 : 400) : sans(c, on ? 600 : 500));
            t.setGravity(Gravity.CENTER);
            int side = dp(c, options.length > 4 ? 4 : 10);
            t.setPaddingRelative(side, dp(c, 8), side, dp(c, 8));
            // one line; a label too long for its segment (often a translation) shrinks instead of wrapping
            t.setMaxLines(1);
            t.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            if (on) t.setBackground(rounded(c, CARD2, 11));
            else t.setBackgroundResource(ripple(c, false));
            boolean off = !on && disabled != null && disabled.contains(o[0]);
            if (off) t.setAlpha(0.38f);
            t.setOnClickListener(v -> {
                if (off) {
                    if (whyNot != null) whyNot.onPick(o[0]);
                } else if (!on) l.onPick(o[0]);
            });
            box.addView(t, weight1());
        }
        return box;
    }

    /** The same choice with less room beside each label, for four longer ones on a narrow phone. */
    static LinearLayout snug(LinearLayout segmented) {
        for (int i = 0; i < segmented.getChildCount(); i++) {
            View t = segmented.getChildAt(i);
            t.setPaddingRelative(dp(t.getContext(), 4), t.getPaddingTop(), dp(t.getContext(), 4), t.getPaddingBottom());
        }
        return segmented;
    }

    /**
     * Tabs across the top of a screen: an icon over its label, and a line under the one that's open. options are
     * {value, label, icon (R.drawable)}. Five fit a narrow phone: a label stays on one line and shrinks before it
     * would wrap. A screen reader hears the label, the tab's place and whether it's the open one.
     */
    static LinearLayout tabs(Context c, Object[][] options, String selected, Pick l) {
        LinearLayout bar = row(c);
        for (int i = 0; i < options.length; i++) {
            Object[] o = options[i];
            String label = (String) o[1];
            boolean on = o[0].equals(selected);
            LinearLayout t = column(c);
            t.setGravity(Gravity.CENTER_HORIZONTAL);
            t.setPaddingRelative(dp(c, 2), dp(c, 8), dp(c, 2), 0);
            t.setBackgroundResource(ripple(c, false));
            t.addView(icon(c, (Integer) o[2], on ? ACCENT_TEXT : MUTED, 22));
            TextView name = text(c, label, 12, on ? TEXT : MUTED);
            name.setTypeface(sans(c, on ? 600 : 500));
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(1);
            // (a height of its own: the shrinking needs both sides fixed)
            name.setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, TypedValue.COMPLEX_UNIT_SP);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 20));
            np.topMargin = dp(c, 2);
            t.addView(name, np);
            View line = new View(c);
            line.setBackground(corners(c, on ? ACCENT : 0x00000000, 2, 2, 0, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 3));
            lp.topMargin = dp(c, 5);
            lp.setMarginStart(dp(c, 8));
            lp.setMarginEnd(dp(c, 8));
            t.addView(line, lp);
            t.setContentDescription(c.getString(R.string.ui_tab, label, i + 1, options.length));
            t.setSelected(on);
            t.setOnClickListener(v -> {
                if (!on) l.onPick((String) o[0]);
            });
            bar.addView(t, weight1());
        }
        return bar;
    }

    /** A fact with a small icon before it (what a connection gives, costs, keeps): the text wraps beside the icon. */
    static LinearLayout fact(Context c, int icon, String s) {
        LinearLayout r = row(c);
        r.setGravity(Gravity.TOP);
        ImageView i = icon(c, icon, MUTED, 18);
        ((LinearLayout.LayoutParams) i.getLayoutParams()).topMargin = dp(c, 1); // level with the first line of text
        r.addView(i);
        TextView t = text(c, s, 14, TEXT2);
        t.setPaddingRelative(dp(c, 10), 0, 0, 0);
        r.addView(t, weight1());
        return r;
    }

    /** A 40×40 tile with an icon, for something that isn't an agent (see agentTile). */
    static View iconTile(Context c, int res) {
        FrameLayout ic = new FrameLayout(c);
        ic.setBackground(rounded(c, CARD2, 11));
        ic.addView(icon(c, res, TEXT, 20), new FrameLayout.LayoutParams(dp(c, 20), dp(c, 20), Gravity.CENTER));
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40)));
        return ic;
    }

    /** A radio button's look (for lists of choices in sheets). */
    static View radio(Context c, boolean on) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(outlined(c, 0x00000000, 11, on ? ACCENT : MUTED, 2));
        if (on) {
            View in = new View(c);
            in.setBackground(oval(ACCENT));
            f.addView(in, new FrameLayout.LayoutParams(dp(c, 10), dp(c, 10), Gravity.CENTER));
        }
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));
        return f;
    }

    /**
     * Settings → Chats on Default (issue #20): for each agent that's signed in, what a chat uses while its model is
     * "Default": the agent's own default, one of its models, or a service's.
     */
    static void defaultsSheet(Activity a) {
        LinearLayout c = column(a);
        c.addView(title(a, a.getString(R.string.api_keys_defaults), 18));
        TextView info = text(a, a.getString(R.string.api_keys_defaults_info), 13, MUTED);
        info.setPaddingRelative(0, dp(a, 4), 0, dp(a, 8));
        c.addView(info);
        final Dialog[] d = new Dialog[1];
        for (Account acc : Account.ALL) {
            final String agent = acc.agent;
            if (!SetupState.signedIn(a, agent)) continue;
            LinearLayout r = row(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(0, dp(a, 8), 0, dp(a, 8));
            r.setBackgroundResource(ripple(a, false));
            r.addView(agentTile(a, agent));
            LinearLayout t = column(a);
            t.setPaddingRelative(dp(a, 12), 0, dp(a, 8), 0);
            t.addView(title(a, Account.nameOf(agent), 15));
            String now = Models.agentDefault(agent);
            t.addView(single(monoText(a, now.isEmpty() ? a.getString(R.string.api_keys_own_default) : Models.label(agent, now), 12, MUTED)));
            r.addView(t, weight1());
            r.addView(icon(a, R.drawable.ms_chevron_right, MUTED, 22));
            r.setOnClickListener(v -> {
                d[0].dismiss();
                pickDefault(a, agent, () -> defaultsSheet(a));
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(a, c);
        d[0].show();
    }

    /** The model sheet, for an agent's default: "" is the agent's own default. after: once one is picked. */
    static void pickDefault(Activity a, String agent, Runnable after) {
        modelSheet(a, agent, Models.agentDefault(agent), Models.defaultHint(agent), pick -> {
            Prefs.setAgentDefault(a, agent, pick);
            ChatHub.get(a).changed();
            if (after != null) after.run();
        });
    }

    /**
     * Pick a model for an agent: its list ("" first, described by defaultHint) or any model name typed in. The pick goes
     * to l; nothing happens if the sheet is closed.
     */
    /** Lists longer than this get a search field (an API service like OpenRouter lists hundreds of models, issue #58). */
    static final int SEARCH_FROM = 10;

    /**
     * A search field over a list: each entry is {row, what it's found by (lower case), its heading or null}. Rows that
     * don't contain what's typed hide, and a heading hides with the last of its rows. Entries may be added after.
     */
    static android.widget.EditText searchBox(Context c, String hint, java.util.function.Consumer<String> onQuery) {
        final android.widget.EditText et = new android.widget.EditText(c);
        Ui.caret(et);
        et.setHint(hint);
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setSingleLine(true);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        et.setPaddingRelative(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        et.setBackground(outlined(c, BG, 12, OUTLINE, 1));
        et.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int n) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                onQuery.accept(s.toString().trim().toLowerCase(java.util.Locale.ROOT));
            }
        });
        return et;
    }

    /**
     * A picker's rows, made only when they are to be seen: a service can list thousands of models, and a view for each
     * froze the screen. The first hundred show (and the picked one); the search box finds the others.
     */
    static final class Rows {
        private static final int MAX = 100;
        private final Context c;
        private final LinearLayout into;
        private final List<Object[]> rows = new java.util.ArrayList<>(); // {key, picked, maker, its box, its heading, the view}
        private final TextView more;
        private LinearLayout box;
        private View heading;
        private boolean grouped, searched;

        /** size: how many rows may come (a search box goes on top from SEARCH_FROM on), top: its margin above, in dp. */
        Rows(Context c, LinearLayout into, int size, int top) {
            this.c = c;
            this.into = into;
            if (size > SEARCH_FROM) {
                android.widget.EditText et = searchBox(c, c.getString(R.string.chat_model_search), this::show);
                LinearLayout.LayoutParams p = full();
                p.topMargin = dp(c, top);
                into.addView(et, p);
                searched = true;
            }
            more = text(c, "", 13, MUTED);
            more.setPaddingRelative(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 10));
        }

        /** Each service's rows (and the agent's own) in a group of their own, with lines between them. For a sheet. */
        Rows grouped() {
            grouped = true;
            return this;
        }

        void head(View h) {
            into.addView(h);
            heading = h;
            box = null;
        }

        void add(String key, boolean picked, java.util.function.Supplier<View> make) {
            if (box == null) {
                box = grouped ? rowGroup(c, BG, 50) : column(c);
                LinearLayout.LayoutParams p = full();
                if (grouped && searched && heading == null) p.topMargin = dp(c, 10); // (off the search box)
                into.addView(box, p);
            }
            rows.add(new Object[]{key, picked, make, box, heading, null});
        }

        void done() {
            into.addView(more, full());
            show("");
        }

        @SuppressWarnings("unchecked")
        private void show(String q) {
            Map<View, Boolean> heads = new HashMap<>();
            Map<View, Integer> made = new HashMap<>(); // (how many rows a box has before this one)
            int n = 0, left = 0;
            for (Object[] r : rows) {
                boolean hit = q.isEmpty() || ((String) r[0]).contains(q), show = hit && (n < MAX || (Boolean) r[1]);
                if (show) n++;
                else if (hit) left++;
                LinearLayout b = (LinearLayout) r[3];
                int at = made.getOrDefault(b, 0);
                if (show && r[5] == null) {
                    r[5] = ((java.util.function.Supplier<View>) r[2]).get();
                    b.addView((View) r[5], at, full());
                }
                if (r[5] != null) {
                    ((View) r[5]).setVisibility(show ? View.VISIBLE : View.GONE);
                    made.put(b, at + 1);
                }
                if (r[4] != null) heads.merge((View) r[4], show, Boolean::logicalOr);
            }
            for (Map.Entry<View, Boolean> h : heads.entrySet()) h.getKey().setVisibility(h.getValue() ? View.VISIBLE : View.GONE);
            more.setText(c.getString(R.string.models_more, java.text.NumberFormat.getIntegerInstance().format(left)));
            more.setVisibility(left > 0 ? View.VISIBLE : View.GONE);
        }
    }

    /** What a model row is found by: its name and its id. */
    static String modelKey(String[] o) {
        return (o[1] + " " + o[0]).toLowerCase(java.util.Locale.ROOT);
    }

    static void modelSheet(Activity a, String backend, String current, String defaultHint, Pick l) {
        modelSheet(a, backend, current, defaultHint, true, l);
    }

    /** services: also the models of the services saved in Buddy (not for runs outside a chat, like the reviewer's). */
    static void modelSheet(Activity a, String backend, String current, String defaultHint, boolean services, Pick l) {
        modelSheet(a, a.getString(R.string.chat_model_title, Account.nameOf(backend)), null, backend, current, defaultHint, services, false, l);
    }

    /** The same for what only the user may choose: off-limits to agents, even when they may tap Buddy's screens. */
    static void ownModelSheet(Activity a, String backend, String current, String defaultHint, Pick l) {
        modelSheet(a, a.getString(R.string.chat_model_title, Account.nameOf(backend)), null, backend, current, defaultHint, true, true, l);
    }

    /** The same for the safety checks' model: a title of its own, as the chats keep theirs. */
    static void reviewerModelSheet(Activity a, String backend, String current, Pick l) {
        modelSheet(a, a.getString(R.string.agents_small_title), a.getString(R.string.agents_small_sub), backend, current,
                a.getString("claude".equals(backend) ? R.string.reviewer_default_claude : R.string.reviewer_default_codex), false, false, l);
    }

    private static void modelSheet(Activity a, String title, String sub, String backend, String current, String defaultHint,
                                   boolean services, boolean own, Pick l) {
        final Dialog[] d = new Dialog[1];
        Models.refresh(a, () -> { // a service's list changed meanwhile: the sheet again, with it
            if (d[0] == null || !d[0].isShowing() || a.isFinishing()) return;
            d[0].dismiss();
            modelSheet(a, title, sub, backend, current, defaultHint, services, own, l);
        });
        LinearLayout c = column(a);
        sheetTitle(c, title, sub);
        c.addView(new View(a), new LinearLayout.LayoutParams(1, dp(a, 8)));
        boolean known = false;
        java.util.List<String[]> options = Models.options(backend, services, current);
        Rows rows = new Rows(a, c, options.size(), 0);
        for (final String[] o : options) {
            if (o[0] == null) { // a service's models
                TextView sl = sectionLabel(a, o[1]);
                sl.setPaddingRelative(0, dp(a, 14), 0, dp(a, 2));
                rows.head(sl);
                continue;
            }
            boolean on = o[0].equals(current);
            known |= on;
            rows.add(modelKey(o), on, () -> {
            LinearLayout r = row(a);
            r.setPaddingRelative(dp(a, 4), dp(a, 10), dp(a, 4), dp(a, 10));
            r.setBackgroundResource(ripple(a, false));
            r.addView(radio(a, on));
            LinearLayout t = column(a);
            t.setPaddingRelative(dp(a, 14), 0, 0, 0);
            t.addView(title(a, o[1], 15));
            t.addView(single(monoText(a, Models.detail(backend, o[0], defaultHint), 12, MUTED)));
            r.addView(t, weight1());
            r.setOnClickListener(v -> {
                d[0].dismiss();
                l.onPick(o[0]);
            });
            return r;
            });
        }
        rows.done();
        LinearLayout other = row(a);
        other.setPaddingRelative(0, dp(a, 10), 0, 0);
        final android.widget.EditText et = new android.widget.EditText(a);
        Ui.caret(et);
        et.setHint(a.getString(R.string.chat_model_other_hint, Models.example(backend)));
        et.setHintTextColor(MUTED);
        et.setTextColor(TEXT);
        et.setTextSize(14);
        et.setTypeface(mono(a, 400));
        et.setSingleLine(true);
        if (!known) et.setText(current);
        et.setPaddingRelative(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));
        et.setBackground(outlined(a, BG, 12, OUTLINE, 1));
        other.addView(et, weight1());
        Button use = button(a, a.getString(R.string.chat_model_use), true);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(a, 44));
        up.setMarginStart(dp(a, 8));
        other.addView(use, up);
        use.setOnClickListener(v -> {
            d[0].dismiss();
            l.onPick(et.getText().toString().trim());
        });
        c.addView(other, full());
        d[0] = bottomSheet(a, own ? protect(c) : c);
        d[0].show();
    }

    /** Terminal-style block with an accent "$ " prompt. */
    static TextView codeBlock(Context c, String cmd) {
        TextView t = monoText(c, "", 12, CODE_TEXT);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("$ " + cmd);
        sb.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), 0, 2, 0);
        t.setText(sb);
        t.setLineSpacing(0, 1.4f);
        t.setPaddingRelative(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        t.setBackground(rounded(c, CODE, 12));
        return t;
    }

    /**
     * A plan's or a key's bar, filled by what is LEFT while its colour goes by what is used (UsageGauge.color): nothing
     * left is an empty bar on a red ground. used: percent. Its words ("38% left") say the same, so it is silent itself.
     */
    static View leftBar(Context c, int used, int heightDp) {
        int u = Math.max(0, Math.min(100, used)), r = heightDp / 2 + 1;
        LinearLayout track = row(c);
        track.setBackground(rounded(c, u >= 100 ? Theme.withAlpha(ERR, 0x66) : CARD2, r));
        View fill = new View(c);
        fill.setBackground(rounded(c, UsageGauge.color(u), r));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(c, heightDp), 100 - u));
        track.addView(new View(c), new LinearLayout.LayoutParams(0, dp(c, heightDp), u));
        track.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        track.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, heightDp)));
        return track;
    }

    /**
     * Make web links and email addresses in t tappable, opened with a new task (for the bubble, which isn't an
     * activity). Then runs before each one opens (e.g. to fold the panel).
     */
    static void linkifyForService(TextView t, Runnable then) {
        android.text.SpannableString s = new android.text.SpannableString(t.getText());
        boolean found = android.text.util.Linkify.addLinks(s, android.text.util.Linkify.WEB_URLS | android.text.util.Linkify.EMAIL_ADDRESSES);
        dropFileLinks(s);
        for (android.text.style.URLSpan u : s.getSpans(0, s.length(), android.text.style.URLSpan.class)) {
            int a = s.getSpanStart(u), b = s.getSpanEnd(u);
            s.removeSpan(u);
            s.setSpan(new LinkSpan(u.getURL(), then), a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        // markdown links (see markdown) are LinkSpans already
        if (!found && s.getSpans(0, s.length(), LinkSpan.class).length == 0) return;
        t.setText(s);
        t.setLinkTextColor(ACCENT_TEXT);
        t.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    }

    /**
     * A markdown link, [text](https://…); one level of parentheses in the address too (Wikipedia's have them). Or to a
     * file in Buddy's Linux, [answers](/root/.buddy/work/…/answers.md): its text, which opens Files where it is.
     * Antigravity writes those as file:///root/…, and Codex as sandbox:/mnt/data/… (ChatGPT's habit, a real folder in
     * Buddy's Linux too): the same (before, the whole link showed as typed).
     */
    private static final java.util.regex.Pattern MD_LINK = java.util.regex.Pattern.compile(
            "\\[([^\\[\\]\\n]+)\\]\\((https?://[^\\s()]*(?:\\([^\\s()]*\\)[^\\s()]*)*|(?:file://|sandbox:)?~?/[^\\s()]+)\\)");

    /**
     * Endings of file names that are also internet domains (answers.md, setup.py, run.sh, a.zip): Android's link
     * finder takes a file's name for a web address. Such a "link" without http:// or www. in front isn't one.
     */
    private static final java.util.Set<String> FILE_ENDINGS = new java.util.HashSet<>(java.util.Arrays.asList(
            "md", "py", "sh", "rs", "zip", "mov", // (not .pl or .so: sites, allegro.pl, notion.so) "js", "ts", "kt", "kts", "java", "json", "txt", "csv",
            "pdf", "apk", "log", "xml", "yml", "yaml", "toml", "ini", "conf", "lock", "sql", "db", "gz", "tar", "png",
            "jpg", "jpeg", "gif", "webp", "mp3", "mp4", "c", "h", "cpp", "go", "rb", "gradle", "env", "cfg", "dart"));

    /** The web links Android found in s that are files' names (see FILE_ENDINGS), taken out again. */
    static void dropFileLinks(android.text.Spannable s) {
        for (android.text.style.URLSpan u : s.getSpans(0, s.length(), android.text.style.URLSpan.class)) {
            int a = s.getSpanStart(u), b = s.getSpanEnd(u);
            if (a < 0 || b <= a) continue;
            if (s.getSpans(a, b, MathRender.Mark.class).length > 0) { // (part of a formula's source: not a link)
                s.removeSpan(u);
                continue;
            }
            String t = s.subSequence(a, b).toString().toLowerCase(java.util.Locale.ROOT);
            if (t.contains("://") || t.startsWith("www.") || t.contains("@")) continue;
            String host = t.split("[/?#]", 2)[0];
            String end = host.substring(host.lastIndexOf('.') + 1);
            // (in a path, or a file's name alone: answers.md, /root/…/setup.py; with a path after it, as docs.rs/tokio,
            // it is a site)
            if ((FILE_ENDINGS.contains(end) && host.equals(t)) || (a > 0 && s.charAt(a - 1) == '/')) s.removeSpan(u);
        }
    }

    /**
     * What Buddy downloads, with F-Droid's notice in its build: downloaded programs (Buddy's Linux, the agents, the
     * browser) come from their makers, not from F-Droid, and F-Droid asks that users know this before they agree. Buddy
     * Code says the same of Google Play (its own text under the same name: app/src/play/res).
     */
    static String downloadNote(Context c, String s) {
        return Flavor.FDROID || Edition.PLAY ? s + "\n" + c.getString(R.string.fdroid_download_note) : s;
    }

    /**
     * The same in plain text, for one-line previews (the bubble's pill, chat lists, notifications, search): [text](url)
     * becomes text, **bold** bold, and so on; a formula shows as readable text (MathText.readable: $e^{i\pi}$ as
     * e^(iπ)), as nothing draws it there.
     */
    static String linkText(String text) {
        return markdown(text, null, PLAIN).toString();
    }

    /** Plain text as linkText, with formulas as written (their LaTeX, delimiters too): what a copy gives. */
    static String copyText(String text) {
        return markdown(text, null, PLAIN_TEX).toString();
    }

    /** markdown's ways: formatted (formulas drawn), plain with formulas as text, plain with formulas as written. */
    private static final int FORMATTED = 0, PLAIN = 1, PLAIN_TEX = 2;

    private static final java.util.regex.Pattern MD_INLINE = java.util.regex.Pattern.compile(
            "`([^`\\n]+)`" // 1: code
                    + "|!\\[([^\\[\\]\\n]*)\\]\\(([^\\s()]+)\\)" // 2, 3: an image (shown under the reply, see ChatHub.pictures)
                    + "|" + MD_LINK.pattern() // 4, 5: a link
                    + "|\\*\\*(?!\\s)(.+?)\\*\\*|__(?!\\s)(.+?)__" // 6, 7: bold
                    + "|~~(.+?)~~" // 8: struck through
                    + "|(?<![\\w*])\\*(?![\\s*])(.+?)(?<!\\s)\\*(?![\\w*])" // 9: italic; not a * b * c
                    + "|(?<![\\w_])_(?![\\s_])(.+?)(?<!\\s)_(?![\\w_])" // 10: italic; not snake_case
                    + "|" + MathText.INLINE); // 11, 12, 13: a formula, \(…\), $$…$$ or $…$ (see MathText)
    private static final java.util.regex.Pattern MD_HEADING = java.util.regex.Pattern.compile("#{1,6}\\s+(.*?)\\s*#*\\s*"),
            MD_BULLET = java.util.regex.Pattern.compile("(\\s*)[-*+]\\s+(.*)"),
            MD_NUMBER = java.util.regex.Pattern.compile("(\\s*)(\\d{1,3}[.)])\\s+(.*)"),
            MD_RULE = java.util.regex.Pattern.compile("\\s*([-*_])(\\s*\\1){2,}\\s*"),
            MD_TABLE_LINE = java.util.regex.Pattern.compile("\\s*\\|?\\s*:?-+:?\\s*(\\|\\s*:?-+:?\\s*)*\\|?\\s*");

    /**
     * An agent's reply in Markdown, as formatted text: headings, bold, italic, struck through, `code` and code blocks,
     * lists, quotes, rules, tables (monospaced) and links, [text](url): the text, opening the address when tapped
     * (bare addresses are left to Linkify). Then runs before a link opens (e.g. to fold the panel).
     */
    static CharSequence markdown(String text, Runnable then) {
        return markdown(text, then, FORMATTED);
    }

    private static CharSequence markdown(String text, Runnable then, int plain) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        String[] lines = text.split("\n", -1);
        int code = -1; // where the open code block started
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            int start = out.length();
            java.util.regex.Matcher m;
            String[] block;
            String tex;
            if (l.trim().startsWith("```")) {
                if (code < 0) {
                    code = start;
                    continue;
                }
                if (out.length() > code && out.charAt(out.length() - 1) == '\n') out.delete(out.length() - 1, out.length());
                monospace(out, code, out.length());
                code = -1;
            } else if (code >= 0) {
                out.append(l);
            } else if (plain == FORMATTED && (block = MathText.block(lines, i)) != null
                    && (tex = MathText.forEngine(block[1])) != null) {
                // a formula on lines of its own, where it can't have a strip (Ui.mathBlock): in the text, made to fit
                out.append(block[2]);
                math(out, start, block[1], tex, true, false);
                i = Integer.parseInt(block[0]);
            } else if (plain == PLAIN && (block = MathText.block(lines, i)) != null
                    && MathText.forEngine(block[1]) != null) {
                // (one the chat draws, on one line; one it shows as written stays so here too)
                out.append(MathText.readable(block[1]));
                i = Integer.parseInt(block[0]);
            } else if ((m = MD_HEADING.matcher(l)).matches()) {
                inline(out, m.group(1), then, plain);
                int level = l.indexOf(' ');
                set(out, new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start);
                set(out, new android.text.style.RelativeSizeSpan(level == 1 ? 1.25f : level == 2 ? 1.15f : 1.05f), start);
            } else if (MD_RULE.matcher(l).matches()) {
                out.append("――――――");
                set(out, new android.text.style.ForegroundColorSpan(MUTED), start);
            } else if ((m = MD_BULLET.matcher(l)).matches()) {
                indent(out, m.group(1));
                out.append("•  ");
                inline(out, m.group(2), then, plain);
            } else if ((m = MD_NUMBER.matcher(l)).matches()) {
                indent(out, m.group(1));
                out.append(m.group(2)).append(' ');
                inline(out, m.group(3), then, plain);
            } else if (l.startsWith(">")) {
                inline(out, l.replaceFirst(">\\s?", ""), then, plain);
                set(out, new android.text.style.QuoteSpan(MUTED), start);
            } else if (tableLine(l)) {
                int j = i;
                while (j + 1 < lines.length && tableLine(lines[j + 1])) j++;
                table(out, lines, i, j, then, plain);
                i = j;
            } else {
                inline(out, l, then, plain);
            }
            if (i < lines.length - 1) out.append('\n');
        }
        if (code >= 0) monospace(out, code, out.length()); // never closed
        return out;
    }

    /**
     * A reply split at its tables, quotes and formulas, in order: {"text", Markdown}, {"table", its lines}, {"quote",
     * its text without the "> "} and {"math", its lines as written, the tex} (a formula on lines of its own, see
     * MathText.block; shown by mathBlock). A table is a heading line, a |---|---| line under it, and rows; lines inside
     * a fenced code block are never one.
     */
    static java.util.List<String[]> tableParts(String text) {
        java.util.List<String[]> parts = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        String[] lines = text.split("\n", -1);
        boolean code = false;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (l.trim().startsWith("```")) code = !code;
            String[] block = code ? null : MathText.block(lines, i);
            if (block != null && MathText.forEngine(block[1]) != null) {
                textPart(parts, cur);
                parts.add(new String[]{"math", block[2], block[1]});
                i = Integer.parseInt(block[0]);
                continue;
            }
            if (!code && tableLine(l) && i + 1 < lines.length && tableLine(lines[i + 1])
                    && MD_TABLE_LINE.matcher(lines[i + 1]).matches()) {
                int j = i + 1;
                while (j + 1 < lines.length && tableLine(lines[j + 1])) j++;
                textPart(parts, cur);
                StringBuilder t = new StringBuilder();
                for (int k = i; k <= j; k++) t.append(k > i ? "\n" : "").append(lines[k].trim());
                parts.add(new String[]{"table", t.toString()});
                i = j;
                continue;
            }
            // a quote ("> " lines): a box of its own with a copy button, as it is often a reply to paste somewhere
            // (indented too, as the web view's; a quote with nothing in it stays as it was written)
            if (!code && l.trim().startsWith(">") && !l.trim().replaceFirst("^>+", "").trim().isEmpty()) {
                textPart(parts, cur);
                StringBuilder q = new StringBuilder();
                for (; i < lines.length && lines[i].trim().startsWith(">"); i++)
                    q.append(q.length() > 0 ? "\n" : "").append(lines[i].trim().replaceFirst("^>\\s?", ""));
                i--;
                parts.add(new String[]{"quote", q.toString().replaceAll("\\s+$", "")});
                continue;
            }
            cur.append(l).append('\n');
        }
        textPart(parts, cur);
        if (parts.isEmpty()) parts.add(new String[]{"text", text});
        return parts;
    }

    /**
     * A quote of a reply (a "quote" part of tableParts) in a box, its text as shown and a copy button at its corner
     * that copies the quote alone, as plain text.
     */
    static View quoteBox(Context c, View body, String quote, Runnable copied) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = rounded(c, CARD, 12);
        bg.setStroke(dp(c, 1), OUTLINE);
        box.setBackground(bg);
        box.setPaddingRelative(dp(c, 14), dp(c, 10), dp(c, 4), dp(c, 10));
        box.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        android.widget.ImageButton copy = new android.widget.ImageButton(c);
        copy.setImageResource(R.drawable.ms_content_copy);
        copy.setImageTintList(android.content.res.ColorStateList.valueOf(MUTED));
        copy.setContentDescription(c.getString(R.string.chat_copy_quote));
        copy.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        copy.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        copy.setBackgroundResource(ripple(c, true));
        copy.setOnClickListener(v -> {
            c.getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Buddy", copyText(quote)));
            if (copied != null) copied.run();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44));
        cp.topMargin = -dp(c, 10); // (the icon in line with the first words)
        box.addView(copy, cp);
        return box;
    }

    /**
     * The row under a reply, tagged "acts" (hidden while its run works, and on words that fold: see Turns). A small
     * icon copies all of it, as the agent wrote it: a selection can't reach past a table, and nothing else copies a
     * whole reply. Then read it aloud, and quote it into the message box or fork the chat from here when given (null:
     * not shown). copied: after the copy, to say so.
     */
    static LinearLayout replyActions(Context c, String text, Runnable copied, Runnable quote, Runnable fork) {
        LinearLayout acts = row(c);
        acts.setTag("acts");
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44));
        cp.setMarginStart(-dp(c, 14)); // the icon itself in line with the text
        acts.addView(replyAction(c, R.drawable.ms_content_copy, R.string.chat_copy_whole_reply, x -> {
            c.getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Buddy", text));
            copied.run();
        }), cp);
        // read this reply aloud (issue #124), in the voice set in Settings; a tap while it is read stops it
        acts.addView(replyAction(c, R.drawable.ms_volume_up, R.string.chat_read_reply, x -> Voice.toggle(c, text)),
                new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        // (issue #44: the reply's own text may be selectable, so these are buttons rather than a long press)
        if (quote != null) {
            acts.addView(replyAction(c, R.drawable.ms_format_quote, R.string.chat_quote, x -> quote.run()),
                    new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        }
        if (fork != null) {
            acts.addView(replyAction(c, R.drawable.ms_call_split, R.string.chat_fork, x -> fork.run()),
                    new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        }
        return acts;
    }

    private static ImageButton replyAction(Context c, int icon, int label, View.OnClickListener onClick) {
        ImageButton b = new ImageButton(c);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(MUTED));
        b.setContentDescription(c.getString(label));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14)); // a 16dp icon in a 44dp target
        b.setBackgroundResource(ripple(c, true));
        b.setOnClickListener(onClick);
        return b;
    }

    /**
     * A message box's quote: the message quoted waits above the text, in a box of its own with an X, until sent or
     * taken away. view: that box (gone while there's none), for the screen to put over its text field.
     */
    static final class Quoting {
        final LinearLayout view;
        private final TextView line;
        private String quote;

        Quoting(Context c) {
            view = row(c);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setVisibility(View.GONE);
            line = quoteLine(c, view, "", CARD2);
            ImageButton unquote = iconButton(c, R.drawable.ms_close, c.getString(R.string.chat_quote_remove), MUTED);
            unquote.setOnClickListener(x -> set(null));
            view.addView(unquote, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        }

        /** The message quoted into the box (null: none). */
        void set(String q) {
            quote = q;
            line.setText(q == null ? "" : q);
            view.setVisibility(q == null ? View.GONE : View.VISIBLE);
        }

        /** The message quoted (null: none). */
        String get() {
            return quote;
        }

        /** What's typed as it is sent: under the quote, if there is one (see quoted). */
        String around(String typed) {
            return quoted(quote, typed);
        }
    }

    /**
     * The user's message in its bubble; one that starts with a quote shows it in a box at the top. maxWidth: its
     * widest (0: as wide as its place lets it); then: before a link opens; links: makes its links tappable.
     */
    static View userBubble(Context c, String text, int maxWidth, Runnable then, java.util.function.Consumer<TextView> links) {
        String[] q = splitQuote(text);
        TextView tv = text(c, q != null ? q[1] : text, 15, TEXT);
        tv.setText(markdown(q != null ? q[1] : text, then)); // Markdown shows as such too (issue #21)
        links.accept(tv);
        MathRender.track(tv); // and formulas (issue #110)
        if (q == null) {
            if (maxWidth > 0) tv.setMaxWidth(maxWidth);
            tv.setBackground(corners(c, USER, 20, 20, 6, 20));
            tv.setPaddingRelative(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
            return tv;
        }
        LinearLayout b = column(c);
        b.setBackground(corners(c, USER, 20, 20, 6, 20));
        b.setPaddingRelative(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 10));
        TextView qt = quoteLine(c, b, q[0], 0x33000000);
        if (maxWidth > 0) {
            qt.setMaxWidth(maxWidth - dp(c, 40));
            tv.setMaxWidth(maxWidth - dp(c, 16));
        }
        tv.setPaddingRelative(dp(c, 6), dp(c, 8), dp(c, 6), 0);
        if (!q[1].isEmpty()) b.addView(tv, wrap());
        b.setLongClickable(true); // (so it gets the touches its long press and swipe need)
        return b;
    }

    /** A quote's look: an accent bar and the quoted text, muted, in a rounded box of color bg; added to parent. */
    static TextView quoteLine(Context c, LinearLayout parent, String q, int bg) {
        LinearLayout box = row(c);
        box.setBackground(rounded(c, bg, 10));
        View bar = new View(c);
        bar.setBackground(rounded(c, ACCENT, 2));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(c, 3), LinearLayout.LayoutParams.MATCH_PARENT);
        bp.setMargins(dp(c, 6), dp(c, 6), 0, dp(c, 6));
        box.addView(bar, bp);
        TextView t = text(c, q, 13, MUTED);
        t.setMaxLines(4);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPaddingRelative(dp(c, 8), dp(c, 6), dp(c, 10), dp(c, 6));
        // in the composer's row it takes the room beside the X; in a bubble, which is as wide as what it holds, its
        // text's own width (a share of "the rest" would be nothing there)
        boolean inRow = parent.getOrientation() == LinearLayout.HORIZONTAL;
        box.addView(t, inRow ? weight1() : wrap());
        parent.addView(box, inRow ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1) : wrap());
        return t;
    }

    /** A message that starts with a quote ("> " lines, then a blank line): {the quote, the rest}; else null. */
    static String[] splitQuote(String text) {
        if (text == null || !text.startsWith(">")) return null;
        String[] lines = text.split("\n", -1);
        StringBuilder q = new StringBuilder();
        int i = 0;
        for (; i < lines.length && lines[i].startsWith(">"); i++) {
            String l = lines[i].substring(1);
            q.append(l.startsWith(" ") ? l.substring(1) : l).append('\n');
        }
        StringBuilder rest = new StringBuilder();
        for (int j = i; j < lines.length; j++) rest.append(lines[j]).append(j < lines.length - 1 ? "\n" : "");
        return new String[]{q.toString().trim(), rest.toString().trim()};
    }

    /**
     * What quoting a message puts in the box: what it said itself (not a quote it starts with), at most 800
     * characters; null: nothing to quote.
     */
    static String quoteOf(String text) {
        String[] own = splitQuote(text);
        String q = (own != null ? own[1] : text).trim();
        if (q.isEmpty()) return null;
        if (q.length() > 800) q = q.substring(0, 800).trim() + "…";
        return q;
    }

    /** A message with a quote, as sent: the quote as Markdown ("> " lines), a blank line, then typed. q null: typed. */
    static String quoted(String q, String typed) {
        if (q == null) return typed; // (as Markdown, so the agent can tell what's quoted from what's asked)
        StringBuilder b = new StringBuilder();
        for (String line : q.split("\n")) b.append("> ").append(line).append('\n');
        return b.append('\n').append(typed).toString();
    }

    private static void textPart(java.util.List<String[]> parts, StringBuilder cur) {
        String t = cur.toString().replaceAll("^(\\s*\n)+", "").replaceAll("\\s+$", "");
        cur.setLength(0);
        if (!t.isEmpty()) parts.add(new String[]{"text", t});
    }

    private static String[] tableCells(String line) {
        String t = line.trim();
        String[] c = t.substring(1, t.length() - 1).split("(?<!\\\\)\\|", -1);
        for (int i = 0; i < c.length; i++) c[i] = c[i].trim().replace("\\|", "|").replaceAll("(?i)\\s*<br\\s*/?>\\s*", "\n");
        return c;
    }

    /**
     * A table of a reply (one "table" part of tableParts) as a real one: a heading row, lines between the cells, its
     * columns sharing the screen's width (TableScroll), and a sideways scroll only when they can't fit.
     * Each cell's text is given to "each" for what the caller does with a reply's text (links, copying).
     */
    static View tableView(Context c, String table, Runnable then, java.util.function.Consumer<TextView> each) {
        String[] lines = table.split("\n");
        String[] align = tableCells(lines[1]);
        int cols = 0;
        for (int i = 0; i < lines.length; i++) if (i != 1) cols = Math.max(cols, tableCells(lines[i]).length);
        android.widget.TableLayout t = new android.widget.TableLayout(c);
        t.setBackground(rounded(c, OUTLINE, 10)); // shows between the cells and around them as the lines
        t.setClipToOutline(true);
        int line = Math.max(1, dp(c, 1));
        t.setPadding(line, line, 0, 0);
        for (int i = 0; i < lines.length; i++) {
            if (i == 1) continue; // |---|---|
            String[] cells = tableCells(lines[i]);
            android.widget.TableRow row = new android.widget.TableRow(c);
            for (int k = 0; k < cols; k++) {
                TextView tv = text(c, "", 14, TEXT);
                tv.setText(inlineMarkdown(k < cells.length ? cells[k] : "", then));
                if (i == 0) tv.setTypeface(sans(c, 600));
                tv.setBackgroundColor(i == 0 ? CARD2 : BG);
                tv.setPaddingRelative(dp(c, 10), dp(c, 7), dp(c, 10), dp(c, 7));
                String a = k < align.length ? align[k] : "";
                tv.setGravity((a.startsWith(":") && a.endsWith(":") ? Gravity.CENTER_HORIZONTAL
                        : a.endsWith(":") ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL);
                if (each != null) each.accept(tv);
                MathRender.track(tv);
                android.widget.TableRow.LayoutParams lp = new android.widget.TableRow.LayoutParams(
                        android.widget.TableRow.LayoutParams.WRAP_CONTENT, android.widget.TableRow.LayoutParams.MATCH_PARENT);
                lp.setMargins(0, 0, line, line);
                row.addView(tv, lp);
            }
            t.addView(row);
        }
        return sideways(c, new TableScroll(c, t, cols, line));
    }

    private static View sideways(Context c, android.widget.HorizontalScrollView hs) {
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setHorizontalFadingEdgeEnabled(true);
        hs.setFadingEdgeLength(dp(c, 24));
        return hs;
    }

    /** v in a sideways scroll, for when it is wider than the screen: more to the side shows as a fade. */
    private static View sideways(Context c, View v) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.addView(v, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sideways(c, hs);
    }

    /**
     * A formula on lines of its own in a reply (a "math" part of tableParts): drawn a little bigger than the text, in
     * a sideways scroll when it is wider than the screen; until it is drawn, and when the engine can't read it, its
     * lines as written in the code style, then with the engine's message under them. "each" gets its text view (for
     * a long press that copies it). TalkBack reads "Formula:" and the tex.
     */
    static View mathBlock(Context c, String source, String tex, java.util.function.Consumer<TextView> each) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(source);
        String forEngine = MathText.forEngine(tex);
        MathRender.Mark mark = forEngine == null ? null : math(sb, 0, tex, forEngine, true, true);
        TextView tv = text(c, "", 15, TEXT);
        tv.setText(sb);
        tv.setPadding(0, dp(c, 2), 0, dp(c, 2));
        tv.setContentDescription(c.getString(R.string.chat_formula, tex));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(sideways(c, tv), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView why = text(c, "", 12, MUTED);
        why.setVisibility(View.GONE);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wp.topMargin = dp(c, 4);
        col.addView(why, wp);
        if (mark != null) mark.failed = message -> { // the engine's own words
            why.setText(c.getString(R.string.chat_formula_error, message));
            why.setVisibility(View.VISIBLE);
        };
        if (each != null) each.accept(tv);
        MathRender.track(tv);
        return col;
    }

    /** One line's Markdown (bold, italic, `code`, links) as formatted text. */
    static CharSequence inlineMarkdown(String s, Runnable then) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        inline(out, s, then, FORMATTED);
        return out;
    }

    private static boolean tableLine(String l) {
        String t = l.trim();
        return t.length() > 1 && t.startsWith("|") && t.endsWith("|");
    }

    /**
     * A table where a real one (tableView) can't be shown, inside one text: a user's own message, or lines that only
     * look like a table. Each row is a block, its first cell in bold and the others under it as "Heading: value";
     * that reads at any width, which a grid of padded columns doesn't. Plain (one-line previews, notifications):
     * each row's cells with " · " between.
     */
    private static void table(android.text.SpannableStringBuilder out, String[] lines, int from, int to, Runnable then,
            int plain) {
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        boolean header = false;
        for (int i = from; i <= to; i++) {
            if (MD_TABLE_LINE.matcher(lines[i]).matches()) { // |---|---|
                if (rows.size() == 1) header = true;
                continue;
            }
            rows.add(tableCells(lines[i]));
        }
        if (plain != FORMATTED || !header || rows.size() == 1) { // nothing to put headings on: the cells as they come
            for (int r = 0; r < rows.size(); r++) {
                int rowStart = out.length();
                for (int k = 0; k < rows.get(r).length; k++) {
                    if (k > 0) out.append(" · ");
                    inline(out, rows.get(r)[k].replace('\n', ' '), then, plain);
                }
                if (header && r == 0 && plain == FORMATTED) set(out, new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), rowStart);
                if (r < rows.size() - 1) out.append('\n');
            }
            return;
        }
        String[] head = rows.get(0);
        for (int r = 1; r < rows.size(); r++) {
            String[] row = rows.get(r);
            int rowStart = out.length();
            if (row.length > 0) inline(out, row[0].replace('\n', ' '), then, plain);
            set(out, new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), rowStart);
            for (int k = 1; k < row.length; k++) {
                if (row[k].isEmpty()) continue;
                out.append('\n');
                if (k < head.length && !head[k].isEmpty()) {
                    int h = out.length();
                    inline(out, head[k].replace('\n', ' '), then, plain);
                    out.append(": ");
                    set(out, new android.text.style.ForegroundColorSpan(MUTED), h);
                }
                inline(out, row[k].replace('\n', ' '), then, plain);
            }
            if (r < rows.size() - 1) out.append("\n\n");
        }
    }

    /**
     * One line's inline Markdown into out. Plain (one-line previews, notifications): the text only, formulas as
     * readable text (PLAIN; the ones the chat draws) or as written (PLAIN_TEX).
     */
    private static void inline(android.text.SpannableStringBuilder out, String s, Runnable then, int plain) {
        java.util.regex.Matcher m = MD_INLINE.matcher(s);
        int last = 0, at = 0;
        while (at <= s.length() && m.find(at)) {
            int g = 11;
            while (g < 11 + MathText.GROUPS && m.group(g) == null) g++;
            if (g < 11 + MathText.GROUPS) { // a formula
                // (PLAIN: as text where the chat draws it, as written where the chat shows it so)
                String tex = plain == PLAIN_TEX ? null : MathText.forEngine(m.group(g));
                if (plain == PLAIN_TEX || tex != null) {
                    out.append(s, last, m.start());
                    int a = out.length();
                    if (plain == PLAIN) out.append(MathText.readable(m.group(g))); // (nothing draws it there)
                    else out.append(m.group()); // the source as written, delimiters too: what a copy gives
                    if (plain == FORMATTED) math(out, a, m.group(g), tex, g == 12, false);
                    last = at = m.end();
                } else {
                    at = m.start() + 1; // not given to the engine: as written, and look again from the next character
                }
                continue;
            }
            out.append(s, last, m.start());
            int a = out.length();
            at = m.end();
            if (m.group(1) != null) {
                out.append(m.group(1));
                monospace(out, a, out.length());
            } else if (m.group(3) != null) {
                String alt = m.group(2).trim();
                out.append(alt.isEmpty() ? m.group(3).substring(m.group(3).lastIndexOf('/') + 1) : alt);
            } else if (m.group(5) != null) {
                out.append(m.group(4));
                String to = m.group(5).startsWith("file://") ? m.group(5).substring(7)
                        : m.group(5).startsWith("sandbox:") ? m.group(5).substring(8) : m.group(5);
                set(out, new LinkSpan(to, then), a);
            } else if (m.group(6) != null || m.group(7) != null) {
                inline(out, m.group(6) != null ? m.group(6) : m.group(7), then, plain);
                set(out, new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), a);
            } else if (m.group(8) != null) {
                inline(out, m.group(8), then, plain);
                set(out, new android.text.style.StrikethroughSpan(), a);
            } else {
                inline(out, m.group(9) != null ? m.group(9) : m.group(10), then, plain);
                set(out, new android.text.style.StyleSpan(android.graphics.Typeface.ITALIC), a);
            }
            last = m.end();
        }
        out.append(s, last, s.length());
    }

    /**
     * Marks out from a to its end as a formula's source (tex as written, forEngine as MathText.forEngine gave it), in
     * the code style until MathRender draws it; TalkBack reads the tex without its $ signs.
     */
    private static MathRender.Mark math(android.text.SpannableStringBuilder out, int a, String tex, String forEngine,
            boolean display, boolean strip) {
        Object[] styles = {monoSpan(400), new android.text.style.BackgroundColorSpan(CARD2),
                new android.text.style.RelativeSizeSpan(0.9f)};
        for (Object st : styles) out.setSpan(st, a, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        MathRender.Mark mark = new MathRender.Mark(MathEngine.key(forEngine, display), styles, strip);
        out.setSpan(mark, a, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new android.text.style.TtsSpan.TextBuilder(tex.trim()).build(), a, out.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return mark;
    }

    private static void indent(android.text.SpannableStringBuilder out, String spaces) {
        for (int i = 0; i < Math.min(3, spaces.replace("\t", "  ").length() / 2); i++) out.append("    ");
    }

    private static void monospace(android.text.SpannableStringBuilder out, int a, int b) {
        if (b <= a) return;
        out.setSpan(monoSpan(400), a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new android.text.style.BackgroundColorSpan(CARD2), a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new android.text.style.RelativeSizeSpan(0.9f), a, b, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /**
     * Buddy's own monospaced font at a weight. Not the system's "monospace" family: a phone's font setting can map
     * that to a proportional font, and then a table's columns don't line up.
     */
    private static android.text.style.TypefaceSpan monoSpan(int weight) {
        Context c = BuddyApp.context();
        return c == null ? new android.text.style.TypefaceSpan("monospace")
                : new android.text.style.TypefaceSpan(mono(c, weight));
    }

    private static void set(android.text.SpannableStringBuilder out, Object span, int from) {
        if (out.length() > from) out.setSpan(span, from, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /**
     * For copying part of a reply as shown (start to end): a link whose text hides its address gets it after it,
     * "text (address)", so the address isn't lost outside Buddy.
     */
    static String linkCopy(CharSequence shown, int start, int end) {
        if (!(shown instanceof android.text.Spanned)) return shown.subSequence(start, end).toString();
        android.text.Spanned s = (android.text.Spanned) shown;
        LinkSpan[] links = s.getSpans(start, end, LinkSpan.class);
        java.util.Arrays.sort(links, (x, y) -> s.getSpanStart(x) - s.getSpanStart(y));
        StringBuilder b = new StringBuilder();
        int at = start;
        for (LinkSpan l : links) {
            int a = Math.max(start, s.getSpanStart(l)), z = Math.min(end, s.getSpanEnd(l));
            String label = s.subSequence(s.getSpanStart(l), s.getSpanEnd(l)).toString();
            if (a < at || l.url.contains(label)) continue; // a bare address or email shows itself already
            b.append(s, at, z).append(" (").append(l.url).append(')');
            at = z;
        }
        return b.append(s, at, end).toString();
    }

    /** Copy in a selectable reply keeps the addresses of its links (see linkCopy). */
    static void copyWithLinks(TextView t) {
        t.setCustomSelectionActionModeCallback(new android.view.ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return true;
            }

            @Override
            public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) {
                return false;
            }

            @Override
            public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) {
                if (item.getItemId() != android.R.id.copy) return false;
                int a = Math.min(t.getSelectionStart(), t.getSelectionEnd()), b = Math.max(t.getSelectionStart(), t.getSelectionEnd());
                if (a < 0 || b <= a) return false;
                t.getContext().getSystemService(android.content.ClipboardManager.class)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Buddy", linkCopy(t.getText(), a, b)));
                mode.finish();
                return true;
            }

            @Override
            public void onDestroyActionMode(android.view.ActionMode mode) {
            }
        });
    }

    /**
     * A link that opens with a new task (so it works from the bubble, which isn't an activity). Not a URLSpan: Linkify,
     * which replaces those, leaves it be. Then runs before it opens.
     */
    static final class LinkSpan extends android.text.style.ClickableSpan {
        final String url;
        private final Runnable then;

        LinkSpan(String url, Runnable then) {
            this.url = url;
            this.then = then;
        }

        @Override
        public void onClick(android.view.View v) {
            if (then != null) then.run();
            if (url.startsWith("/") || url.startsWith("~/")) { // in Buddy's Linux: Files, at it (a file: opened, over its folder)
                String p = url.startsWith("~/") ? "/root" + url.substring(1) : url;
                // (a file this chat got as an attachment: that, in the picture viewer or its app, not Files' top)
                if (v.getContext() instanceof ChatActivity && ((ChatActivity) v.getContext()).openFileNamed(p)) return;
                // (in the bubble, whose views have the screen's layer as their context: the chat it shows)
                if (v.getContext() instanceof ScreenLayer && ((ScreenLayer) v.getContext()).openFileNamed(p)) return;
                v.getContext().startActivity(new android.content.Intent(v.getContext(), FilesActivity.class)
                        .putExtra(FilesActivity.EXTRA_PATH, p).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            }
            try {
                v.getContext().startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                android.widget.Toast.makeText(v.getContext(), R.string.ui_no_app_for_link, android.widget.Toast.LENGTH_SHORT).show();
            }
        }
    }

    static ProgressBar spinner(Context c, int sizeDp) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleSmall);
        p.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        p.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return p;
    }

    // --------------------------------------------------------------- bottom sheet

    /**
     * A bottom sheet's card. Dragged down it follows the finger, and past a third of its height, or on a quick flick,
     * the sheet closes as Back or a tap beside it closes it; let go earlier and it springs back. A list inside that
     * can still scroll up keeps the drag for itself, and sideways moves (a switch, a slider) aren't taken.
     */
    private static final class SheetBox extends LinearLayout {
        Dialog dialog;
        /** How much of the screen's height it may take (see lowSheet). */
        float share = 1;
        private final int slop;
        private float downX, downY;
        private boolean dragging;
        private android.view.VelocityTracker speed;

        SheetBox(Context c) {
            super(c);
            setOrientation(VERTICAL);
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
        }

        @Override
        protected void onMeasure(int w, int h) {
            if (share < 1) {
                int most = (int) (getResources().getDisplayMetrics().heightPixels * share);
                if (MeasureSpec.getMode(h) != MeasureSpec.UNSPECIFIED) most = Math.min(most, MeasureSpec.getSize(h));
                h = MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST);
            }
            super.onMeasure(w, h);
        }

        /** Does something under this point still have content above to scroll to? */
        private static boolean scrollsUp(View v, float x, float y) {
            if (v.canScrollVertically(-1)) return true;
            if (!(v instanceof ViewGroup)) return false;
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View k = g.getChildAt(i);
                float kx = x + g.getScrollX() - k.getLeft(), ky = y + g.getScrollY() - k.getTop();
                if (k.getVisibility() == VISIBLE && kx >= 0 && ky >= 0 && kx < k.getWidth() && ky < k.getHeight()
                        && scrollsUp(k, kx, ky)) return true;
            }
            return false;
        }

        private boolean starts(android.view.MotionEvent e) {
            float dy = e.getRawY() - downY, dx = e.getRawX() - downX;
            return dy > slop && dy > Math.abs(dx) * 1.5f && !scrollsUp(this, e.getX(), e.getY());
        }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                downX = e.getRawX();
                downY = e.getRawY();
                dragging = false;
            } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE && !dragging && starts(e)) {
                dragging = true;
                downY = e.getRawY(); // (the card moves from here: no jump by the distance it took to tell)
                return true;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (speed == null) speed = android.view.VelocityTracker.obtain();
            android.view.MotionEvent raw = android.view.MotionEvent.obtain(e);
            raw.setLocation(e.getRawX(), e.getRawY()); // (the card moves under the finger: its own coordinates would too)
            speed.addMovement(raw);
            raw.recycle();
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    return true; // a drag that starts on the card itself (its handle, a title) comes here
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!dragging && starts(e)) {
                        dragging = true;
                        downY = e.getRawY();
                    }
                    if (dragging) setTranslationY(Math.max(0, e.getRawY() - downY));
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    speed.computeCurrentVelocity(1000);
                    float v = speed.getYVelocity();
                    speed.recycle();
                    speed = null;
                    if (!dragging) return true;
                    dragging = false;
                    boolean close = e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                            && (getTranslationY() > getHeight() / 3f || v > dp(getContext(), 900));
                    if (close && dialog != null) {
                        animate().translationY(getHeight()).setDuration(140).withEndAction(() -> {
                            if (dialog.isShowing()) dialog.cancel();
                        }).start();
                    } else {
                        animate().translationY(0).setDuration(160).start();
                    }
                    return true;
                default:
                    return true;
            }
        }
    }

    /**
     * The row (a child of list) moves up or down while its handle is dragged, trading places with the rows it passes;
     * moved runs when it is let go somewhere new. TalkBack gets "Move up" and "Move down" on the row instead.
     */
    static void reorderable(LinearLayout list, View row, View handle, String up, String down, Runnable moved) {
        final float[] last = new float[1];
        final int[] from = new int[1];
        final android.graphics.drawable.Drawable[] was = new android.graphics.drawable.Drawable[1];
        handle.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    v.getParent().requestDisallowInterceptTouchEvent(true); // (not the sheet's swipe down, nor its scroll)
                    last[0] = e.getRawY();
                    from[0] = list.indexOfChild(row);
                    row.setElevation(dp(v.getContext(), 6));
                    was[0] = row.getBackground();
                    row.setBackground(rounded(v.getContext(), CARD2, 12));
                    return true;
                case android.view.MotionEvent.ACTION_MOVE: {
                    row.setTranslationY(row.getTranslationY() + e.getRawY() - last[0]);
                    last[0] = e.getRawY();
                    int i = list.indexOfChild(row);
                    View next = i + 1 < list.getChildCount() ? list.getChildAt(i + 1) : null;
                    View prev = i > 0 ? list.getChildAt(i - 1) : null;
                    if (next != null && next.getTag() != null && row.getTranslationY() > next.getHeight() / 2f) {
                        list.removeViewAt(i + 1);
                        list.addView(next, i);
                        row.setTranslationY(row.getTranslationY() - next.getHeight());
                    } else if (prev != null && prev.getTag() != null && row.getTranslationY() < -prev.getHeight() / 2f) {
                        list.removeViewAt(i - 1);
                        list.addView(prev, i);
                        row.setTranslationY(row.getTranslationY() + prev.getHeight());
                    }
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    row.animate().translationY(0).setDuration(120).withEndAction(() -> {
                        row.setElevation(0);
                        row.setBackground(was[0]);
                    }).start();
                    if (list.indexOfChild(row) != from[0]) moved.run();
                    return true;
                default:
                    return true;
            }
        });
        final int upId = View.generateViewId(), downId = View.generateViewId();
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                int i = list.indexOfChild(host);
                if (i > 0 && list.getChildAt(i - 1).getTag() != null)
                    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(upId, up));
                if (i + 1 < list.getChildCount() && list.getChildAt(i + 1).getTag() != null)
                    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(downId, down));
            }

            @Override
            public boolean performAccessibilityAction(View host, int action, android.os.Bundle args) {
                if (action != upId && action != downId) return super.performAccessibilityAction(host, action, args);
                int i = list.indexOfChild(host), to = action == upId ? i - 1 : i + 1;
                if (to < 0 || to >= list.getChildCount() || list.getChildAt(to).getTag() == null) return false;
                list.removeViewAt(i);
                list.addView(host, to);
                moved.run();
                host.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED);
                return true;
            }
        });
    }

    /** A bottom sheet dialog: CARD, top radius 28, a handle, and the given content (scrolls when tall). */
    static Dialog bottomSheet(Activity a, View content) {
        return bottomSheet(a, content, null);
    }

    /** Keeps the sheet this content is in to a share of the screen's height, and fades what scrolls out of it. */
    static void lowSheet(View content, float share) {
        ScrollView scroll = (ScrollView) content.getParent();
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(dp(content.getContext(), 24));
        ((SheetBox) scroll.getParent()).share = share;
    }

    /** Buddy's face on its orange tile (the user's own picture, if one was picked). */
    static FrameLayout faceTile(Context c, int sizeDp) {
        FrameLayout tile = new FrameLayout(c);
        tile.setBackgroundResource(R.drawable.header_ground);
        tile.setClipToOutline(true);
        tile.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), v.getWidth() / 3f);
            }
        });
        ImageView face = new ImageView(c);
        Face.set(face, R.drawable.bubble_face);
        int in = dp(c, Face.size(c, sizeDp * 3 / 4, sizeDp * 8 / 9));
        tile.addView(face, new FrameLayout.LayoutParams(in, in, Gravity.CENTER));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        tile.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return tile;
    }

    /**
     * A bottom sheet whose footer (its buttons, see sheetButtons) stays in sight under the content, which scrolls.
     * protect: agents can't touch the content nor the footer (see protect); each is marked, as neither is in the other.
     */
    static Dialog footerSheet(Activity a, View content, View footer, boolean protect) {
        return bottomSheet(a, protect ? protect(content) : content, protect ? protect(footer) : footer);
    }

    private static Dialog bottomSheet(Activity a, View content, View footer) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        SheetBox box = new SheetBox(a);
        box.dialog = d;
        box.setPaddingRelative(dp(a, 20), dp(a, 10), dp(a, 20), dp(a, 32));
        box.setBackground(corners(a, CARD, 28, 28, 0, 0));
        View handle = new View(a);
        handle.setBackground(rounded(a, OUTLINE, 2));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(a, 32), dp(a, 4));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(a, 14);
        box.addView(handle, hp);
        // Long content (e.g. many models) scrolls instead of running off the screen.
        ScrollView scroll = new ScrollView(a);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (footer == null) {
            box.addView(scroll, full());
        } else {
            // (height 0 with a weight: as high as its content, or what the footer leaves of the screen)
            box.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            LinearLayout.LayoutParams fp = full();
            fp.topMargin = dp(a, 12);
            box.addView(footer, fp);
        }
        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.55f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
        return d;
    }

    /** Buddy's home on GitHub. */
    static final String REPO = "https://github.com/ghorbelhamdi/buddy-android";

    /**
     * A sheet's buttons side by side, each as wide as the others, or one under the other when a label doesn't fit: a
     * long translation or a large font isn't cut off. The one that does it goes last.
     */
    static LinearLayout sheetButtons(Context c, Button... buttons) {
        FitRow r = new FitRow(c, dp(c, 8));
        for (int i = 0; i < buttons.length; i++) {
            Button b = buttons[i];
            b.setSingleLine(false);
            b.setMaxLines(2);
            b.setMinHeight(dp(c, 50));
            b.setMinimumHeight(dp(c, 50));
            LinearLayout.LayoutParams p = weight1();
            if (i > 0) p.setMarginStart(dp(c, 10));
            r.addView(b, p);
        }
        return r;
    }

    /**
     * A sheet asking to confirm; the action runs on its button. title: the question, naming what it is about ("Remove
     * background mode?"); action: one or two words ("Remove"), as the title has said the rest; destructive: a red one.
     */
    static void confirmSheet(Activity a, String title, String message, String action, boolean destructive, Runnable onYes) {
        confirmSheet(a, title, message, action, destructive, false, onYes);
    }

    /** As above; protected: agents can't press it, only the user answers it (see protect). */
    static void confirmSheet(Activity a, String title, String message, String action, boolean destructive, boolean protect,
                             Runnable onYes) {
        LinearLayout c = column(a);
        sheetTitle(c, title, message);
        Button no = button(a, a.getString(android.R.string.cancel), false);
        Button yes = destructive ? dangerButton(a, action) : button(a, action, true);
        LinearLayout.LayoutParams bp = full();
        bp.topMargin = dp(a, 18);
        c.addView(sheetButtons(a, no, yes), bp);
        Dialog d = bottomSheet(a, protect ? protect(c) : c);
        no.setOnClickListener(v -> d.dismiss());
        yes.setOnClickListener(v -> {
            d.dismiss();
            onYes.run();
        });
        d.show();
    }

    /**
     * Starts a big download the user asked for (go); when it would go over mobile data, only after a question. what: what
     * it is and how big. With no network at all it starts too, and says itself what is wrong (to Android that is a
     * metered network as well). Only the user answers it: it may cost them money.
     */
    static void askMetered(Activity a, String what, String action, Runnable go) {
        if (!metered(a)) go.run();
        else confirmSheet(a, a.getString(R.string.onphone_metered_title), what, action, false, true, go);
    }

    /** What is downloaded now may cost the user: there is a network, and it counts what goes over it. */
    static boolean metered(Context c) {
        android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
        return cm != null && cm.getActiveNetwork() != null && cm.isActiveNetworkMetered();
    }

    /**
     * A sheet showing a long text someone else wrote (a message an agent scheduled), with one action: the text sits in
     * its own card, and long web addresses are shortened to "site/…/last part" links, since whole ones wrap into
     * ragged lines that are hard to read. "Close" leaves it as it is.
     */
    static void messageSheet(Activity a, String title, String message, String action, boolean destructive, Runnable onYes) {
        messageSheet(a, title, message, action, destructive, false, onYes);
    }

    /** As above; protected: agents can't press it (see protect). */
    static void messageSheet(Activity a, String title, String message, String action, boolean destructive, boolean protect,
                             Runnable onYes) {
        LinearLayout c = column(a);
        c.addView(title(a, title, 18));
        TextView m = text(a, "", 14, TEXT);
        m.setText(shortLinks(message));
        m.setLinkTextColor(ACCENT_TEXT);
        m.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        m.setLineSpacing(dp(a, 3), 1f);
        // fill each line: Android's default evens the lines of a paragraph out, which ends them well short of the edge
        m.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
        m.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        m.setBackground(rounded(a, BG, 16));
        m.setPaddingRelative(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        LinearLayout.LayoutParams mp = full();
        mp.topMargin = dp(a, 12);
        mp.bottomMargin = dp(a, 18);
        c.addView(m, mp);
        Button no = button(a, a.getString(R.string.common_close), false);
        Button yes = destructive ? dangerButton(a, action) : button(a, action, true);
        c.addView(onYes == null ? sheetButtons(a, no) : sheetButtons(a, no, yes), full()); // (nothing to do but read it: Close alone)
        Dialog d = bottomSheet(a, protect ? protect(c) : c);
        no.setOnClickListener(v -> d.dismiss());
        yes.setOnClickListener(v -> {
            d.dismiss();
            onYes.run();
        });
        d.show();
    }

    private static final java.util.regex.Pattern WEB = java.util.regex.Pattern.compile("https?://[^\\s<>\"]+");

    /** The text with each web address over 40 characters shown as "site/…/last part"; every address opens on a tap. */
    static CharSequence shortLinks(String text) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        java.util.regex.Matcher m = WEB.matcher(text);
        int at = 0;
        while (m.find()) {
            String url = m.group();
            while (!url.isEmpty() && ").,;:!?'".indexOf(url.charAt(url.length() - 1)) >= 0) url = url.substring(0, url.length() - 1);
            if (url.length() < 12) continue;
            out.append(text, at, m.start());
            String shown = url.replaceFirst("^https?://(www\\.)?", "");
            if (url.length() > 40) shown = shortLink(shown);
            int from = out.length();
            out.append(shown);
            out.setSpan(new LinkSpan(url, null), from, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            at = m.start() + url.length();
        }
        out.append(text, at, text.length());
        return out;
    }

    /** "site.com/a/b/c/page?id=x" → "site.com/…/page?id=x": the site and where it ends up, long parts cut. */
    static String shortLink(String address) {
        int q = address.indexOf('?'), h = address.indexOf('#');
        int end = q < 0 ? (h < 0 ? address.length() : h) : (h < 0 ? q : Math.min(q, h));
        String path = address.substring(0, end), rest = address.substring(end);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        int slash = path.indexOf('/');
        if (slash < 0) return path + cut(rest, 32);
        String host = path.substring(0, slash), last = path.substring(path.lastIndexOf('/') + 1);
        boolean deep = path.lastIndexOf('/') > slash;
        return host + (deep ? "/…/" : "/") + cut(last, 28) + cut(rest, 32);
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    // ---------------------------------------------------------------- bottom nav

    static final int NAV_CHATS = 0, NAV_SESSIONS = 1, NAV_SETTINGS = 2;

    /**
     * Chats · Sessions · Settings, an icon over its name each, the active one filled; and New chat beside them, in the
     * same place on all three screens (it lay over the last chat of the list as a floating button).
     */
    static LinearLayout bottomNav(Activity a, int active, int sessionsBadge) {
        LinearLayout bar = row(a);
        bar.setGravity(Gravity.CENTER);
        bar.setPaddingRelative(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5));
        bar.setBackground(DARK ? rounded(a, NAV, 27) : outlined(a, NAV, 27, LINE, 1));
        bar.setElevation(dp(a, DARK ? 8 : 4));
        Object[][] items = {
                {R.drawable.ms_chat_bubble, a.getString(R.string.ui_nav_chats), MainActivity.class},
                {R.drawable.ms_terminal, a.getString(R.string.ui_nav_sessions), MonitorActivity.class},
                {R.drawable.ms_tune, a.getString(R.string.ui_nav_settings), SetupActivity.class},
        };
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean on = i == active;
            FrameLayout it = new FrameLayout(a);
            LinearLayout in = column(a);
            in.setGravity(Gravity.CENTER);
            in.addView(icon(a, (Integer) items[i][0], on ? TEXT : MUTED, 22));
            in.addView(navLabel(a, (String) items[i][1], on ? TEXT : MUTED, on ? 600 : 500, 12), navText(a));
            it.addView(in, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            if (i == NAV_SESSIONS && sessionsBadge > 0) { // over the icon's corner
                TextView b = text(a, String.valueOf(sessionsBadge), 11, ON_ACCENT);
                b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11); // (a number in a small box: not with the font size)
                b.setTypeface(sans(a, 700));
                b.setGravity(Gravity.CENTER);
                b.setMinWidth(dp(a, 18));
                b.setBackground(rounded(a, ACCENT, 9));
                b.setPaddingRelative(dp(a, 5), 0, dp(a, 5), 0);
                FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(a, 18),
                        Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                bp.topMargin = dp(a, 3);
                it.addView(b, bp);
                b.setTranslationX(dp(a, rtl(a) ? -16 : 16));
            }
            if (on) it.setBackground(rounded(a, Theme.withAlpha(ACCENT, 0x29), 22));
            else it.setBackgroundResource(ripple(a, true));
            it.setSelected(on);
            it.setOnClickListener(v -> {
                if (idx == active) return;
                Intent go = new Intent(a, (Class<?>) items[idx][2]).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                // Chats is the root: go back to it instead of stacking another copy
                if (idx == NAV_CHATS) go.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                a.startActivity(go);
                a.overridePendingTransition(0, 0);
                if (!(a instanceof MainActivity)) a.finish();
            });
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, dp(a, 56), 1);
            if (i > 0) ip.setMarginStart(dp(a, 2));
            bar.addView(it, ip);
        }

        LinearLayout fresh = column(a); // New chat; a long press: which agent, and where
        fresh.setGravity(Gravity.CENTER);
        fresh.setPaddingRelative(dp(a, 6), 0, dp(a, 6), 0);
        fresh.setBackground(rounded(a, ACCENT, 27));
        fresh.setElevation(dp(a, DARK ? 8 : 4));
        fresh.addView(icon(a, R.drawable.ms_add, ON_ACCENT, 26));
        String name = a.getString(R.string.main_new_chat);
        TextView label = navLabel(a, name, ON_ACCENT, 600, 13);
        LinearLayout.LayoutParams np = navText(a);
        android.graphics.Paint ten = new android.graphics.Paint(label.getPaint());
        ten.setTextSize(dp(a, 10));
        if (name.trim().indexOf(' ') > 0 && ten.measureText(name) > dp(a, 74)) { // (a long translation: two lines)
            label.setMaxLines(2);
            np.height = dp(a, 28);
        }
        fresh.addView(label, np);
        fresh.setContentDescription(name);
        fresh.setOnClickListener(v -> newChat(a, false));
        fresh.setOnLongClickListener(v -> {
            newChat(a, true);
            return true;
        });

        LinearLayout both = row(a);
        both.addView(bar, weight1());
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(dp(a, 88), dp(a, 66));
        fp.setMarginStart(dp(a, 8));
        both.addView(fresh, fp);
        LinearLayout wrap = column(a);
        wrap.setBackgroundColor(BG);
        wrap.setPaddingRelative(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 14));
        wrap.setClipToPadding(false);
        both.setClipToPadding(false);
        both.setClipChildren(false);
        wrap.setClipChildren(false);
        wrap.addView(both, full());
        return wrap;
    }

    /** A name in the bottom bar: one line, which shrinks when a translation or a large font doesn't fit. */
    private static TextView navLabel(Context c, String name, int color, int weight, int maxSp) {
        TextView t = text(c, name, maxSp, color);
        t.setTypeface(sans(c, weight));
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        // (down to 7dp, whatever the font size: its box doesn't grow with that)
        t.setAutoSizeTextTypeUniformWithConfiguration(dp(c, 7), Math.max(dp(c, 8), Math.round(t.getTextSize())), 1,
                TypedValue.COMPLEX_UNIT_PX);
        return t;
    }

    /** (a height of its own: the shrinking needs both sides fixed) */
    private static LinearLayout.LayoutParams navText(Context c) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 18));
        p.topMargin = dp(c, 2);
        return p;
    }

    /** New chat from the bottom bar: made by the chat list, which the other two screens go back to for it. */
    private static void newChat(Activity a, boolean pick) {
        if (a instanceof MainActivity) {
            ((MainActivity) a).newChat(pick);
            return;
        }
        a.startActivity(new Intent(a, MainActivity.class).putExtra(pick ? "pickChat" : "newChat", true)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        a.overridePendingTransition(0, 0);
        a.finish();
    }
}
