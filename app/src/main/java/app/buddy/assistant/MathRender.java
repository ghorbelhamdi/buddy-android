package app.buddy.assistant;

import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ScrollView;
import android.widget.TextView;

import org.scilab.forge.jlatexmath.TeXConstants;
import org.scilab.forge.jlatexmath.TeXFormula;
import org.scilab.forge.jlatexmath.TeXIcon;

import java.lang.ref.WeakReference;

/**
 * Formulas in the chat (issue #110), on the screen. Ui marks each formula's source with a Mark and shows it in the
 * code style; track(TextView) asks MathEngine (on its own thread) for each, and when one is done its source is drawn
 * as the formula by a Span over the same characters, so selecting and copying still give the LaTeX as written. A
 * formula the engine can't read stays as written (a strip shows the engine's message under it). The chat stays where
 * the reader is while formulas come in: at its end when it was there, otherwise unmoved by formulas above.
 *
 * Main thread only, except the engine's own work.
 */
final class MathRender {
    private MathRender() {
    }

    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final MathEngine ENGINE = new MathEngine(MathRender::start, MAIN::post, MathRender::done, 30_000, 1_500);

    /** The engine's start, on its thread: its fonts and tables, then one small formula. */
    private static void start() {
        android.content.Context c = BuddyApp.context();
        if (c == null) throw new IllegalStateException("no context");
        ru.noties.jlatexmath.JLatexMathAndroid.init(c);
        new TeXFormula("x").new TeXIconBuilder().setStyle(TeXConstants.STYLE_DISPLAY).setSize(MathEngine.SIZE)
                .setTrueValues(true).build();
    }

    /** One formula's source in a text: what the engine gets, and how it shows until it is drawn. */
    static final class Mark {
        final String key;
        /** The code style it shows in until it is drawn (and again if drawing it fails). */
        final Object[] styles;
        /** On a strip of its own (Ui.mathBlock): a little bigger, and scrolled sideways rather than made to fit. */
        final boolean strip;
        /** With the engine's message, when it can't read the formula (a strip shows it). */
        java.util.function.Consumer<String> failed;
        /** The engine's result once it came (kept here: the engine's own cache may have let it go by the flush). */
        Object result;
        Span span;
        boolean dead;

        Mark(String key, Object[] styles, boolean strip) {
            this.key = key;
            this.styles = styles;
            this.strip = strip;
        }
    }

    /**
     * A formula drawn in place of its source (the characters stay the source). In the text's colour and size, on its
     * baseline; one wider than the text has room for is made smaller to fit (but not on a strip, which scrolls). The
     * engine's box (MathEngine builds it without margins) gets PAD on each side, as a glyph's ink may reach a little
     * past it (an italic f, an accent); a formula set apart ($$…$$, a strip) gets END on the right, room for the most a
     * slanted last letter reaches past the box (0.26 em for \mathcal{T}, 0.19 for V: measured with the engine's
     * fonts), as it often ends at the edge of what holds it.
     */
    static final class Span extends android.text.style.ReplacementSpan {
        /** The room on each side of the formula's box, in the engine's pixels (MathEngine.SIZE to an em). */
        private static final float PAD = 0.06f * MathEngine.SIZE, END = 0.28f * MathEngine.SIZE;
        private static ru.noties.jlatexmath.awt.AndroidGraphics2D g2;
        final TeXIcon icon;
        final boolean strip;
        /** Width of the room on its right (PAD, or END for a formula set apart), in the engine's pixels. */
        private final float right;
        WeakReference<TextView> owner;
        /** The room the text has (px), once known; 0 until then. */
        int fit;
        /** Its width (px) at its text's size, as last measured. */
        float natural;
        boolean refit, broken;

        Span(TeXIcon icon, boolean strip, boolean apart) {
            this.icon = icon;
            this.strip = strip;
            right = strip || apart ? END : PAD;
        }

        /** Its width with the room around it, in the engine's pixels. */
        private float width() {
            return PAD + icon.getTrueIconWidth() + right;
        }

        /** Pixels of the text per pixel of the laid-out formula (MathEngine.SIZE). */
        private float scale(android.graphics.Paint paint) {
            float k = paint.getTextSize() * (strip ? 1.1f : 1f) / MathEngine.SIZE;
            natural = width() * k;
            return !strip && fit > 0 && natural > fit ? k * fit / natural : k;
        }

        /** The text has this much room now: true when the formula should be laid out again for it. */
        boolean fit(int room) {
            if (strip || natural <= 0 || room == fit) return false;
            boolean was = fit > 0 && natural > fit, now = natural > room;
            fit = room;
            return refit = was || now;
        }

