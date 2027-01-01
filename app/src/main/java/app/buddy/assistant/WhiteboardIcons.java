package app.buddy.assistant;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.Path;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/** Offline line icons (24x24 path data) built by fetch-whiteboard-icons.ps1. */
final class WhiteboardIcons {

    private static JSONObject icons;

    private static final String HEAD = "M10 4a2 2 0 1 0 4 0a2 2 0 1 0 -4 0";

    /** Starter people in common poses: name, then the body under the shared head. */
    private static final String[][] POSES = {
            {"pose-standing", "M12 6v8M12 8l-4 5M12 8l4 5M12 14l-3 8M12 14l3 8"},
            {"pose-pointing", "M12 6v8M12 8l-4 5M12 8l5 0l5 -2M12 14l-3 8M12 14l3 8"},
            {"pose-thinking", "M12 6v8M12 8l-4 5M12 8l2 5l3 -2l-3 -5M12 14l-3 8M12 14l3 8"},
            {"pose-walking", "M12 6v8M12 8l-4 4M12 8l3 3l3 1M12 14l-2 4l-4 3M12 14l4 3v5"},
            {"pose-celebrating", "M12 6v8M12 9l-5 -6M12 9l5 -6M12 14l-4 8M12 14l4 8"}};

    private static String[] pose(String key) {
        for (String[] p : POSES) {
            if (p[0].equals(key)) return new String[]{HEAD, p[1]};
        }
        return null;
    }

    private static final String[][] SYNONYMS = {
            {"notebook", "laptop"}, {"computer", "laptop"}, {"phone", "smartphone"}, {"mobile", "smartphone"},
            {"person", "user"}, {"people", "users"}, {"home", "house"}, {"money", "banknote"},
            {"cash", "banknote"}, {"bulb", "lightbulb"}, {"idea", "lightbulb"}};

    private WhiteboardIcons() {
    }

    static Path path(Context ctx, String name, float x, float y, float size) throws Exception {
        JSONObject all = load(ctx);
        String key = name.trim().toLowerCase(Locale.ROOT).replace(' ', '-').replace('_', '-');
        if (!all.has(key)) {
            for (String[] s : SYNONYMS) {
                if (s[0].equals(key)) key = s[1];
            }
        }
        // The user's own drawing wins, then a detailed one, then the icon sets.
        Path out = WhiteboardLibrary.find(ctx, name.trim().toLowerCase(Locale.ROOT));
        String[] detail = out == null ? WhiteboardDetail.get(key) : null;
        if (out == null && detail == null) detail = pose(key);
        JSONArray parts = out == null && detail == null ? all.optJSONArray(key) : null;
        if (out == null && detail == null && parts == null) {
            List<String> close = new ArrayList<>();
            for (Iterator<String> it = all.keys(); it.hasNext() && close.size() < 8; ) {
                String k = it.next();
                if (!key.isEmpty() && k.contains(key)) close.add(k);
            }
            throw new IllegalArgumentException("unknown icon \"" + name + "\". Similar names: " + close);
        }
        if (out == null) {
            out = new Path();
            for (int i = 0; detail != null && i < detail.length; i++) out.addPath(SvgPathParser.parse(detail[i]));
            for (int i = 0; parts != null && i < parts.length(); i++) out.addPath(SvgPathParser.parse(parts.getString(i)));
        }
        Matrix m = new Matrix();
        m.postScale(size / 24f, size / 24f);
        m.postTranslate(x, y);
        out.transform(m);
        return out;
    }

    static List<String> find(Context ctx, String query) throws Exception {
        JSONObject all = load(ctx);
        String key = query.trim().toLowerCase(Locale.ROOT).replace(' ', '-');
        for (String[] s : SYNONYMS) {
            if (s[0].equals(key)) key = s[1];
        }
        List<String> found = new ArrayList<>();
        if (all.has(key)) found.add(key);
        for (String[] p : POSES) {
            if (!key.isEmpty() && (p[0].contains(key) || "person".equals(query.trim().toLowerCase(Locale.ROOT)))) {
                found.add(p[0]);
            }
        }
        for (Iterator<String> it = all.keys(); it.hasNext() && found.size() < 20; ) {
            String k = it.next();
            if (!key.isEmpty() && !k.equals(key) && k.contains(key)) found.add(k);
        }
        return found;
    }

    private static synchronized JSONObject load(Context ctx) throws Exception {
        if (icons != null) return icons;
        try (InputStream in = ctx.getAssets().open("whiteboard/icons/icons.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            icons = new JSONObject(out.toString("UTF-8"));
        } catch (java.io.FileNotFoundException e) {
            throw new IllegalStateException("icon library is not in this build; run fetch-whiteboard-icons.ps1 and rebuild");
        }
        return icons;
    }
}
