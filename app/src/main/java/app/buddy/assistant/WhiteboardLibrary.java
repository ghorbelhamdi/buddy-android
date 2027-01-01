package app.buddy.assistant;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** The user's own drawings: one folder per asset with asset.json and file.svg (the plan's asset format). */
final class WhiteboardLibrary {

    private WhiteboardLibrary() {
    }

    private static File root(Context ctx) {
        return new File(ctx.getFilesDir(), "whiteboard/assets");
    }

    static void add(Context ctx, File svg, String id, String tags, String commercialUse) throws Exception {
        parse(svg); // refuse a drawing that can't be used
        File dir = new File(root(ctx), id);
        if (dir.exists()) throw new IllegalStateException("an asset named " + id + " already exists");
        if (!dir.mkdirs()) throw new IllegalStateException("couldn't create the asset folder");
        Files.copy(svg.toPath(), new File(dir, "file.svg").toPath());
        JSONArray list = new JSONArray();
        for (String t : tags.split(",")) {
            if (!t.trim().isEmpty()) list.put(t.trim().toLowerCase(java.util.Locale.ROOT));
        }
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        JSONObject meta = new JSONObject().put("id", id).put("type", "prop").put("tags", list)
                .put("style", "line").put("file", "file.svg").put("parts", new JSONArray())
                .put("source", new JSONObject().put("kind", "user").put("url", "").put("author", "")
                        .put("license", "").put("service", "").put("prompt", "").put("date", date))
                .put("commercialUse", commercialUse).put("approved", true);
        try (FileOutputStream out = new FileOutputStream(new File(dir, "asset.json"))) {
            out.write(meta.toString(2).getBytes(StandardCharsets.UTF_8));
        }
    }

    /** The approved asset with this id or tag, fitted into a 24x24 box; null when there is none. */
    static Path find(Context ctx, String name) throws Exception {
        List<File> dirs = new java.util.ArrayList<>(WhiteboardPack.all(ctx));
        File[] own = root(ctx).listFiles();
        if (own != null) dirs.addAll(0, java.util.Arrays.asList(own));
        for (int pass = 0; pass < 2; pass++) { // ids first, then tags
            for (File dir : dirs) {
                File json = new File(dir, "asset.json");
                if (!json.isFile()) continue;
                JSONObject meta = new JSONObject(new String(Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8));
                if (!meta.optString("file", "file.svg").endsWith(".svg")) continue; // hands and sounds
                boolean match = pass == 0 && name.equals(meta.optString("id"));
                JSONArray tags = meta.optJSONArray("tags");
                for (int i = 0; pass == 1 && tags != null && i < tags.length(); i++) match |= name.equals(tags.optString(i));
                if (match && meta.optBoolean("approved")) return parse(new File(dir, meta.optString("file", "file.svg")));
            }
        }
        return null;
    }

    static Path parse(File svg) throws Exception {
        Path out = new Path();
        try (InputStream in = new FileInputStream(svg)) {
            XmlPullParser x = Xml.newPullParser();
            x.setInput(in, null);
            for (int e = x.next(); e != XmlPullParser.END_DOCUMENT; e = x.next()) {
                if (e != XmlPullParser.START_TAG) continue;
                if (x.getAttributeValue(null, "transform") != null) {
                    throw new IllegalArgumentException("SVG transforms aren't supported; flatten the drawing first");
                }
                switch (x.getName()) {
                    case "path":
                        out.addPath(SvgPathParser.parse(x.getAttributeValue(null, "d")));
                        break;
                    case "rect":
                        out.addRoundRect(new RectF(num(x, "x"), num(x, "y"), num(x, "x") + num(x, "width"),
                                num(x, "y") + num(x, "height")), num(x, "rx"), num(x, "rx"), Path.Direction.CW);
                        break;
                    case "circle":
                        out.addCircle(num(x, "cx"), num(x, "cy"), num(x, "r"), Path.Direction.CW);
                        break;
                    case "ellipse":
                        out.addOval(new RectF(num(x, "cx") - num(x, "rx"), num(x, "cy") - num(x, "ry"),
                                num(x, "cx") + num(x, "rx"), num(x, "cy") + num(x, "ry")), Path.Direction.CW);
                        break;
                    case "line":
                        out.moveTo(num(x, "x1"), num(x, "y1"));
                        out.lineTo(num(x, "x2"), num(x, "y2"));
                        break;
                    case "polyline":
                    case "polygon":
                        String points = x.getAttributeValue(null, "points");
                        if (points != null) {
                            out.addPath(SvgPathParser.parse("M " + points + ("polygon".equals(x.getName()) ? " Z" : "")));
                        }
                        break;
                    default:
                        break;
                }
            }
        }
        RectF box = new RectF();
        out.computeBounds(box, true);
        float side = Math.max(box.width(), box.height());
        if (side <= 0f) throw new IllegalArgumentException("the SVG has no drawable shapes");
        Matrix m = new Matrix();
        m.postTranslate(-box.left, -box.top);
        m.postScale(24f / side, 24f / side);
        m.postTranslate((24f - box.width() * 24f / side) / 2f, (24f - box.height() * 24f / side) / 2f);
        out.transform(m);
        return out;
    }

    private static float num(XmlPullParser x, String name) {
        String v = x.getAttributeValue(null, name);
        try {
            return v == null ? 0f : Float.parseFloat(v.replace("px", "").trim());
        } catch (NumberFormatException e) {
            return 0f;
        }
    }
}
