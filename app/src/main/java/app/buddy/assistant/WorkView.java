package app.buddy.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.List;
import java.util.Locale;

import static app.buddy.assistant.Ui.*;

/**
 * What a step works on, as a picture: a page with its address, what a search of the web found, a search's hits, a change with its red and green lines,
 * a command and its output, the phone's screen. Dark in both themes, as code blocks are. small: for a tile (the Done
 * card, a team's member), the same with less in it.
 */
final class WorkView extends FrameLayout {
    /** Lines drawn at most: an output is its end, a change its start. */
    private static final int MOST_LINES = 260, SMALL_LINES = 9;
    private static final int ADDED = 0xFF14301F, ADDED_TEXT = 0xFFB4EBCB, TAKEN = 0xFF3A1E1B, TAKEN_TEXT = 0xFFF5BDB4,
            BAD = 0xFFF5A89B, GOOD = 0xFF7DD3A3, PLAIN = 0xFFC9C3B9, DIM = 0xFF8C867D, BRIGHT = 0xFFF3EFE8,
            PAPER = 0xFFF6F5F2, PAPER_BAR = 0xFFE6E3DD, PAPER_DIM = 0xFF57524B, WALL = 0xFF22303F;

    private final Context c;
    private final boolean small;
    private Work shown;
    private int version = -1;
    /** The picture on view (a page's or the phone's), for live frames; what it is a picture of. */
    private ImageView picture;
    private int pictureKind = -1;
    private String address = "";
    private TextView bar;
    private TextView out;
    private ScrollView scroller;
    /** The user tapped the step shown: all of it from its start, not what is new at its end. */
    boolean tapped;
    /** All it keeps, not only its most lines (a step's panel opened to "All N lines", or the whole screen). */
    boolean all;
    private boolean drawnTapped, drawnAll;

    /** Its pictures whole, fitted in a box this big (dp), rather than in a phone's frame from their top; 0: not. */
    private int wholeWide, wholeHigh, round;

    WorkView(Context c, boolean small) {
        super(c);
        this.c = c;
        this.small = small;
        setBackgroundColor(0xFF0B0A09);
    }

    /** Its pictures whole from now on (see wholeWide), with round corners and a thin border; w 0: as they were. */
    void whole(int w, int h, int round) {
        if (w == wholeWide && h == wholeHigh && round == this.round) return;
        wholeWide = w;
        wholeHigh = h;
        this.round = round;
        setBackground(rounded(c, 0xFF0B0A09, round));
        setClipToOutline(w > 0);
        setForeground(w > 0 ? outlined(c, 0x00000000, round, OUTLINE, 1) : null);
        if (picture instanceof Fit) ((Fit) picture).box(w, h);
    }

