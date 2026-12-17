package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/**
 * Version-aware helpers so the app runs on Android 7.0 (API 24) and up.
 *
 * <p>Core-library classes (java.time, java.nio.file, java.util.Base64, ...) are handled by
 * desugaring. The Android-framework differences that only appear at runtime on older devices
 * (window metrics, window insets, image decoders, vibration effects, notification channels)
 * are handled here behind {@code Build.VERSION.SDK_INT} checks.
 */
final class Compat {
    private Compat() { }

    /** Builder that works on all API levels: channel constructor on >=26, plain builder on <26. */
    static Notification.Builder builder(Context ctx, String channelId) {
        if (Build.VERSION.SDK_INT >= 26) {
            return new Notification.Builder(ctx, channelId);
        }
        return new Notification.Builder(ctx);
    }

    /** Attach an iconless action with a label, at every API level (addAction(int,title,intent) is API 16+). */
    static void addAction(Notification.Builder b, CharSequence title, android.app.PendingIntent intent) {
        b.addAction(0, title, intent);
    }

    /** Create a notification channel if the platform supports it (API 26+). */
    static void ensureChannel(Context ctx, String id, String name, String desc) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription(desc);
                ch.setSound(null, null);
                ch.enableVibration(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    /** Vibrate for the given duration, falling back to the legacy call on API <26. */
    static void vibrateMs(Context ctx, long ms) {
        if (ctx == null) return;
        android.os.Vibrator v = (android.os.Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            try { v.vibrate(android.os.VibrationEffect.createOneShot(ms, android.os.VibrationEffect.DEFAULT_AMPLITUDE)); } catch (Exception ignored) { }
        } else {
            try { v.vibrate(ms); } catch (Exception ignored) { }
        }
    }

    /** Vibrate the "nudge" waveform, using the legacy call on API <26 where VibrationEffect is absent. */
    static void nudge(Context ctx) {
        if (ctx == null) return;
        android.os.Vibrator v = (android.os.Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            try { v.vibrate(android.os.VibrationEffect.createWaveform(new long[]{0, 60, 80, 60}, -1)); } catch (Exception ignored) { }
        } else {
            try { v.vibrate(200); } catch (Exception ignored) { }
        }
    }

    /** The whole physical screen in pixels, at every API level. */
    static Rect screenBounds(WindowManager wm) {
        if (wm == null) return new Rect();
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Rect r = wm.getCurrentWindowMetrics().getBounds();
                if (r != null) return r;
            } catch (Exception ignored) { }
        }
        return realMetrics(wm);
    }

    /**
     * The area the app can actually draw into: the screen minus the navigation bar, status bar
     * and display cutout. This is what {@code getCurrentWindowMetrics()} reports on 30+; below
     * that, the app-available area measured by the display.
     */
    static Rect usableBounds(WindowManager wm) {
        if (wm == null) return new Rect();
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
                Rect out = new Rect(m.getBounds());
                android.graphics.Insets in = m.getWindowInsets().getInsetsIgnoringVisibility(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                out.left += in.left;
                out.top += in.top;
                out.right -= in.right;
                out.bottom -= in.bottom;
                return out;
            } catch (Exception ignored) { }
        }
        DisplayMetrics dm = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getMetrics(dm); // full display pixels (API < 30 lacks getCurrentWindowMetrics)
        } catch (Exception ignored) { }
        // Note: On API < 30, getMetrics() returns total display pixels, not guaranteed app-available area.
        // Returns full display size; callers needing insets should target API 30+ where getCurrentWindowMetrics() is available.
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    /** True when the navigation bar takes up to the given threshold (i.e. 3-button nav, not gestures). */
    static boolean navButtons(WindowManager wm, int threshold) {
        if (wm == null) return false;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.graphics.Insets nav = wm.getCurrentWindowMetrics().getWindowInsets()
                        .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars());
                return Math.max(nav.bottom, Math.max(nav.left, nav.right)) >= threshold;
            } catch (Exception ignored) { }
        }
        // Pre-30: if the app area is shorter than the real screen, a navigation bar is shown.
        try {
            android.view.Display d = wm.getDefaultDisplay();
            DisplayMetrics real = new DisplayMetrics(), app = new DisplayMetrics();
            d.getRealMetrics(real);
            d.getMetrics(app);
            int bar = real.heightPixels - app.heightPixels;
            if (bar <= 0) bar = real.widthPixels - app.widthPixels;
            return bar >= threshold;
        } catch (Exception ignored) { }
        return false;
    }

    /**
     * How far the system keeps from the left/right screen edges for edge gestures: the width of the
     * gesture inset at the widest of the two sides. Zero below API 30 — accessibility overlays
     * never reach under the system bars there, so the edges are free.
     */
    static int gestureEdge(WindowManager wm) {
        if (wm == null) return 0;
        if (Build.VERSION.SDK_INT < 30) return 0;
        try {
            android.graphics.Insets e = wm.getCurrentWindowMetrics().getWindowInsets()
                    .getInsets(android.view.WindowInsets.Type.systemGestures());
            return Math.max(e.left, e.right);
        } catch (Exception ignored) { }
        return 0;
    }

    /**
     * Decode an image URI into a bitmap that fits in a {@code box}-sided square. On 29+ this uses
     * ImageDecoder with the software allocator (readable pixels); below that it down-samples with
     * BitmapFactory. Returns {@code null} when the image can't be read.
     *
     * The source aspect ratio is preserved: a single scale factor is computed from
     * {@code info.getSize()} and applied to both dimensions.
     */
    static Bitmap decodeBitmapScaled(Context ctx, android.net.Uri uri, int box) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return android.graphics.ImageDecoder.decodeBitmap(
                        android.graphics.ImageDecoder.createSource(ctx.getContentResolver(), uri),
                        (d, info, src) -> {
                            android.util.Size s = info.getSize();
                            float scale = Math.min((float) box / s.getWidth(),
                                                   (float) box / s.getHeight());
                            d.setTargetSize((int) (s.getWidth() * scale),
                                            (int) (s.getHeight() * scale));
                            d.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
            } catch (Exception ignored) { }
        }
        try {
            InputStream in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                in.close();
                in = ctx.getContentResolver().openInputStream(uri);
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, o);
                in.close();
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= box) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                in = ctx.getContentResolver().openInputStream(uri);
                if (in == null) return null;
                Bitmap bmp = BitmapFactory.decodeStream(in, null, o);
                if (bmp == null) return null;
                // Clamp largest dimension to box proportionally after power-of-two sampling.
                if (Math.max(bmp.getWidth(), bmp.getHeight()) > box) {
                    float scale = (float) box / Math.max(bmp.getWidth(), bmp.getHeight());
                    Bitmap resized = Bitmap.createScaledBitmap(bmp,
                            Math.max(1, (int) (bmp.getWidth() * scale)),
                            Math.max(1, (int) (bmp.getHeight() * scale)), false);
                    if (resized != bmp) bmp.recycle();
                    bmp = resized;
                }
                int orientation = android.media.ExifInterface.ORIENTATION_NORMAL;
                try (InputStream exifIn = ctx.getContentResolver().openInputStream(uri)) {
                    if (exifIn != null) {
                        orientation = new android.media.ExifInterface(exifIn).getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION,
                                android.media.ExifInterface.ORIENTATION_NORMAL);
                    }
                } catch (Exception ignored) { }
                android.graphics.Matrix m = new android.graphics.Matrix();
                switch (orientation) {
                    case android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.setScale(-1, 1); break;
                    case android.media.ExifInterface.ORIENTATION_ROTATE_180: m.setRotate(180); break;
                    case android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL: m.setScale(1, -1); break;
                    case android.media.ExifInterface.ORIENTATION_TRANSPOSE: m.setRotate(90); m.postScale(-1, 1); break;
                    case android.media.ExifInterface.ORIENTATION_ROTATE_90: m.setRotate(90); break;
                    case android.media.ExifInterface.ORIENTATION_TRANSVERSE: m.setRotate(270); m.postScale(-1, 1); break;
                    case android.media.ExifInterface.ORIENTATION_ROTATE_270: m.setRotate(270); break;
                    default: return bmp;
                }
                Bitmap transformed = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                if (transformed != bmp) bmp.recycle();
                return transformed;
            } finally {
                try { in.close(); } catch (Exception ignored) { }
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static Rect realMetrics(WindowManager wm) {
        DisplayMetrics dm = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Exception ignored) { }
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    /** Shrink a decoded bitmap so its largest dimension fits {@code box} (a scaled copy, recycling the original). */
    private static Bitmap clampToBox(Bitmap bmp, int box) {
        if (bmp == null) return null;
        if (Math.max(bmp.getWidth(), bmp.getHeight()) <= box) return bmp;
        float scale = (float) box / Math.max(bmp.getWidth(), bmp.getHeight());
        Bitmap resized = Bitmap.createScaledBitmap(bmp,
                Math.max(1, (int) (bmp.getWidth() * scale)),
                Math.max(1, (int) (bmp.getHeight() * scale)), false);
        if (resized != bmp) bmp.recycle();
        return resized;
    }

    /** How far to down-sample a {@code width}x{@code height} image so it fits {@code box} (power of two, as decodeBitmapScaled). */
    private static int sampleFor(int width, int height, int box) {
        int sample = 1;
        while (Math.max(width, height) / (sample * 2) >= box) sample *= 2;
        return sample;
    }

    /** Bounded file decode for the API <29 fallback: header first, then the smallest sample that fits {@code box}. */
    private static Bitmap decodeFileBounded(File file, int box) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight, box);
        return clampToBox(BitmapFactory.decodeFile(file.getAbsolutePath(), o), box);
    }

    /** Bounded URI decode for the API <29 fallback: header first, then the smallest sample that fits {@code box}. */
    private static Bitmap decodeUriBounded(Context ctx, android.net.Uri uri, int box) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight, box);
            Bitmap bmp;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, o);
            }
            return clampToBox(bmp, box);
        } catch (Exception e) {
            return null;
        }
    }

    /** Decode a file into a drawable, falling back to BitmapFactory on API <29. */
    static android.graphics.drawable.Drawable decodeDrawableSafe(Context ctx, File file) {
        if (ctx == null || file == null || !file.exists()) return null;
        // Security: prevent path traversal by ensuring the resolved path is within
        // trusted app directories (external files dir or internal files dir).
        try {
            String canonical = file.getCanonicalPath();
            String trustedBase = ctx.getExternalFilesDir(null) != null
                    ? ctx.getExternalFilesDir(null).getAbsolutePath()
                    : ctx.getFilesDir().getAbsolutePath();
            if (!canonical.startsWith(trustedBase)) return null;
        } catch (IOException ignored) {
            // If the path cannot be canonicalized, treat it as unsafe
            return null;
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return android.graphics.ImageDecoder.decodeDrawable(
                        android.graphics.ImageDecoder.createSource(file),
                        (dec, info, src) -> dec.setTargetSize(256, 256));
            } catch (Exception ignored) { }
            try {
                return new android.graphics.drawable.BitmapDrawable(ctx.getResources(),
                        android.graphics.ImageDecoder.decodeBitmap(
                                android.graphics.ImageDecoder.createSource(file),
                                (d, info, src) -> {
                                    android.util.Size s = info.getSize();
                                    float scale = Math.min(1f, Math.min((float) 256 / s.getWidth(),
                                                                           (float) 256 / s.getHeight()));
                                    if (scale < 1f) d.setTargetSize(Math.max(1, (int) (s.getWidth() * scale)),
                                                                    Math.max(1, (int) (s.getHeight() * scale)));
                                }));
            } catch (Exception ignored) { }
        }
        Bitmap bmp = decodeFileBounded(file, 256);
        if (bmp == null) return null;
        return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bmp);
    }

    /** Decode a content/file URI into a drawable, falling back to BitmapFactory on API <29. */
    static android.graphics.drawable.Drawable decodeDrawableSafe(Context ctx, android.net.Uri source) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return android.graphics.ImageDecoder.decodeDrawable(
                        android.graphics.ImageDecoder.createSource(ctx.getContentResolver(), source),
                        (dec, info, src) -> dec.setTargetSize(256, 256));
            } catch (Exception ignored) { }
            try {
                return new android.graphics.drawable.BitmapDrawable(ctx.getResources(),
                        android.graphics.ImageDecoder.decodeBitmap(
                                android.graphics.ImageDecoder.createSource(ctx.getContentResolver(), source),
                                (d, info, src) -> {
                                    android.util.Size s = info.getSize();
                                    float scale = Math.min(1f, Math.min((float) 256 / s.getWidth(),
                                                                           (float) 256 / s.getHeight()));
                                    if (scale < 1f) d.setTargetSize(Math.max(1, (int) (s.getWidth() * scale)),
                                                                    Math.max(1, (int) (s.getHeight() * scale)));
                                }));
            } catch (Exception ignored) { }
        }
        Bitmap bmp = decodeUriBounded(ctx, source, 256);
        if (bmp == null) return null;
        return new android.graphics.drawable.BitmapDrawable(ctx.getResources(), bmp);
    }
}
