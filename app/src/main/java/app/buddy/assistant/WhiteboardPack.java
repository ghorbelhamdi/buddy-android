package app.buddy.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** ZIP asset packs: whiteboard/packs/pack/id/ holds the original file and its asset.json. */
final class WhiteboardPack {

    private static final long MAX_ZIP = 200L << 20, MAX_TOTAL = 300L << 20;
    private static final int MAX_FILE = 15 << 20, MAX_FILES = 500, PER_SHEET = 60;
    private static final Pattern NIB = Pattern.compile("^hand.*_(\\d+)_(\\d+)$");

    private WhiteboardPack() {
    }

    static File root(Context ctx) {
        return new File(ctx.getFilesDir(), "whiteboard/packs");
    }

    static String add(Context ctx, File zip, String pack, String source, String license, String use)
            throws Exception {
        if (zip.length() > MAX_ZIP) throw new IllegalArgumentException("the ZIP is over 200 MB");
        File dir = new File(root(ctx), pack);
        if (dir.exists()) throw new IllegalStateException("a pack named " + pack + " already exists");
        Set<String> hashes = new HashSet<>();
        for (File asset : all(ctx)) hashes.add(read(asset).optString("hash"));
        int added = 0, duplicates = 0, skipped = 0;
        long total = 0;
        List<String> problems = new ArrayList<>();
        List<File> folders = new ArrayList<>();
        try (ZipFile z = new ZipFile(zip)) {
            List<ZipEntry> entries = new ArrayList<>();
            for (java.util.Enumeration<? extends ZipEntry> e = z.entries(); e.hasMoreElements(); ) {
                ZipEntry entry = e.nextElement();
                String n = entry.getName();
                if (n.startsWith("/") || n.contains("..") || n.contains("\\")) {
                    throw new IllegalArgumentException("unsafe path in the ZIP: " + n);
                }
                if (!entry.isDirectory() && !n.startsWith("__MACOSX")) entries.add(entry);
            }
            if (entries.size() > MAX_FILES) throw new IllegalArgumentException("more than 500 files in the ZIP");
            for (ZipEntry entry : entries) {
                String path = entry.getName();
                String file = path.substring(path.lastIndexOf('/') + 1);
                int dot = file.lastIndexOf('.');
                String ext = dot < 0 ? "" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
                if (dot < 1 || !ext.matches("png|svg|wav|mp3|ogg|m4a")) {
                    skipped++;
                    continue;
                }
                byte[] data = bytes(z, entry);
                if (data == null) {
                    problems.add(file + ": over 15 MB");
                    continue;
                }
                total += data.length;
                if (total > MAX_TOTAL) throw new IllegalArgumentException("the ZIP unpacks to over 300 MB");
                String hash = android.util.Base64.encodeToString(
                        MessageDigest.getInstance("SHA-256").digest(data), android.util.Base64.NO_WRAP);
                if (!hashes.add(hash)) {
                    duplicates++;
                    continue;
                }
                String stem = file.substring(0, dot).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
                String id = stem;
                for (int i = 2; new File(dir, id).exists(); i++) id = stem + "-" + i;
                File folder = new File(dir, id);
                if (!folder.mkdirs()) throw new IllegalStateException("couldn't create the asset folder");
                File out = new File(folder, id + "." + ext);
                Files.write(out.toPath(), data);
                String type;
                try {
                    type = typeOf(path.toLowerCase(Locale.ROOT), stem, ext, out);
                } catch (Exception bad) {
                    problems.add(file + ": " + bad.getMessage());
                    delete(folder);
                    continue;
                }
                JSONArray tags = new JSONArray();
                for (String t : stem.split("[-_]+")) {
                    if (t.length() > 2 && !t.matches("\\d+")) tags.put(t);
                }
                JSONObject meta = new JSONObject().put("id", id).put("name", file).put("type", type)
                        .put("description", path).put("tags", tags).put("style", "").put("file", out.getName())
                        .put("parts", new JSONArray()).put("hash", hash)
                        .put("source", new JSONObject().put("kind", "pack").put("url", source).put("author", "")
                                .put("license", license).put("service", "").put("prompt", "")
                                .put("date", new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                        .format(new java.util.Date())))
                        .put("commercialUse", use).put("approved", false);
                if ("hand".equals(type)) {
                    Matcher m = NIB.matcher(stem);
                    if (m.matches()) {
                        BitmapFactory.Options o = bounds(out);
                        meta.put("nibX", Double.parseDouble(m.group(1)) / o.outWidth)
                                .put("nibY", Double.parseDouble(m.group(2)) / o.outHeight);
                    }
                }
                write(folder, meta);
                folders.add(folder);
                added++;
                // Music replaces the current loop, so it waits for an explicit approve.
                if ("yes".equals(use) && !"music".equals(type)) {
                    String problem = activate(ctx, folder, meta);
                    if (problem != null) problems.add(id + ": " + problem);
                }
            }
        } catch (Exception e) {
            delete(dir);
            throw e;
        }
        StringBuilder sheets = new StringBuilder();
        for (int i = 0; i < folders.size(); i += PER_SHEET) {
            sheets.append(' ').append(sheet(ctx, folders.subList(i, Math.min(folders.size(), i + PER_SHEET)),
                    pack + "_" + (i / PER_SHEET + 1)));
        }
        return "Imported " + added + " files from " + pack + " (" + duplicates + " duplicates and " + skipped
                + " unsupported files skipped). Contact sheets:" + sheets
                + (problems.isEmpty() ? "" : ". Problems: " + problems)
                + ("yes".equals(use) ? "" : ". Nothing is used until approved.");
    }

