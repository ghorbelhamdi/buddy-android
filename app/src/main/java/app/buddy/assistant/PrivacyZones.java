package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

final class PrivacyZones {
    private static final String PREFS = "privacy_zones";
    private static final String KEY_PREFIX = "app_";
    private static final int DARK_COLOR = 0xFF141312;
    private static final int BORDER_COLOR = 0xFFD97757;

    private PrivacyZones() {
    }

    static final class Zone {
        float left, top, right, bottom;
        String label;

        Zone() {
        }

        Zone(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        Rect toPixels(int w, int h) {
            if (w <= 0 || h <= 0) return new Rect();
            int l = (int) (clamp(left) * w);
            int t = (int) (clamp(top) * h);
            int r = (int) (clamp(right) * w);
            int b = (int) (clamp(bottom) * h);
            if (r < l) {
                int tmp = l;
                l = r;
                r = tmp;
            }
            if (b < t) {
                int tmp = t;
                t = b;
                b = tmp;
            }
            return new Rect(l, t, r, b);
        }

        boolean intersects(Rect bounds, int w, int h) {
            if (bounds == null || w <= 0 || h <= 0) return false;
            Rect pixel = toPixels(w, h);
            return pixel.intersect(bounds);
        }

        private static float clamp(float v) {
            if (Float.isNaN(v)) return 0f;
            if (v < 0f) return 0f;
            if (v > 1f) return 1f;
            return v;
        }
    }

    static final class AppConfig {
        boolean maskSensitive;
        final List<Zone> zones = new ArrayList<>();
        final List<String> keywords = new ArrayList<>();

