package app.buddy.assistant;

import android.graphics.Paint;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Turns a scene that only says what to show ("layout", "header", "items") into placed elements, so nothing
 * overlaps. Layouts: title, steps, compare, checklist. Runs once per scene; the "layout" key is removed.
 */
final class WhiteboardLayout {

    private final float w, h, u;
    private final boolean portrait, chalk;
    private final Typeface font;
    private final JSONArray out = new JSONArray();

    private WhiteboardLayout(float w, float h, boolean chalk, Typeface font) {
        this.w = w;
        this.h = h;
        this.u = Math.min(w, h) / 1080f;
        this.portrait = h > w;
        this.chalk = chalk;
        this.font = font;
    }

    static void apply(JSONObject storyboard, Typeface font) {
        JSONArray scenes = storyboard.optJSONArray("scenes");
        float w = storyboard.optInt("width", 1920), h = storyboard.optInt("height", 1080);
        boolean chalk = "chalkboard".equals(storyboard.optString("theme"));
        for (int i = 0; scenes != null && i < scenes.length(); i++) {
            JSONObject scene = scenes.optJSONObject(i);
            if (scene == null || !scene.has("layout")) continue;
            try {
                WhiteboardLayout layout = new WhiteboardLayout(w, h, chalk, font);
                JSONArray customEls = scene.optJSONArray("elements");
                layout.build(scene);
                if (customEls != null) {
                    for (int k = 0; k < customEls.length(); k++) {
                        JSONObject el = customEls.optJSONObject(k);
                        if (el != null) layout.out.put(el);
                    }
                }
                scene.put("elements", layout.out);
                scene.put("_board", true); // the renderer gives it its own board
                scene.remove("layout");
                scene.remove("camera");
            } catch (IllegalArgumentException | JSONException e) {
                throw new IllegalArgumentException("Scene " + (i + 1) + ": " + e.getMessage());
            }
        }
    }

    private void build(JSONObject scene) throws JSONException {
        String kind = scene.optString("layout", "").toLowerCase(java.util.Locale.ROOT).trim();
        if ("one_big_idea".equals(kind) || "idea".equals(kind) || "big_idea".equals(kind) || "hero".equals(kind)) {
            kind = "title";
        }
        JSONArray items = scene.optJSONArray("items");
        int n = items == null ? 0 : items.length();
        int min = "title".equals(kind) ? 0 : 2;
        int max = "title".equals(kind) ? 1 : "compare".equals(kind) ? 2 : "steps".equals(kind) ? 4
                : "checklist".equals(kind) ? 5 : -1;
        if (max < 0) throw new IllegalArgumentException("unknown layout \"" + kind + "\"; use title, steps, compare, checklist or one_big_idea");
        if (n < min || n > max) throw new IllegalArgumentException(kind + " takes " + min + " to " + max + " items, not " + n);

        float top = h * 0.07f, bottom = h * 0.77f, left = w * 0.06f, width = w * 0.88f;
        String header = scene.optString("header").trim();
        if (!header.isEmpty()) {
            Fit f = fit(header, width, h * 0.2f, 76 * u, 44 * u, 2);
            text(header, w / 2, top, width, f.size, "center");
            top += f.height + 48 * u;
        }
        float area = bottom - top;

        if ("title".equals(kind)) {
            if (n == 1) {
                JSONObject item = items.getJSONObject(0);
                float textH = fit(item.optString("label").trim(), width * 0.8f, area * 0.35f, 56 * u, 32 * u, 3).height;
                column(item, w / 2, top, width * 0.8f, area, textH, Math.min(380 * u, area * 0.55f));
            }
        } else if ("steps".equals(kind) && !portrait) {
            float col = width / n, gap = 40 * u, textH = 0;
            for (int i = 0; i < n; i++) {
                textH = Math.max(textH, fit(items.getJSONObject(i).optString("label").trim(), col - gap, area * 0.4f,
                        52 * u, 30 * u, 3).height);
            }
            float d = Math.min(Math.min(col * 0.55f, 300 * u), area - textH - 40 * u);
            for (int i = 0; i < n; i++) {
                float cx = left + col * (i + 0.5f);
                float cy = column(items.getJSONObject(i), cx, top, col - gap, area, textH, d);
                boolean bothIcons = i < n - 1 && !items.getJSONObject(i).optString("icon").trim().isEmpty()
                        && !items.getJSONObject(i + 1).optString("icon").trim().isEmpty();
                if (bothIcons) arrow(cx + d / 2 + 24 * u, cx + col - d / 2 - 24 * u, cy);
            }
        } else if ("compare".equals(kind)) {
            float gap = 48 * u;
            for (int i = 0; i < 2; i++) {
                float bw = portrait ? width : (width - gap) / 2;
                float bh = portrait ? Math.min((area - gap) / 2, 420 * u) : area;
                float bx = portrait ? left : left + i * (bw + gap);
                float by = portrait ? top + i * (bh + gap) : top;
                box(bx, by, bw, bh, i == 0 ? "#E3F2FD" : "#FFF3E0");
                JSONObject item = items.getJSONObject(i);
                if (portrait) {
                    row(item, bx, by, bw, bh, null);
                } else {
                    float textH = fit(item.optString("label").trim(), bw - 80 * u, bh * 0.4f, 52 * u, 30 * u, 3).height;
                    column(item, bx + bw / 2, by + 30 * u, bw - 80 * u, bh - 60 * u, textH,
                            Math.min(Math.min(bw * 0.5f, 300 * u), bh - textH - 120 * u));
                }
            }
        } else { // checklist, and steps in Shorts
            float rowH = Math.min(area / n, 260 * u);
            float start = top + (area - rowH * n) / 2;
            for (int i = 0; i < n; i++) {
                row(items.getJSONObject(i), left, start + i * rowH, width, rowH,
                        "checklist".equals(kind) ? "circle-check" : null);
            }
        }
    }