    /** approve, reject or set the nib of one imported asset. */
    static String change(Context ctx, String action, String id, double nibX, double nibY) throws Exception {
        for (File folder : all(ctx)) {
            if (!folder.getName().equals(id)) continue;
            JSONObject meta = read(folder);
            String type = meta.optString("type");
            if ("reject".equals(action)) {
                if ("hand".equals(type)) {
                    new File(ctx.getFilesDir(), "whiteboard/hands/" + id + ".png").delete();
                    new File(ctx.getFilesDir(), "whiteboard/hands/" + id + ".json").delete();
                } else if ("sfx".equals(type)) {
                    new File(ctx.getFilesDir(), "whiteboard/sfx/" + id + ".wav").delete();
                }
                delete(folder);
                return "Removed " + id + ".";
            }
            if ("nib".equals(action)) {
                if (!"hand".equals(type) || nibX < 0 || nibX > 1 || nibY < 0 || nibY > 1) {
                    return "nib needs a hand, with nib_x and nib_y from 0 to 1.";
                }
                meta.put("nibX", nibX).put("nibY", nibY);
                write(folder, meta);
                if (!meta.optBoolean("approved")) return "Nib saved. Approve the hand to use it.";
            }
            String problem = activate(ctx, folder, meta);
            return problem == null ? "Ready: " + id + " (" + type + ")." : id + ": " + problem;
        }
        return "No imported asset named " + id + ".";
    }