    /** A tile's taps are its own: what is drawn in it doesn't scroll. */
    @Override
    public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
        return small;
    }

    /** A search's hits shown, with all of them asked for (Show more adds a hundred). */
    private int hitsShown = 100;

    /** Lines drawn at most, as it is now. */
    private int most() {
        return small ? SMALL_LINES : all ? Integer.MAX_VALUE / 2 : MOST_LINES;
    }

    /** Nothing drawn and no picture held (its panel closed, or its run folded). */
    void clear() {
        removeAllViews();
        shown = null;
        version = -1;
        picture = null;
        out = null;
        scroller = null;
        bar = null;
    }

    /** The step drawn, or null. */
    Work shown() {
        return shown;
    }

    /** Is there something of it to draw? (A phone step whose picture hasn't come is drawn once it has.) */
    static boolean has(Work w) {
        if (w == null || !w.visual()) return false;
        // (Buddy's own phone tools: their picture only, never their answer to the agent)
        if (w.buddysPhone()) return w.pictureFile() != null;
        if (w.kind == Work.PHONE || w.kind == Work.WEB && w.tool.startsWith("browser_")) return w.pictureFile() != null || w.has("out") && !w.running;
        if (w.kind == Work.OTHER) return w.pictureFile() != null; // (an alarm set, a file saved: the phone after it)
        if (w.kind == Work.WEB) return true;
        if (w.kind == Work.EDIT && !w.change().isEmpty()) return true;
        return w.has("cmd") || w.has("out");
    }

    void show(Work w) {
        if (w == shown && w.version == version && tapped == drawnTapped && all == drawnAll) return;
        boolean same = w == shown && tapped == drawnTapped && all == drawnAll, code = writes(w);
        drawnTapped = tapped;
        drawnAll = all;
        shown = w;
        version = w.version;
        // its output grows: the text alone, where the reader is
        if (same && code == coded && out != null && (code || w.kind == Work.RUN)) {
            if (code) code(w);
            else output(w);
            return;
        }
        coded = code;
        picture = null;
        pictureKind = -1;
        out = null;
        scroller = null;
        bar = null;
        removeAllViews();
        File shot = w.kind == Work.OTHER ? w.pictureFile() : null;
        if (shot != null) { // another of the phone's steps with a picture of the phone after it: that picture, as a tap's
            phone(null);
            load(shot, picture);
            return;
        }
        switch (w.kind) {
            case Work.WEB:
                if (w.tool.startsWith("browser_") || w.pictureFile() != null) page(w);
                else reading(w);
                break;
            case Work.PHONE:
                File f = w.pictureFile();
                if (f != null) {
                    phone(null);
                    load(f, picture);
                }
                else plain(w.buddysPhone() ? w.noPicture() : w.detail("out"));
                break;
            case Work.SEARCH:
                search(w);
                break;
            case Work.READ:
                plain(w.has("out") ? w.detail("out") : "$ " + w.detail("cmd"));
                break;
            default:
                out = mono(small ? 11 : 12, PLAIN);
                into(out);
                if (code) code(w);
                else output(w);
        }
    }

    private boolean coded;

    /** Its file is drawn, rather than its output: a change, or what a command writes until it has run. */
    private boolean writes(Work w) {
        return w.kind == Work.EDIT ? !w.change().isEmpty() : w.kind == Work.RUN && w.has("content") && (w.running || !small && !tapped);
    }

    /** A step with nothing of its own to draw (or whose files are gone): its line, whole. */
    void words(String s) {
        shown = null;
        version = -1;
        picture = null;
        removeAllViews();
        plain(s);
    }

    /** A live frame: of the page (web) or the phone's screen. The frame around it is drawn once. */
    void frame(Bitmap b, boolean web, String url) {
        if (b == null) return;
        int kind = web ? Work.WEB : Work.PHONE;
        if (picture == null || pictureKind != kind || shown != null) {
            shown = null;
            version = -1;
            out = null;
            scroller = null;
            removeAllViews();
            if (web) framePage(url, b);
            else phone(b);
            return;
        }
        picture.setImageBitmap(b);
        if (web && bar != null && !(url == null ? "" : url).equals(address)) {
            address = url == null ? "" : url;
            bar.setText(Work.shortUrl(address));
            bar.setVisibility(address.isEmpty() ? GONE : VISIBLE);
        }
    }

    boolean livePicture() {
        return picture != null && shown == null;
    }

    // ------------------------------------------------------------------ pictures

    private void page(Work w) {
        File f = w.pictureFile();
        if (f == null) {
            reading(w);
            return;
        }
        // (its address as the browser had it, never the page's own title: that could name any site)
        framePage(w.detail("at"), null);
        load(f, picture);
    }

    /** The whole picture, in its box; over a finished step's page, its address. */
    private void wholePicture(String url, Bitmap b, int kind) {
        LinearLayout col = column(c);
        if (!url.isEmpty()) addBar(col, url, PAPER_DIM, PAPER_BAR);
        picture = new Fit(c, wholeWide, wholeHigh);
        picture.setImageBitmap(b);
        pictureKind = kind;
        col.addView(picture, wrap());
        addView(col, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
    }

    private void framePage(String url, Bitmap b) {
        if (wholeWide > 0) {
            wholePicture(shown == null || url == null ? "" : url, b, Work.WEB);
            return;
        }
        LinearLayout col = column(c);
        col.setBackgroundColor(PAPER);
        address = url == null ? "" : url;
        if (!small) addBar(col, address, PAPER_DIM, PAPER_BAR);
        if (bar != null && address.isEmpty()) bar.setVisibility(GONE);
        picture = new Top(c);
        picture.setImageBitmap(b);
        pictureKind = Work.WEB;
        col.addView(picture, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private void addBar(LinearLayout col, String s, int ink, int fill) {
        bar = single(text(c, Work.shortUrl(s), 12, ink));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(fill);
        bar.setPaddingRelative(dp(c, 14), 0, dp(c, 14), 0);
        col.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 34)));
    }

    /** A page read without a picture, or a search: its words, or the pages it found, each with its site (Work.readable). */
    private void reading(Work w) {
        LinearLayout col = column(c);
        String at = w.detail("url");
        if (!small) addBar(col, at.isEmpty() ? w.words() : at, DIM, 0xFF1C1B19);
        ScrollView sv = new ScrollView(c);
        TextView t = text(c, "", small ? 11 : 14, PLAIN);
        String s = w.readable();
        if (s.length() > 6000) s = s.substring(0, 6000) + "…";
        t.setText(s.isEmpty() ? w.title() : w.isSearch() ? s : onDark(markdown(s, null))); // (titles as they are)
        t.setLinkTextColor(0xFF8AB4F8);
        t.setLineSpacing(0, 1.15f);
        int p = dp(c, small ? 10 : 16);
        t.setPadding(p, p, p, p);
        sv.addView(t);
        col.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        addView(col, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** Formatted text without the colours it has for the theme's own ground: this one is dark in both themes. */
    static CharSequence onDark(CharSequence s) {
        Spannable t = new SpannableStringBuilder(s);
        for (Object o : t.getSpans(0, t.length(), BackgroundColorSpan.class)) t.removeSpan(o);
        for (Object o : t.getSpans(0, t.length(), ForegroundColorSpan.class)) t.removeSpan(o);
        return t;
    }

    /** The phone's screen in a phone's frame, from its top. */
    private void phone(Bitmap b) {
        if (wholeWide > 0) {
            wholePicture("", b, Work.PHONE);
            return;
        }
        FrameLayout wall = new FrameLayout(c) {
            @Override
            protected void onMeasure(int ws, int hs) {
                // as wide as it can be read, but the whole screen where there is the height for it
                int w = MeasureSpec.getSize(ws), h = MeasureSpec.getMode(hs) == MeasureSpec.UNSPECIFIED ? dp(c, 96) : MeasureSpec.getSize(hs);
                Drawable d = picture == null ? null : picture.getDrawable();
                float ratio = d == null || d.getIntrinsicWidth() <= 0 ? 2.1f : d.getIntrinsicHeight() / (float) d.getIntrinsicWidth();
                int top = dp(c, small ? 10 : 14), want = Math.min(dp(c, small ? 112 : 214), w - dp(c, 24));
                if (ratio < 1) want = w - dp(c, 24); // (a wide screen)
                if (h - top > want * ratio) want = Math.min(w - dp(c, 24), Math.round((h - top) / ratio));
                View v = getChildAt(0);
                LayoutParams lp = (LayoutParams) v.getLayoutParams();
                lp.width = want;
                lp.height = h - top;
                lp.topMargin = top;
                super.onMeasure(ws, hs);
            }
        };
        wall.setBackgroundColor(WALL);
        int edge = dp(c, small ? 3 : 5);
        FrameLayout body = new FrameLayout(c);
        body.setPadding(edge, edge, edge, 0);
        body.setBackground(corners(c, 0xFF050505, small ? 16 : 24, small ? 16 : 24, 0, 0));
        picture = new Top(c);
        picture.setImageBitmap(b);
        pictureKind = Work.PHONE;
        picture.setBackground(corners(c, BG, small ? 13 : 19, small ? 13 : 19, 0, 0));
        picture.setClipToOutline(true);
        picture.setContentDescription(c.getString(R.string.work_preview));
        body.addView(picture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        wall.addView(body, new LayoutParams(0, 0, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        addView(wall, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private static final java.util.concurrent.ExecutorService LOADING = java.util.concurrent.Executors.newSingleThreadExecutor();
    /** The last pictures shown: a step drawn again has its own at once. */
    private static final android.util.LruCache<String, Bitmap> LOADED = new android.util.LruCache<>(8);

    /** A kept picture into its place, read off the main thread. */
    static void load(File f, ImageView into) {
        final String path = f.getPath();
        Bitmap had = LOADED.get(path);
        if (had != null) {
            into.setImageBitmap(had);
            return;
        }
        LOADING.execute(() -> {
            final Bitmap b = BitmapFactory.decodeFile(path);
            if (b == null) return;
            LOADED.put(path, b);
            into.post(() -> into.setImageBitmap(b));
        });
    }

    /** Small copies for the step rows' thumbnails (WorkUi.Row): about 2 MB at most, whatever the pictures' size. */
    private static final android.util.LruCache<String, Bitmap> THUMBS = new android.util.LruCache<String, Bitmap>(2 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
            return b.getByteCount();
        }
    };

    /**
     * A kept picture as a thumbnail to fit in this width and height (px), read off the main thread at a fraction of its
     * size (a full screen's picture is megabytes; a row shows it 40 dp high).
     */
    static void loadThumb(File f, ImageView into, int width, int height) {
        final String key = f.getPath() + "@" + width;
        Bitmap had = THUMBS.get(key);
        if (had != null) {
            into.setImageBitmap(had);
            return;
        }
        final String path = f.getPath();
        LOADING.execute(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            if (o.outWidth <= 0) return;
            // about its own size: halved while still at least as big as the thumbnail
            int sample = 1;
            while (o.outWidth / (sample * 2) >= width || o.outHeight / (sample * 2) >= height) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            final Bitmap b = BitmapFactory.decodeFile(path, d);
            if (b == null) return;
            THUMBS.put(key, b);
            into.post(() -> {
                if (key.equals(into.getTag(R.id.thumb_of))) into.setImageBitmap(b);
            });
        });
    }

    /** A whole picture, as big as it can be in a box (dp), in its own shape; until it is there, a phone's screen's. */
    static final class Fit extends ImageView {
        private int wide, high;

        Fit(Context c, int wide, int high) {
            super(c);
            setScaleType(ScaleType.FIT_XY); // (it is measured in the picture's shape: nothing is stretched)
            box(wide, high);
        }

        void box(int wide, int high) {
            this.wide = dp(getContext(), wide);
            this.high = dp(getContext(), high);
            requestLayout();
        }

        @Override
        public void setImageBitmap(Bitmap b) {
            if (b != null) b.setHasMipMap(true); // (many times smaller than it is: its small text stays smooth)
            super.setImageBitmap(b);
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            Drawable d = getDrawable();
            float w = d == null ? 0 : d.getIntrinsicWidth(), h = d == null ? 0 : d.getIntrinsicHeight();
            if (w <= 0 || h <= 0) {
                android.util.DisplayMetrics m = getResources().getDisplayMetrics();
                w = Math.min(m.widthPixels, m.heightPixels);
                h = Math.max(m.widthPixels, m.heightPixels);
            }
            int most = MeasureSpec.getMode(ws) == MeasureSpec.UNSPECIFIED ? wide : Math.min(wide, MeasureSpec.getSize(ws));
            float s = Math.min(most / w, high / h);
            setMeasuredDimension(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)));
        }
    }

    /** A picture as wide as its place, from its top: a page's or a screen's start is where things are. */
    static final class Top extends ImageView {
        Top(Context c) {
            super(c);
            setScaleType(ScaleType.MATRIX);
        }

        private void fit() {
            Drawable d = getDrawable();
            if (d == null || getWidth() == 0 || d.getIntrinsicWidth() <= 0) return;
            float s = getWidth() / (float) d.getIntrinsicWidth();
            Matrix m = new Matrix();
            m.setScale(s, s);
            setImageMatrix(m);
        }

        @Override
        public void setImageBitmap(Bitmap b) {
            super.setImageBitmap(b);
            fit();
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            fit();
        }
    }

    // ------------------------------------------------------------------ text

    private TextView mono(int sp, int color) {
        TextView t = monoText(c, "", sp, color);
        t.setLineSpacing(0, 1.18f);
        t.setTextDirection(TEXT_DIRECTION_LTR);
        t.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        t.setLayoutDirection(LAYOUT_DIRECTION_LTR);
        return t;
    }

    private void into(View v) {
        int side = dp(c, small ? 10 : 16), top = dp(c, small ? 7 : 12);
        v.setPadding(side, top, side, top);
        scroller = new ScrollView(c);
        scroller.setVerticalScrollBarEnabled(!small);
        scroller.setNestedScrollingEnabled(true); // (in a step's panel, inside the chat: it scrolls first)
        scroller.addView(v);
        addView(scroller, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** A command and its output: the output's end, as it comes; failures red, "0 failed" green. */
    private void output(Work w) {
        // (a finished one opened by the user shows from its start: the command, then its first lines)
        boolean end = !tapped && (scroller == null || scroller.getChildCount() == 0
                || scroller.getScrollY() + scroller.getHeight() >= scroller.getChildAt(0).getHeight() - dp(c, 24));
        SpannableStringBuilder b = new SpannableStringBuilder();
        String cmd = w.detail("cmd").trim();
        String[] l = w.detail("out").split("\n", -1);
        int to = l.length;
        while (to > 0 && l[to - 1].trim().isEmpty()) to--;
        int most = most(), from = Math.max(0, to - most);
        if (!cmd.isEmpty() && (!small || to == 0)) {
            b.append("$ ").append(cmd.length() > 700 ? cmd.substring(0, 700) + "…" : cmd);
            b.setSpan(new ForegroundColorSpan(BRIGHT), 0, b.length(), 0);
        }
        for (int i = from; i < to; i++) {
            if (b.length() > 0) b.append('\n');
            int at = b.length();
            String s = l[i].length() > 600 ? l[i].substring(0, 600) + "…" : l[i];
            b.append(s);
            int tone = WorkText.tone(s);
            if (tone != 0) b.setSpan(new ForegroundColorSpan(tone < 0 ? BAD : GOOD), at, b.length(), 0);
        }
        out.setText(b);
        if (end && scroller != null && to > 0) scroller.post(() -> {
            if (scroller != null && scroller.getChildCount() > 0) scroller.scrollTo(0, scroller.getChildAt(0).getHeight());
        });
    }

    private void plain(String s) {
        TextView t = mono(small ? 11 : 13, PLAIN);
        String x = WorkText.plain(s);
        String[] l = x.split("\n", all ? -1 : most() + 1);
        if (!all && l.length > most()) {
            l[l.length - 1] = "…";
            x = String.join("\n", l);
        }
        t.setText(x);
        into(t);
    }

    /**
     * A change, line by line: numbers where they are known, what went in red and what came in green; a new file in the
     * colours of code. While it is written its end is in view, as long as the reader is there.
     */
    private void code(Work w) {
        List<WorkText.Line> l = w.kind == Work.RUN ? WorkText.written(w.detail("content")) : w.change();
        boolean fresh = w.has("content") && !w.has("diff"), tail = !small && !tapped;
        boolean end = tail && (out.length() == 0 || scroller.getScrollY() + scroller.getHeight() >= scroller.getChildAt(0).getHeight() - dp(c, 40));
        boolean first = out.length() == 0;
        int from = 0, most = most();
        if (tail || small && w.running) from = Math.max(0, l.size() - most);
        TextView t = out;
        if (small && !w.running) while (from < l.size() && l.get(from).sign == ' ') from++; // (a tile starts at the change itself)
        if (from == l.size()) from = 0;
        int widest = 0;
        for (WorkText.Line x : l) widest = Math.max(widest, x.n);
        int digits = small || widest == 0 ? 0 : String.valueOf(widest).length();
        float em = t.getPaint().measureText("0");
        SpannableStringBuilder b = new SpannableStringBuilder();
        for (int i = from; i < Math.min(l.size(), from + most); i++) {
            WorkText.Line x = l.get(i);
            if (b.length() > 0) b.append('\n');
            int at = b.length();
            if (x.sign == '@') {
                b.append("⋯");
                b.setSpan(new ForegroundColorSpan(DIM), at, b.length(), 0);
                continue;
            }
            if (digits > 0) {
                b.append(String.format(Locale.ROOT, "%" + digits + "s ", x.n == 0 ? "" : x.n));
                b.setSpan(new ForegroundColorSpan(DIM), at, b.length(), 0);
            }
            int text = b.length();
            String s = x.text.isEmpty() ? " " : x.text.replace("\t", "  ");
            if (!small) b.append(fresh ? " " : x.sign + " ");
            int line = b.length();
            b.append(s);
            if (fresh || x.sign == ' ') {
                for (int[] k : WorkText.colors(s)) b.setSpan(new ForegroundColorSpan(CODE[k[2]]), line + k[0], line + k[1], 0);
            } else {
                b.setSpan(new ForegroundColorSpan(x.sign == '+' ? ADDED_TEXT : TAKEN_TEXT), text, b.length(), 0);
                b.setSpan(new Band(x.sign == '+' ? ADDED : TAKEN), at, b.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (!small) b.setSpan(new LeadingMarginSpan.Standard(0, Math.round(em * (digits == 0 ? 2 : digits + (fresh ? 2 : 3)))), at, b.length(), 0);
        }
        if (l.size() > from + most) b.append("\n…");
        t.setText(b);
        if (end) scroller.post(() -> {
            if (scroller == null || scroller.getChildCount() == 0) return;
            int y = Math.max(0, scroller.getChildAt(0).getHeight() - scroller.getHeight());
            if (first) scroller.scrollTo(0, y);
            else scroller.smoothScrollTo(0, y);
        });
    }

    /** A comment, a text, a number, a word of the language, a tag or a key. */
    private static final int[] CODE = {PLAIN, 0xFF8C867D, 0xFFA8D5A2, 0xFFF0B98A, 0xFFC3A6F5, 0xFF8CC4F0};

    /** A line's colour behind it, across the whole width. */
    private static final class Band implements LineBackgroundSpan {
        private final int color;

        Band(int color) {
            this.color = color;
        }

        @Override
        public void drawBackground(Canvas cv, Paint p, int left, int right, int top, int base, int bottom, CharSequence s,
                                   int start, int end, int line) {
            int was = p.getColor();
            p.setColor(color);
            cv.drawRect(left - 200, top, right + 200, bottom, p);
            p.setColor(was);
        }
    }

    /** A search's hits, each with its file and line, the words found marked in it. */
    private void search(Work w) {
        LinearLayout col = column(c);
        List<String[]> found = WorkText.hits(w.detail("out"), small ? 3 : all ? 100_000 : 40);
        // (all of them a hundred at a time: thousands of cards at once held the screen up)
        List<String[]> hits = all && found.size() > hitsShown ? found.subList(0, hitsShown) : found;
        java.util.regex.Pattern find = WorkText.words(w.detail("find"));
        for (String[] h : hits) {
            LinearLayout card = column(c);
            card.setBackground(rounded(c, 0xFF1D1B19, small ? 8 : 12));
            card.setPadding(dp(c, small ? 8 : 12), dp(c, small ? 5 : 8), dp(c, small ? 8 : 12), dp(c, small ? 5 : 8));
            if (!h[0].isEmpty()) {
                TextView where = single(text(c, h[0] + (small ? "" : " · " + h[1]), small ? 10 : 12, 0xFFA39D93));
                where.setEllipsize(android.text.TextUtils.TruncateAt.START);
                card.addView(where);
            }
            TextView t = mono(small ? 11 : 13, BRIGHT);
            t.setMaxLines(small ? 1 : 3);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            String s = h[2].length() > 400 ? h[2].substring(0, 400) + "…" : h[2];
            SpannableStringBuilder b = new SpannableStringBuilder(s);
            if (find != null) {
                java.util.regex.Matcher m = find.matcher(s);
                for (int n = 0; n < 8 && m.find(); n++) {
                    if (m.end() == m.start()) break;
                    b.setSpan(new BackgroundColorSpan(0xFF5A4510), m.start(), m.end(), 0);
                    b.setSpan(new ForegroundColorSpan(0xFFFFE28A), m.start(), m.end(), 0);
                }
            }
            t.setText(b);
            card.addView(t);
            LinearLayout.LayoutParams p = full();
            p.bottomMargin = dp(c, small ? 5 : 8);
            col.addView(card, p);
        }
        if (hits.size() < found.size()) {
            TextView more = text(c, c.getString(R.string.files_show_more, found.size() - hits.size()), 13, 0xFF8AB4F8);
            more.setGravity(Gravity.CENTER_VERTICAL);
            more.setMinHeight(dp(c, 44));
            more.setPaddingRelative(dp(c, 4), 0, dp(c, 4), 0);
            more.setOnClickListener(v -> {
                hitsShown += 100;
                int y = scroller == null ? 0 : scroller.getScrollY();
                removeAllViews();
                search(w);
                if (scroller != null) scroller.post(() -> scroller.scrollTo(0, y));
            });
            col.addView(more, full());
        }
        if (hits.isEmpty()) {
            TextView t = mono(small ? 11 : 13, PLAIN);
            t.setText(w.running || w.sub.isEmpty() ? (w.has("cmd") ? "$ " + w.detail("cmd") : w.title()) : w.sub);
            col.addView(t);
        }
        into(col);
        int side = dp(c, small ? 8 : 14);
        col.setPadding(side, side, side, side);
    }
}