    /** Icon above its label, centred on cx. Returns the icon's centre height. */
    private float column(JSONObject item, float cx, float top, float width, float height, float textH, float d)
            throws JSONException {
        String label = item.optString("label").trim(), icon = item.optString("icon").trim();
        float gap = 40 * u;
        float y = top + Math.max(0, (height - (icon.isEmpty() ? 0 : d + gap) - textH) / 2);
        float cy = y + d / 2;
        if (!icon.isEmpty()) {
            icon(icon, cx, cy, d);
            y += d + gap;
        }
        if (!label.isEmpty()) {
            text(label, cx, y, width, fit(label, width, textH, 56 * u, 30 * u, 3).size, "center");
        }
        return cy;
    }

    /** Icon on the left, label on the right. */
    private void row(JSONObject item, float x, float y, float width, float height, String fallbackIcon)
            throws JSONException {
        String label = item.optString("label").trim(), icon = item.optString("icon").trim();
        if (icon.isEmpty() && fallbackIcon != null) icon = fallbackIcon;
        float pad = 24 * u, d = Math.min(Math.min(height * 0.75f, 200 * u), width * 0.25f);
        float tx = x + pad;
        if (!icon.isEmpty()) {
            icon(icon, x + pad + d / 2, y + height / 2, d);
            tx += d + 40 * u;
        }
        if (!label.isEmpty()) {
            float tw = x + width - pad - tx;
            Fit f = fit(label, tw, height * 0.85f, 54 * u, 30 * u, 3);
            text(label, tx, y + (height - f.height) / 2, tw, f.size, "left");
        }
    }

    private static final class Fit {
        float size, height;
    }

    private Fit fit(String text, float maxW, float maxH, float size, float min, int maxLines) {
        Fit f = new Fit();
        f.size = size;
        if (text.isEmpty()) return f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(font);
        for (; size >= min; size -= 2) {
            p.setTextSize(size);
            String[] lines = WhiteboardRenderer.wrapText(text, p, maxW);
            boolean ok = lines.length <= maxLines && lines.length * size * 1.25f <= maxH;
            for (String line : lines) ok &= p.measureText(line) <= maxW;
            if (ok) {
                f.size = size;
                f.height = lines.length * size * 1.25f;
                return f;
            }
        }
        throw new IllegalArgumentException("\"" + text + "\" is too long for its space; shorten it");
    }

    private void text(String text, float x, float y, float maxW, float size, String align) throws JSONException {
        out.put(new JSONObject().put("type", "text").put("text", text).put("x", x).put("y", y)
                .put("maxWidth", maxW).put("fontSize", size).put("align", align));
    }

    /** d is the whole coloured disc, which is 1.32 times the icon's own size. */
    private void icon(String name, float cx, float cy, float d) throws JSONException {
        float size = d / 1.32f;
        out.put(new JSONObject().put("type", "icon").put("name", name).put("x", cx - size / 2)
                .put("y", cy - size / 2).put("size", size));
    }

    private void box(float x, float y, float bw, float bh, String fill) throws JSONException {
        JSONObject r = new JSONObject().put("type", "rect").put("x", x).put("y", y).put("w", bw).put("h", bh)
                .put("rx", 24);
        if (!chalk) r.put("fillColor", fill);
        out.put(r);
    }

    private void arrow(float x1, float x2, float y) throws JSONException {
        if (x2 - x1 < 50 * u) return;
        float a = 18 * u;
        out.put(new JSONObject().put("type", "path").put("drawMs", 500).put("d",
                "M " + x1 + " " + y + " L " + x2 + " " + y + " M " + (x2 - a) + " " + (y - a) + " L " + x2 + " " + y
                        + " L " + (x2 - a) + " " + (y + a)));
    }
}