        @Override
        public int getSize(android.graphics.Paint paint, CharSequence text, int start, int end,
                android.graphics.Paint.FontMetricsInt fm) {
            float s = scale(paint);
            if (fm != null) {
                android.graphics.Paint.FontMetricsInt p = paint.getFontMetricsInt();
                fm.ascent = Math.min(p.ascent, -(int) Math.ceil((icon.getTrueIconHeight() - icon.getTrueIconDepth() + PAD) * s));
                fm.top = Math.min(p.top, fm.ascent);
                fm.descent = Math.max(p.descent, (int) Math.ceil((icon.getTrueIconDepth() + PAD) * s));
                fm.bottom = Math.max(p.bottom, fm.descent);
                fm.leading = p.leading;
            }
            return (int) Math.ceil(width() * s);
        }

        @Override
        public void draw(android.graphics.Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                int bottom, android.graphics.Paint paint) {
            if (broken) return;
            float s = scale(paint);
            int save = canvas.save();
            try {
                // the box's left edge PAD in, its baseline on the text's (the icon has no margins: see MathEngine)
                canvas.translate(x + PAD * s, y - (icon.getTrueIconHeight() - icon.getTrueIconDepth()) * s);
                canvas.scale(s, s);
                icon.setForeground(new ru.noties.jlatexmath.awt.Color(paint.getColor()));
                if (g2 == null) g2 = new ru.noties.jlatexmath.awt.AndroidGraphics2D();
                g2.setCanvas(canvas);
                icon.paintIcon(null, g2, 0, 0);
            } catch (Throwable t) { // (shown as written again, see apply)
                broken = true;
                TextView tv = owner == null ? null : owner.get();
                if (tv != null) {
                    dirty.add(tv);
                    schedule();
                }
            } finally {
                canvas.restoreToCount(save);
            }
        }
    }

    /** Text views waiting for a formula, by its key. */
    private static final java.util.HashMap<String, java.util.List<WeakReference<TextView>>> waiting = new java.util.HashMap<>();
    private static final java.util.WeakHashMap<TextView, Boolean> tracked = new java.util.WeakHashMap<>();
    /** Text views to lay out again at the next flush. */
    private static final java.util.LinkedHashSet<TextView> dirty = new java.util.LinkedHashSet<>();
    private static boolean flushPosted;

    /** A formula is wider than its text has room for, or no longer: lay it out again. */
    private static final View.OnLayoutChangeListener FIT = (v, l, t, r, b, ol, ot, or, ob) -> {
        TextView tv = (TextView) v;
        int room = tv.getWidth() - tv.getTotalPaddingLeft() - tv.getTotalPaddingRight();
        CharSequence text = tv.getText();
        if (room <= 0 || !(text instanceof Spanned)) return;
        boolean again = false;
        for (Span s : ((Spanned) text).getSpans(0, text.length(), Span.class)) again |= s.fit(room);
        if (again) {
            dirty.add(tv);
            schedule();
        }
    };

    /**
     * Draws the formulas in tv's text (marked by Ui) once the engine has them: now for those it already has, the
     * others as they come. Call it after the text is set (and its links found).
     */
    static void track(TextView tv) {
        CharSequence t = tv.getText();
        if (!(t instanceof Spanned)) return;
        Mark[] marks = ((Spanned) t).getSpans(0, t.length(), Mark.class);
        if (marks.length == 0) return;
        if (tracked.put(tv, Boolean.TRUE) == null) tv.addOnLayoutChangeListener(FIT);
        boolean now = false;
        for (Mark m : marks) {
            if (m.span != null || m.dead) continue;
            Object r = m.result != null ? m.result : ENGINE.result(m.key);
            if (r != null) {
                m.result = r;
                now = true;
                continue;
            }
            java.util.List<WeakReference<TextView>> l = waiting.get(m.key);
            if (l == null) waiting.put(m.key, l = new java.util.ArrayList<>());
            boolean there = false;
            for (WeakReference<TextView> w : l) there |= w.get() == tv;
            if (!there) l.add(new WeakReference<>(tv));
            ENGINE.request(m.key);
        }
        if (now) apply(tv);
    }

    private static void done(String key, Object result) {
        java.util.List<WeakReference<TextView>> l = waiting.remove(key);
        if (l == null) return;
        for (WeakReference<TextView> w : l) {
            TextView tv = w.get();
            if (tv == null) continue;
            CharSequence t = tv.getText();
            if (!(t instanceof Spanned)) continue;
            for (Mark m : ((Spanned) t).getSpans(0, t.length(), Mark.class)) if (m.key.equals(key)) m.result = result;
            dirty.add(tv);
        }
        schedule();
    }

    private static void schedule() {
        if (flushPosted) return;
        flushPosted = true;
        MAIN.post(MathRender::flush);
    }

