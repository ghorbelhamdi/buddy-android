package app.buddy.assistant;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;

import org.json.JSONObject;

/**
 * Title, body and label text per theme: font, size, color and emphasis. A storyboard may change any of them in
 * "textStyles": {"title": {"font": "serif", "size": 80, "color": "#C62828", "emphasis": "underline"}}, and one
 * element may set its own "font", "emphasis", "fontSize" or "color".
 */
final class WhiteboardStyle {
    final Typeface typeface;
    final float size, defaultSize;
    final int color;
    final boolean underline;

    private WhiteboardStyle(Typeface typeface, float size, float defaultSize, int color, boolean underline) {
        this.typeface = typeface;
        this.size = size;
        this.defaultSize = defaultSize;
        this.color = color;
        this.underline = underline;
    }

    /** eo is the element, or null for the style alone. An unknown style name means body. */
    static WhiteboardStyle of(Context ctx, JSONObject storyboard, String name, JSONObject eo) {
        String style = "title".equals(name) || "label".equals(name) ? name : "body";
        String theme = storyboard.optString("theme", "");
        boolean chalk = "chalkboard".equals(theme);
        boolean casual = chalk || "marker".equals(theme);

        String font = casual ? "casual" : "default";
        float size = "title".equals(style) ? 72f : "label".equals(style) ? 36f : 48f;
        String color = "title".equals(style) ? (chalk ? "#FFE082" : "#1565C0")
                : "label".equals(style) ? (chalk ? "#B3E5FC" : "#37474F")
                : (chalk ? "#F2F2EC" : "#1A1A1A");
        String emphasis = casual || "title".equals(style) ? "bold" : "none";
        float defaultSize = size;

        JSONObject all = storyboard.optJSONObject("textStyles");
        JSONObject own = all == null ? null : all.optJSONObject(style);
        if (own != null) {
            font = own.optString("font", font);
            size = (float) own.optDouble("size", size);
            color = own.optString("color", color);
            emphasis = own.optString("emphasis", emphasis);
        }
        if (eo != null) {
            font = eo.optString("font", font);
            emphasis = eo.optString("emphasis", emphasis);
        }
        if (size < 16f || size > 200f) {
            throw new IllegalArgumentException("text size must be 16 to 200, not " + size);
        }

        int face;
        switch (emphasis) {
            case "none": case "underline": face = Typeface.NORMAL; break;
            case "bold": face = Typeface.BOLD; break;
            case "italic": face = Typeface.ITALIC; break;
            case "bold-italic": face = Typeface.BOLD_ITALIC; break;
            default:
                throw new IllegalArgumentException("unknown emphasis \"" + emphasis
                        + "\"; use none, bold, italic, bold-italic or underline");
        }
        int parsed;
        try {
            parsed = Color.parseColor(color);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("text color must be #RRGGBB, not \"" + color + "\"");
        }
        return new WhiteboardStyle(Typeface.create(base(ctx, font), face), size, defaultSize, parsed,
                "underline".equals(emphasis));
    }

    private static Typeface base(Context ctx, String font) {
        switch (font) {
            case "default":
                try {
                    return Typeface.createFromAsset(ctx.getAssets(), "fonts/Geist.ttf");
                } catch (Exception e) {
                    return Typeface.DEFAULT;
                }
            case "casual": return Typeface.create("casual", Typeface.NORMAL);
            case "serif": return Typeface.SERIF;
            case "condensed": return Typeface.create("sans-serif-condensed", Typeface.NORMAL);
            case "mono": return Typeface.MONOSPACE;
            case "cursive": return Typeface.create("cursive", Typeface.NORMAL);
            default:
                throw new IllegalArgumentException("unknown font \"" + font
                        + "\"; use default, casual, serif, condensed, mono or cursive");
        }
    }
}