    /** Puts an asset where renders look for it; returns why it can't be, or null. */
    private static String activate(Context ctx, File folder, JSONObject meta) throws Exception {
        String id = meta.getString("id"), type = meta.getString("type");
        File file = new File(folder, meta.getString("file"));
        if ("hand".equals(type)) {
            double x = meta.optDouble("nibX", -1), y = meta.optDouble("nibY", -1);
            if (x < 0 || x > 1 || y < 0 || y > 1) return "set the marker tip with kind nib";
            File hands = new File(ctx.getFilesDir(), "whiteboard/hands");
            hands.mkdirs();
            Files.copy(file.toPath(), new File(hands, id + ".png").toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Linux.write(new File(hands, id + ".json"), new JSONObject().put("nibX", x).put("nibY", y).toString());
        } else if ("sfx".equals(type) || "music".equals(type)) {
            boolean music = "music".equals(type);
            File dest = new File(ctx.getFilesDir(), music ? "whiteboard/music/loop.wav" : "whiteboard/sfx/" + id + ".wav");
            dest.getParentFile().mkdirs();
            String res = Linux.exec(ctx, "ffmpeg -y -loglevel error -i '" + file.getAbsolutePath() + "' -t "
                    + (music ? 180 : 10) + " -ac 1 -ar 24000 '" + dest.getAbsolutePath() + "'", 90);
            if (res == null || !res.contains("[exit 0]")) {
                dest.delete();
                return "couldn't convert the sound (is ffmpeg installed in Buddy's Linux?)";
            }
        }
        meta.put("approved", true);
        write(folder, meta);
        return null;
    }

    /** Approved imported drawings whose name contains the query, plus approved hands for "hand". */
    static List<String> search(Context ctx, String query) throws Exception {
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (File folder : all(ctx)) {
            JSONObject meta = read(folder);
            String type = meta.optString("type"), id = meta.optString("id");
            boolean match = "drawing".equals(type) && id.contains(q) || "hand".equals(type) && "hand".equals(q);
            if (match && meta.optBoolean("approved") && out.size() < 20) out.add(id + " (imported " + type + ")");
        }
        return out;
    }

    static List<File> all(Context ctx) {
        List<File> out = new ArrayList<>();
        File[] packs = root(ctx).listFiles();
        for (int i = 0; packs != null && i < packs.length; i++) {
            File[] assets = packs[i].listFiles();
            for (int j = 0; assets != null && j < assets.length; j++) {
                if (new File(assets[j], "asset.json").isFile()) out.add(assets[j]);
            }
        }
        return out;
    }

    private static String typeOf(String path, String stem, String ext, File file) throws Exception {
        if ("svg".equals(ext)) {
            WhiteboardLibrary.parse(file);
            return "drawing";
        }
        if ("png".equals(ext)) {
            BitmapFactory.Options o = bounds(file);
            if (o.outWidth <= 0 || o.outHeight <= 0) throw new IllegalArgumentException("not a readable picture");
            if (o.outWidth > 4096 || o.outHeight > 4096) throw new IllegalArgumentException("over 4096 pixels");
            return stem.startsWith("hand") ? "hand" : "image";
        }
        if (path.matches(".*(stroke|marker|sfx|scribble).*")) return "sfx";
        return path.matches(".*(music|loop).*") ? "music" : "audio";
    }

    private static BitmapFactory.Options bounds(File file) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), o);
        return o;
    }

    private static byte[] bytes(ZipFile z, ZipEntry entry) throws Exception {
        try (InputStream in = z.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_FILE) return null;
            }
            return out.toByteArray();
        }
    }

    private static String sheet(Context ctx, List<File> folders, String name) throws Exception {
        int cell = 240, cols = 6, rows = (folders.size() + cols - 1) / cols;
        Bitmap bmp = Bitmap.createBitmap(cols * cell, rows * cell, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.parseColor("#D0D0D0"));
        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setTextSize(16f);
        label.setTextAlign(Paint.Align.CENTER);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(3f);
        for (int i = 0; i < folders.size(); i++) {
            JSONObject meta = read(folders.get(i));
            File file = new File(folders.get(i), meta.getString("file"));
            float x = (i % cols) * cell, y = (i / cols) * cell;
            if (file.getName().endsWith(".png")) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                BitmapFactory.Options size = bounds(file);
                o.inSampleSize = Math.max(1, Math.max(size.outWidth, size.outHeight) / 200);
                Bitmap b = BitmapFactory.decodeFile(file.getPath(), o);
                if (b != null) {
                    float s = 200f / Math.max(b.getWidth(), b.getHeight());
                    c.drawBitmap(b, null, new RectF(x + 20, y + 10, x + 20 + b.getWidth() * s,
                            y + 10 + b.getHeight() * s), null);
                    b.recycle();
                }
            } else if (file.getName().endsWith(".svg")) {
                Path p = WhiteboardLibrary.parse(file);
                Matrix m = new Matrix();
                m.postScale(7f, 7f);
                m.postTranslate(x + 36, y + 30);
                p.transform(m);
                c.drawPath(p, line);
            } else {
                c.drawText("sound", x + cell / 2f, y + 110, label);
            }
            String id = meta.getString("id");
            c.drawText(id.length() > 28 ? id.substring(0, 28) : id, x + cell / 2f, y + cell - 12, label);
        }
        File dir = new File(Linux.root(ctx), "root/whiteboard");
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "pack_" + name + ".png"))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
        bmp.recycle();
        return "/root/whiteboard/pack_" + name + ".png";
    }

    private static JSONObject read(File folder) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(new File(folder, "asset.json").toPath()),
                StandardCharsets.UTF_8));
    }

    private static void write(File folder, JSONObject meta) throws Exception {
        Files.write(new File(folder, "asset.json").toPath(), meta.toString(2).getBytes(StandardCharsets.UTF_8));
    }

    private static void delete(File f) {
        File[] children = f.listFiles();
        for (int i = 0; children != null && i < children.length; i++) delete(children[i]);
        f.delete();
    }
}