    /**
     * Shows what came in, in every text view waiting for it, keeping the reader's place: a chat scrolled to its end
     * stays there, and formulas growing above what is on the screen don't move it. One with text selected waits.
     */
    private static void flush() {
        flushPosted = false;
        java.util.List<TextView> list = new java.util.ArrayList<>(dirty), later = new java.util.ArrayList<>();
        dirty.clear();
        java.util.Map<ScrollView, Boolean> atEnd = new java.util.HashMap<>();
        java.util.Map<ScrollView, java.util.List<Object[]>> above = new java.util.HashMap<>();
        for (TextView tv : list) {
            if (tv.hasSelection() && tv.isAttachedToWindow()) { // (laid out again, it would lose the selection)
                later.add(tv);
                continue;
            }
            ScrollView sv = tv.isLaidOut() ? scrollOf(tv) : null;
            int top = 0, height = tv.getHeight();
            if (sv != null) {
                if (!atEnd.containsKey(sv)) {
                    View content = sv.getChildAt(0);
                    atEnd.put(sv, sv.getScrollY() + sv.getHeight() >= content.getHeight() - Ui.dp(sv.getContext(), 24));
                    above.put(sv, new java.util.ArrayList<>());
                }
                top = topIn(tv, sv);
            }
            if (apply(tv) && sv != null && top < sv.getScrollY()) above.get(sv).add(new Object[]{tv, height});
        }
        for (final ScrollView sv : atEnd.keySet()) {
            final boolean end = atEnd.get(sv);
            final java.util.List<Object[]> grew = above.get(sv);
            if (!end && grew.isEmpty()) continue;
            sv.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    sv.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (end) {
                        sv.scrollTo(0, sv.getChildAt(0).getHeight());
                    } else {
                        int by = 0;
                        for (Object[] g : grew) by += ((TextView) g[0]).getHeight() - (Integer) g[1];
                        if (by != 0) sv.scrollBy(0, by);
                    }
                    return true;
                }
            });
        }
        if (!later.isEmpty()) MAIN.postDelayed(() -> {
            dirty.addAll(later);
            schedule();
        }, 1000);
    }

    private static ScrollView scrollOf(View v) {
        for (android.view.ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) {
            if (p instanceof ScrollView) return ((ScrollView) p).getChildCount() > 0 ? (ScrollView) p : null;
        }
        return null;
    }

    /** v's top in the scroll view's content. */
    private static int topIn(View v, ScrollView sv) {
        int y = 0;
        for (View x = v; x != null && x != sv; x = x.getParent() instanceof View ? (View) x.getParent() : null) {
            y += x.getTop();
            if (x.getParent() == sv) break;
        }
        return y;
    }

    /** Puts what the engine has into tv's text: true when it changed (and was set again). */
    private static boolean apply(TextView tv) {
        CharSequence t = tv.getText();
        if (!(t instanceof Spanned)) return false;
        SpannableStringBuilder b = new SpannableStringBuilder(t);
        boolean changed = false;
        for (Mark m : b.getSpans(0, b.length(), Mark.class)) {
            int a = b.getSpanStart(m), z = b.getSpanEnd(m);
            if (a < 0 || z <= a) continue;
            if (m.span != null) {
                if (m.span.broken) { // drawing it failed: as written again
                    b.removeSpan(m.span);
                    for (Object s : m.styles) b.setSpan(s, a, z, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    m.span = null;
                    m.dead = true;
                    changed = true;
                } else if (m.span.refit) {
                    m.span.refit = false;
                    changed = true;
                }
                continue;
            }
            if (m.dead) continue;
            Object r = m.result != null ? m.result : ENGINE.result(m.key);
            if (r instanceof TeXIcon) {
                // one line under the span: a span over a line break would be drawn once per line
                for (int i = a; i < z; i++) if (b.charAt(i) == '\n') b.replace(i, i + 1, " ");
                for (Object s : m.styles) b.removeSpan(s);
                m.span = new Span((TeXIcon) r, m.strip, m.key.charAt(0) == 'D');
                m.span.owner = new WeakReference<>(tv);
                int room = tv.getWidth() - tv.getTotalPaddingLeft() - tv.getTotalPaddingRight();
                if (room > 0 && tv.getLayoutParams() != null && tv.getLayoutParams().width != android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
                    m.span.fit = room; // (one that wraps its text learns its room from its first layout, see FIT)
                b.setSpan(m.span, a, z, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                changed = true;
            } else if (r instanceof MathEngine.Failed) {
                m.dead = true;
                String why = ((MathEngine.Failed) r).message;
                if (why != null && m.failed != null) m.failed.accept(why);
            }
        }
        if (!changed) return false;
        tv.setText(b);
        if (tv.getText() instanceof Spannable) Ui.dropFileLinks((Spannable) tv.getText()); // (links found again)
        return true;
    }
}