        boolean isEmpty() {
            return !maskSensitive && zones.isEmpty() && keywords.isEmpty();
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static synchronized AppConfig get(Context c, String pkg) {
        AppConfig cfg = new AppConfig();
        if (c == null || pkg == null) return cfg;
        String json = sp(c).getString(KEY_PREFIX + pkg, null);
        if (json == null) return cfg;
        try {
            JSONObject o = new JSONObject(json);
            cfg.maskSensitive = o.optBoolean("maskSensitive", false);
            JSONArray zones = o.optJSONArray("zones");
            if (zones != null) {
                for (int i = 0; i < zones.length(); i++) {
                    JSONObject z = zones.optJSONObject(i);
                    if (z == null) continue;
                    Zone zone = new Zone();
                    zone.left = (float) z.optDouble("left", 0d);
                    zone.top = (float) z.optDouble("top", 0d);
                    zone.right = (float) z.optDouble("right", 0d);
                    zone.bottom = (float) z.optDouble("bottom", 0d);
                    zone.label = z.optString("label", null);
                    cfg.zones.add(zone);
                }
            }
            JSONArray keywords = o.optJSONArray("keywords");
            if (keywords != null) {
                for (int i = 0; i < keywords.length(); i++) {
                    String keyword = keywords.optString(i, null);
                    if (keyword != null && keyword.trim().length() > 0) cfg.keywords.add(keyword);
                }
            }
        } catch (Exception ignored) {
            return new AppConfig();
        }
        return cfg;
    }

    static synchronized void save(Context c, String pkg, AppConfig cfg) {
        if (c == null || pkg == null) return;
        if (cfg == null || cfg.isEmpty()) {
            clear(c, pkg);
            return;
        }
        JSONObject o = new JSONObject();
        try {
            o.put("maskSensitive", cfg.maskSensitive);
            JSONArray zones = new JSONArray();
            for (Zone z : cfg.zones) {
                JSONObject zone = new JSONObject();
                zone.put("left", z.left);
                zone.put("top", z.top);
                zone.put("right", z.right);
                zone.put("bottom", z.bottom);
                if (z.label != null) zone.put("label", z.label);
                zones.put(zone);
            }
            o.put("zones", zones);
            JSONArray keywords = new JSONArray();
            for (String keyword : cfg.keywords) {
                if (keyword != null && keyword.trim().length() > 0) keywords.put(keyword);
            }
            o.put("keywords", keywords);
        } catch (Exception ignored) {
            return;
        }
        sp(c).edit().putString(KEY_PREFIX + pkg, o.toString()).apply();
    }

    static synchronized void clear(Context c, String pkg) {
        if (c != null && pkg != null) sp(c).edit().remove(KEY_PREFIX + pkg).apply();
    }

    static synchronized Set<String> configuredPackages(Context c) {
        Set<String> out = new HashSet<>();
        if (c == null) return out;
        Map<String, ?> all = sp(c).getAll();
        if (all == null) return out;
        for (String key : all.keySet()) {
            if (key != null && key.startsWith(KEY_PREFIX)) {
                String pkg = key.substring(KEY_PREFIX.length());
                if (pkg.length() > 0) out.add(pkg);
            }
        }
        return out;
    }

    static boolean hasRules(Context c, String pkg) {
        return c != null && pkg != null && !get(c, pkg).isEmpty();
    }

    static String summary(Context c, String pkg) {
        if (c == null || pkg == null) return "";
        AppConfig cfg = get(c, pkg);
        if (cfg.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        if (!cfg.zones.isEmpty()) {
            parts.add(cfg.zones.size() == 1 ? "1 zone" : cfg.zones.size() + " zones");
        }
        if (!cfg.keywords.isEmpty()) {
            parts.add(cfg.keywords.size() == 1 ? "1 keyword" : cfg.keywords.size() + " keywords");
        }
        if (cfg.maskSensitive) parts.add("Auto-mask");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(" \u00b7 ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    static boolean isNodeRedacted(Context c, String pkg, AccessibilityNodeInfo n, int w, int h) {
        if (n == null || c == null || pkg == null || w <= 0 || h <= 0) return false;
        return isNodeRedacted(get(c, pkg), n, w, h);
    }

    static boolean isNodeRedacted(AppConfig cfg, AccessibilityNodeInfo n, int w, int h) {
        if (n == null || w <= 0 || h <= 0) return false;
        if (n.isPassword()) return true;
        if (cfg == null) return false;
        if (cfg.isEmpty()) return false;

        Rect bounds = new Rect();
        n.getBoundsInScreen(bounds);
        for (Zone zone : cfg.zones) {
            if (zone.intersects(bounds, w, h)) return true;
        }

        CharSequence textValue = n.getText();
        CharSequence descValue = n.getContentDescription();
        CharSequence hintValue = n.getHintText();
        CharSequence idValue = n.getViewIdResourceName();
        String text = textValue == null ? "" : textValue.toString();
        String desc = descValue == null ? "" : descValue.toString();
        String hint = hintValue == null ? "" : hintValue.toString();
        String id = idValue == null ? "" : idValue.toString();
        String lowerId = id.toLowerCase(Locale.US);

        for (String keyword : cfg.keywords) {
            if (keyword == null) continue;
            String value = keyword.trim();
            if (value.length() > 0) {
                String lowerKeyword = value.toLowerCase(Locale.US);
                if (text.toLowerCase(Locale.US).contains(lowerKeyword)
                        || desc.toLowerCase(Locale.US).contains(lowerKeyword)
                        || hint.toLowerCase(Locale.US).contains(lowerKeyword)
                        || lowerId.contains(lowerKeyword)) return true;
            }
        }

        if (cfg.maskSensitive) {
            if (lowerId.contains("password") || lowerId.contains("pin") || lowerId.contains("otp")
                    || lowerId.contains("cvv") || lowerId.contains("cvc") || lowerId.contains("balance")
                    || lowerId.contains("account_number") || lowerId.contains("card_number")) return true;

            String sensitiveText = text + " " + desc + " " + hint;
            if (hasCardNumber(sensitiveText)) return true;

            if (containsNear(sensitiveText, new String[]{"otp", "code", "pin", "verification", "passcode", "2fa", "auth"},
                    Pattern.compile("\\b[0-9]{4,8}\\b"))) return true;

            if (containsNear(sensitiveText, new String[]{"cvv", "cvc", "security code"},
                    Pattern.compile("\\b[0-9]{3,4}\\b"))) return true;
        }
        return false;
    }

    private static boolean hasCardNumber(String value) {
        Pattern card = Pattern.compile("(?<![0-9])(?:[0-9][ -]*){12,18}[0-9](?![0-9])");
        return card.matcher(value).find();
    }

    private static boolean containsNear(String value, String[] keywords, Pattern numberPattern) {
        String lower = value.toLowerCase(Locale.US);
        boolean keywordFound = false;
        for (String keyword : keywords) {
            if (lower.contains(keyword)) {
                keywordFound = true;
                break;
            }
        }
        if (!keywordFound) return false;
        Matcher matcher = numberPattern.matcher(value);
        return matcher.find();
    }

    static Bitmap redactBitmap(Context c, Bitmap src, List<AccessibilityWindowInfo> windows, int w, int h) {
        if (src == null || c == null) return src;
        if (w <= 0 || h <= 0) return src;
        List<Rect> rects = new ArrayList<>();

        if (windows != null) {
            String ownPackage = c.getPackageName();
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                int type = window.getType();
                if (type != AccessibilityWindowInfo.TYPE_APPLICATION
                        && type != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;

                CharSequence packageValue = root.getPackageName();
                String pkg = packageValue == null ? null : packageValue.toString();
                if (pkg == null || pkg.length() == 0 || pkg.equals(ownPackage)) continue;

                AppConfig cfg = get(c, pkg);
                for (Zone zone : cfg.zones) rects.add(zone.toPixels(w, h));
                collectNodeRects(cfg, root, w, h, rects);
                root.recycle();
            }
        }

        if (rects.isEmpty()) return src;
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        if (out == null) return src;
        src.recycle();

        Canvas canvas = new Canvas(out);
        float density = c.getResources().getDisplayMetrics().density;
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(DARK_COLOR);
        Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(2f * density);
        border.setColor(BORDER_COLOR);
        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(12f * density);

        for (Rect rect : rects) {
            if (rect == null || rect.isEmpty()) continue;
            canvas.drawRect(rect, fill);
            canvas.drawRect(rect, border);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float cx = rect.left + rect.width() / 2f;
            float cy = rect.top + rect.height() / 2f - (fm.ascent + fm.descent) / 2f;
            textPaint.setFakeBoldText(true);
            canvas.drawText("REDACTED", cx, cy, textPaint);
        }
        return out;
    }

    private static void collectNodeRects(AppConfig cfg, AccessibilityNodeInfo node, int w, int h, List<Rect> out) {
        if (node == null) return;
        if (node.isVisibleToUser()) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (!bounds.isEmpty() && isNodeRedacted(cfg, node, w, h)) out.add(bounds);
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            collectNodeRects(cfg, child, w, h, out);
            child.recycle();
        }
    }
}
