package app.buddy.assistant;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * A picture of a chat (one the user attached, or an agent's in its reply), shown in Buddy rather than through
 * Android's "Open with": fitted to the screen on black, pinch or double-tap to zoom, drag to look around once zoomed,
 * Back or a swipe down to close. Its bar: Share, Save to Downloads, and Open in another app (Android's chooser, on
 * purpose only). The picture is read from its content address and decoded no bigger than the screen needs (a 50 MP
 * photo would not fit in memory whole), off the main thread; nothing is written anywhere (an incognito chat's
 * picture leaves nothing behind). A GIF or animated WebP plays.
 */
public class PictureActivity extends Screen {
    static final String EXTRA_URI = "uri", EXTRA_NAME = "name";

    /** Shows the chat's attachment id (a picture). From the bubble (not an activity): in a task of its own. */
    static void open(Context c, String id) {
        Intent i = new Intent(c, PictureActivity.class)
                .putExtra(EXTRA_URI, FilesProvider.attachmentUri(id).toString())
                .putExtra(EXTRA_NAME, Attachments.name(id));
        if (!(c instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    /** A step's kept picture (the phone or the page after it). */
    static void openStep(Context c, String shot, String name) {
        Intent i = new Intent(c, PictureActivity.class)
                .putExtra(EXTRA_URI, FilesProvider.stepUri(shot).toString())
                .putExtra(EXTRA_NAME, name);
        if (!(c instanceof android.app.Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    private Uri uri;
    private String name;
    private Zoom zoom;
    private LinearLayout bar;
    private View back;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(0x00000000);
        w.setNavigationBarColor(0x00000000);
        w.getDecorView().setSystemUiVisibility(0); // (light icons on black, whatever Buddy's theme)
        String u = getIntent().getStringExtra(EXTRA_URI);
        if (u == null) {
            finish();
            return;
        }
        uri = Uri.parse(u);
        name = getIntent().getStringExtra(EXTRA_NAME);
        if (name == null) name = "";

        FrameLayout root = new FrameLayout(this);
        back = new View(this);
        back.setBackgroundColor(0xFF000000);
        root.addView(back, new FrameLayout.LayoutParams(-1, -1));
        zoom = new Zoom(this);
        root.addView(zoom, new FrameLayout.LayoutParams(-1, -1));
        ProgressBar wait = spinner(this, 28);
        FrameLayout.LayoutParams wp = new FrameLayout.LayoutParams(dp(this, 28), dp(this, 28), Gravity.CENTER);
        root.addView(wait, wp);

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xB3000000, 0x00000000}));
        bar.setPaddingRelative(dp(this, 4), 0, dp(this, 4), dp(this, 12));
        bar.addView(button(R.drawable.ms_arrow_back, getString(R.string.chat_back), v -> finish()));
        TextView title = single(text(this, name, 16, 0xFFFFFFFF));
        title.setPaddingRelative(dp(this, 4), 0, dp(this, 8), 0);
        bar.addView(title, weight1());
        bar.addView(button(R.drawable.ms_share, getString(R.string.signin_share), v -> share()));
        bar.addView(button(R.drawable.ms_download, getString(R.string.files_save), v -> save()));
        bar.addView(button(R.drawable.ms_open_in_new, getString(R.string.picture_open_other), v -> openOther()));
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        // (drawn under the status bar: the bar keeps its buttons below it, and clear of a cut-out at the side)
        root.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bar.setPadding(dp(this, 4) + s.left, s.top + dp(this, 4), dp(this, 4) + s.right, dp(this, 12));
            return in;
        });
        setContentView(root);

        DisplayMetrics m = getResources().getDisplayMetrics();
        final int sw = Math.max(m.widthPixels, m.heightPixels), sh = Math.min(m.widthPixels, m.heightPixels);
        final Context app = getApplicationContext();
        new Thread(() -> {
            Drawable d = null;
            try {
                ImageDecoder.Source src = ImageDecoder.createSource(app.getContentResolver(), uri);
                d = ImageDecoder.decodeDrawable(src, (dec, info, s) -> {
                    // no bigger than the screen needs, either way round: halved while it stays at least that big
                    int iw = info.getSize().getWidth(), ih = info.getSize().getHeight(), n = 1;
                    int big = Math.max(iw, ih), small = Math.min(iw, ih);
                    while (big / (n * 2) >= sw && small / (n * 2) >= sh) n *= 2;
                    if (n > 1) dec.setTargetSampleSize(n);
                });
            } catch (Throwable e) { // (not a picture after all, or too big even so)
                d = null;
            }
            final Drawable got = d;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                wait.setVisibility(View.GONE);
                if (got == null) {
                    Toast.makeText(this, R.string.picture_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                zoom.set(got);
                if (got instanceof Animatable) ((Animatable) got).start();
            });
        }, "picture").start();
    }

    private ImageButton button(int icon, String what, View.OnClickListener l) {
        ImageButton b = iconButton(this, icon, what, 0xFFFFFFFF);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        return b;
    }

    private String type() {
        String t = getContentResolver().getType(uri);
        return t == null ? "image/*" : t;
    }

    private void share() {
        Intent send = new Intent(Intent.ACTION_SEND).setType(type()).putExtra(Intent.EXTRA_STREAM, FilesProvider.shared(uri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(name, uri)); // (the chooser's preview, and the read grant, go by it)
        startActivity(Intent.createChooser(send, null));
    }

    private void openOther() {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.chat_no_app_for_file, name), Toast.LENGTH_SHORT).show();
        }
    }

    /** A copy in Downloads/Buddy, as Save to Downloads on the Files screen makes (only when the user asks). */
    private void save() {
        final Context app = getApplicationContext();
        final String n = name.isEmpty() ? "picture" : name;
        new Thread(() -> {
            String said;
            try {
                Uri u = PhoneTools.toDownloads(app, app.getContentResolver().openInputStream(uri), n, null);
                said = u == null ? app.getString(R.string.files_save_failed, n, "") : app.getString(R.string.backup_made, n);
            } catch (Exception e) {
                said = app.getString(R.string.files_save_failed, n, String.valueOf(e.getMessage()));
            }
            final String s = said;
            runOnUiThread(() -> Toast.makeText(app, s, Toast.LENGTH_LONG).show());
        }, "picture-save").start();
    }

    /** Dragged down this far (of the screen's height) at the fitted size, it closes. */
    private static final float CLOSE_AT = 0.18f;

    /**
     * The picture, fitted, zoomed and moved by touch. A tap shows or hides the bar; at the fitted size a drag down
     * pulls it away (the black fades), and far enough closes the screen.
     */
    private final class Zoom extends View {
        private Drawable pic;
        private float fit = 1, scale = 1, tx, ty, pull;
        private boolean pulling;
        private final ScaleGestureDetector pinch;
        private final GestureDetector touch;

        Zoom(Context c) {
            super(c);
            pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                    return true;
                }
            });
            touch = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(MotionEvent e) {
                    return true;
                }

                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                    bar.animate().alpha(bar.getAlpha() > 0.5f ? 0f : 1f).setDuration(150)
                            .withEndAction(() -> bar.setVisibility(bar.getAlpha() < 0.5f ? View.INVISIBLE : View.VISIBLE));
                    bar.setVisibility(View.VISIBLE);
                    return true;
                }

                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    if (pic == null) return true;
                    if (scale > fit * 1.05f) reset();
                    else zoomBy(2.5f, e.getX(), e.getY());
                    return true;
                }

                @Override
                public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                    if (pic == null || pinch.isInProgress()) return true;
                    if (scale <= fit * 1.01f && (pulling || Math.abs(dy) > Math.abs(dx))) { // (down to close)
                        pulling = true;
                        pull = Math.max(0, pull - dy);
                        back.setAlpha(1 - Math.min(0.8f, pull / (getHeight() * 0.6f)));
                        invalidate();
                        return true;
                    }
                    tx -= dx;
                    ty -= dy;
                    clamp();
                    invalidate();
                    return true;
                }
            });
            setContentDescription(name);
        }

        @Override
        public boolean verifyDrawable(Drawable who) {
            return who == pic || super.verifyDrawable(who);
        }

        void set(Drawable d) {
            pic = d;
            d.setBounds(0, 0, Math.max(1, d.getIntrinsicWidth()), Math.max(1, d.getIntrinsicHeight()));
            d.setCallback(this); // (an animated one asks to be drawn again)
            reset();
        }

        private void reset() {
            if (pic == null || getWidth() == 0) return;
            float w = pic.getBounds().width(), h = pic.getBounds().height();
            fit = Math.min(getWidth() / w, getHeight() / h);
            scale = fit;
            tx = (getWidth() - w * scale) / 2;
            ty = (getHeight() - h * scale) / 2;
            invalidate();
        }

        private void zoomBy(float f, float x, float y) {
            float to = Math.max(fit, Math.min(fit * 6, scale * f));
            f = to / scale;
            tx = x - (x - tx) * f;
            ty = y - (y - ty) * f;
            scale = to;
            clamp();
            invalidate();
        }

        /** No black beside it where the picture could be: centred while smaller than the screen, edges kept out. */
        private void clamp() {
            float w = pic.getBounds().width() * scale, h = pic.getBounds().height() * scale;
            tx = w <= getWidth() ? (getWidth() - w) / 2 : Math.min(0, Math.max(getWidth() - w, tx));
            ty = h <= getHeight() ? (getHeight() - h) / 2 : Math.min(0, Math.max(getHeight() - h, ty));
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            reset();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            pinch.onTouchEvent(e);
            touch.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                if (pulling && pull > getHeight() * CLOSE_AT && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    finish();
                    overridePendingTransition(0, android.R.anim.fade_out);
                    return true;
                }
                pulling = false;
                pull = 0;
                back.setAlpha(1);
                invalidate();
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            if (pic == null) return;
            c.save();
            c.translate(tx, ty + pull);
            c.scale(scale, scale);
            pic.draw(c);
            c.restore();
        }
    }
}
