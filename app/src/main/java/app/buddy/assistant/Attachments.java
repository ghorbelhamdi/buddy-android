package app.buddy.assistant;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Photos and files attached to chat messages. They live in the app's own storage; the helper in Buddy's Linux
 * fetches them over the local server (GET /file/&lt;id&gt;) right before the agent runs.
 */
final class Attachments {
    static final long MAX_BYTES = 25L * 1024 * 1024;
    private static final int MAX_SIDE = 2048;

    private Attachments() {
    }

    /** Past MAX_BYTES: a share to a chat with Linux tools can still send it there (LinuxFiles). */
    static final class TooLarge extends IOException {
        TooLarge(String message) {
            super(message);
        }
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "attachments");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9._-]{1,120}") && !id.contains("..");
    }

    /** The stored file for an id, or null if the id isn't valid. */
    static File file(Context c, String id) {
        return validId(id) ? new File(dir(c), id) : null;
    }

    /** "a1b2c3d4_receipt.pdf" → "receipt.pdf". */
    static String name(String id) {
        int u = id.indexOf('_');
        return u >= 0 ? id.substring(u + 1) : id;
    }

    static boolean isImage(String id) {
        String n = id.toLowerCase(Locale.ROOT);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".gif");
    }

    /** Copies what the user picked into Buddy's storage; photos are scaled to 2048px and turned upright. Returns the id. */
    static String importUri(Context c, Uri uri) throws IOException {
        String type = c.getContentResolver().getType(uri);
        String name = displayName(c, uri);
        if (name == null || name.isEmpty()) name = type != null && type.startsWith("image/") ? "photo.jpg" : "file";
        boolean photo = type != null && type.startsWith("image/") && !type.contains("gif") && !type.contains("svg");
        String base = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (photo) base = base.replaceAll("\\.[A-Za-z0-9]{1,5}$", "") + ".jpg";
        if (base.length() > 60) base = base.substring(base.length() - 60);
        byte[] r = new byte[4];
        new SecureRandom().nextBytes(r);
        String id = String.format("%02x%02x%02x%02x_", r[0], r[1], r[2], r[3]) + base;
        File out = new File(dir(c), id);
        if (photo && savePhoto(c, uri, out)) return id;
        try (InputStream in = c.getContentResolver().openInputStream(uri); OutputStream o = new FileOutputStream(out)) {
            if (in == null) throw new IOException(c.getString(R.string.attach_cant_open, name));
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_BYTES) throw new TooLarge(c.getString(R.string.attach_too_large, name));
                o.write(buf, 0, n);
            }
        } catch (IOException e) {
            out.delete();
            throw e;
        }
        return id;
    }

    /** Copies a picture an agent's reply names (see ChatHub.pictures) into Buddy's storage. Returns the id. */
    static String importFile(Context c, File f) throws IOException {
        String base = f.getName().replaceAll("[^A-Za-z0-9._-]", "_");
        if (base.length() > 60) base = base.substring(base.length() - 60);
        byte[] r = new byte[4];
        new SecureRandom().nextBytes(r);
        String id = String.format("%02x%02x%02x%02x_", r[0], r[1], r[2], r[3]) + base;
        File out = new File(dir(c), id);
        try (InputStream in = new java.io.FileInputStream(f); OutputStream o = new FileOutputStream(out)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        } catch (IOException e) {
            out.delete();
            throw e;
        }
        return id;
    }

    private static boolean savePhoto(Context c, Uri uri, File out) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0) return false;
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                b = BitmapFactory.decodeStream(in, null, o);
            }
            if (b == null) return false;
            int rotate = 0;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                int or = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                rotate = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                        : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            } catch (Exception ignored) {
            }
            float scale = Math.min(1f, (float) MAX_SIDE / Math.max(b.getWidth(), b.getHeight()));
            if (rotate != 0 || scale < 1f) {
                Matrix m = new Matrix();
                m.postScale(scale, scale);
                m.postRotate(rotate);
                Bitmap t = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
                if (t != b) b.recycle();
                b = t;
            }
            try (OutputStream os = new FileOutputStream(out)) {
                b.compress(Bitmap.CompressFormat.JPEG, 88, os);
            }
            b.recycle();
            return true;
        } catch (Exception e) {
            out.delete();
            return false;
        }
    }

    private static String displayName(Context c, Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) {
        }
        String p = uri.getLastPathSegment();
        return p == null ? null : p.substring(p.lastIndexOf('/') + 1);
    }

    /** A small bitmap for previews. */
    static Bitmap thumb(Context c, String id, int px) {
        File f = file(c, id);
        if (f == null || !f.exists()) return null;
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), b);
        int s = 1;
        while (Math.min(b.outWidth, b.outHeight) / (s * 2) >= px) s *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = s;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /** Plays an animated GIF in iv at the size of its still (from thumb), only while iv is in a window; keeps the still otherwise. */
    static void playGif(Context c, String id, android.widget.ImageView iv, Bitmap still) {
        File f = file(c, id);
        if (still == null || f == null || !id.toLowerCase(Locale.ROOT).endsWith(".gif")) return;
        final int w = still.getWidth(), h = still.getHeight();
        try {
            android.graphics.drawable.Drawable d = android.graphics.ImageDecoder.decodeDrawable(
                    android.graphics.ImageDecoder.createSource(f), (dec, info, src) -> dec.setTargetSize(w, h));
            if (!(d instanceof android.graphics.drawable.AnimatedImageDrawable)) return;
            final android.graphics.drawable.AnimatedImageDrawable a = (android.graphics.drawable.AnimatedImageDrawable) d;
            iv.setImageDrawable(a);
            a.start();
            iv.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(android.view.View v) {
                    a.start();
                }

                @Override
                public void onViewDetachedFromWindow(android.view.View v) {
                    a.stop();
                }
            });
        } catch (Exception ignored) { // not readable as a GIF: the still stays
        }
    }

    /**
     * A photo thumbnail (rounded) or a file chip; open: a tap. In the thread a picture is sideDp wide and as tall as it
     * is, up to maxHeightDp, and a chip has the user's colour; in the message box's tray both are smaller, the chip
     * outlined. A picture that can't be read is a tile that still opens.
     */
    static android.view.View view(Context c, String id, boolean inThread, int sideDp, int maxHeightDp, int cornerDp,
                                  Runnable open) {
        android.view.View v;
        if (isImage(id)) {
            android.widget.ImageView iv = new android.widget.ImageView(c);
            int side = Ui.dp(c, sideDp);
            Bitmap b = thumb(c, id, side);
            if (b != null) iv.setImageBitmap(b);
            else iv.setBackground(Ui.rounded(c, Ui.CARD2, 14));
            if (inThread) playGif(c, id, iv, b);
            iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            iv.setClipToOutline(true);
            final int radius = Ui.dp(c, cornerDp);
            iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(android.view.View view, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            int h = side;
            if (inThread && b != null && b.getWidth() > 0) h = Math.min(Ui.dp(c, maxHeightDp), side * b.getHeight() / b.getWidth());
            iv.setLayoutParams(new android.widget.LinearLayout.LayoutParams(side, h));
            v = iv;
        } else {
            android.widget.LinearLayout chip = Ui.row(c);
            chip.setPaddingRelative(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
            chip.setBackground(inThread ? Ui.corners(c, Ui.USER, 16, 16, 6, 16) : Ui.outlined(c, Ui.CARD, 14, Ui.OUTLINE, 1));
            chip.addView(Ui.icon(c, R.drawable.ms_description, inThread ? Ui.TEXT : Ui.ACCENT_TEXT, 20));
            android.widget.TextView t = Ui.single(Ui.text(c, name(id), 14, Ui.TEXT));
            t.setMaxWidth(Ui.dp(c, 200));
            t.setPaddingRelative(Ui.dp(c, 8), 0, inThread ? 0 : Ui.dp(c, 18), 0);
            chip.addView(t);
            chip.setMinimumHeight(Ui.dp(c, inThread ? 0 : 64));
            v = chip;
        }
        v.setOnClickListener(x -> open.run());
        return v;
    }

    /** An app to install. Only the full Buddy may hand one to Android's installer, which closes without a word for another. */
    static boolean isApk(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk");
    }

    /**
     * Is this APK in the phone's Downloads/Buddy, or a folder in there? Told by its size: a second file of the same name gets another name there,
     * and an attachment's name has lost its spaces. Android shows Buddy only the files Buddy saved, which is what counts.
     */
    private static boolean inDownloads(Context c, File f) {
        if (f == null || !f.isFile()) return false;
        try (Cursor q = c.getContentResolver().query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                new String[]{OpenableColumns.DISPLAY_NAME}, "relative_path LIKE ? AND _size = ? AND is_pending = 0",
                new String[]{"Download/Buddy/%", String.valueOf(f.length())}, null)) {
            while (q != null && q.moveToNext()) if (isApk(String.valueOf(q.getString(0)))) return true;
        } catch (Exception ignored) { // (not told: the sheet offers to save it)
        }
        return false;
    }

    /**
     * What a tap on an APK shows in an app that may not install: where to install it from, and a button that goes there,
     * or one that saves it there first (an agent's is there already, one the user attached is only in Buddy).
     */
    static void apkSheet(android.app.Activity a, String name, File f, Runnable save) {
        boolean there = inDownloads(a, f);
        Ui.messageSheet(a, name, a.getString(R.string.files_apk_install),
                a.getString(there ? R.string.files_show_downloads : R.string.files_save), false, there ? () -> showDownloads(a) : save);
    }

    /** The phone's own files app at Downloads/Buddy; Android's Downloads when it doesn't open folders for others. */
    private static void showDownloads(android.app.Activity a) {
        Uri folder = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/Buddy");
        android.content.Intent[] ways = {
                new android.content.Intent(android.content.Intent.ACTION_VIEW)
                        .setDataAndType(folder, android.provider.DocumentsContract.Document.MIME_TYPE_DIR),
                new android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)};
        for (android.content.Intent i : ways) {
            try {
                a.startActivity(i);
                return;
            } catch (Exception ignored) { // (no such app, or not for others: the next way)
            }
        }
        android.widget.Toast.makeText(a, R.string.chat_no_app_for_action, android.widget.Toast.LENGTH_LONG).show();
    }

    /** Save to Downloads on an attachment, as on the Files screen. */
    private static void saveToDownloads(Context c, String id) {
        final Context app = c.getApplicationContext();
        final String n = name(id);
        new Thread(() -> {
            String said;
            try {
                Uri u = PhoneTools.toDownloads(app, new java.io.FileInputStream(file(app, id)), n, null);
                said = u == null ? app.getString(R.string.files_save_failed, n, "") : app.getString(R.string.backup_made, n);
            } catch (Exception e) {
                said = app.getString(R.string.files_save_failed, n, String.valueOf(e.getMessage()));
            }
            final String s = said;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> android.widget.Toast.makeText(app, s, android.widget.Toast.LENGTH_LONG).show());
        }, "attachment-save").start();
    }

    /** A picture opens in Buddy's own viewer (PictureActivity); another file in the app the user picks for it. */
    static void open(Context c, String id) {
        if (isImage(id)) {
            PictureActivity.open(c, id);
            return;
        }
        if (!Edition.FULL && isApk(id)) {
            if (c instanceof android.app.Activity) {
                apkSheet((android.app.Activity) c, name(id), file(c, id), () -> saveToDownloads(c, id));
            } else {
                android.widget.Toast.makeText(c, R.string.files_apk_install, android.widget.Toast.LENGTH_LONG).show();
            }
            return;
        }
        Uri u = FilesProvider.attachmentUri(id);
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(u, c.getContentResolver().getType(u))
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!(c instanceof android.app.Activity)) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); // (the bubble)
        try {
            c.startActivity(i);
        } catch (Exception e) {
            android.widget.Toast.makeText(c, c.getString(R.string.chat_no_app_for_file, name(id)),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * A link in a reply to a file the agent made (Codex writes sandbox:/mnt/data/…, outside the folders Files shows):
     * the newest attachment of ses with that file's name, opened as a tap on it would. False: none.
     */
    static boolean openNamed(Context c, Sessions.Session ses, String path) {
        String id = named(ses, path);
        if (id == null) return false;
        open(c, id);
        return true;
    }

    /** The newest attachment of ses named as the file at path is (null: none). */
    static String named(Sessions.Session ses, String path) {
        String want = path.substring(path.lastIndexOf('/') + 1);
        if (ses == null || want.isEmpty()) return null;
        for (int i = ses.messages.size() - 1; i >= 0; i--) {
            java.util.List<String> files = ses.messages.get(i).files;
            if (files == null) continue;
            for (String id : files) if (want.equals(name(id))) return id;
        }
        return null;
    }

    /** Forget attachments older than 30 days. */
    static void cleanup(Context c) {
        long cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) if (f.lastModified() < cutoff) f.delete();
    }
}
