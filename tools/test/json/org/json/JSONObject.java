package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A stand-in for Android's JSONObject, for tests on a computer (android.jar's own only throws): texts and numbers, kept
 * as they are, written to text and read back (parse).
 */
public class JSONObject {
    public static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };
    private final Map<String, Object> values = new LinkedHashMap<>();

    public JSONObject put(String key, Object value) throws JSONException {
        if (value == null) values.remove(key); // (as Android's)
        else values.put(key, value);
        return this;
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    public boolean isNull(String key) {
        Object v = values.get(key);
        return v == null || v == NULL;
    }

    public String optString(String key) {
        Object v = values.get(key);
        return v == null ? "" : v.toString();
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("{");
        for (Map.Entry<String, Object> e : values.entrySet()) {
            b.append(b.length() > 1 ? "," : "").append('"').append(e.getKey()).append("\":")
                    .append(e.getValue() instanceof String ? "\"" + e.getValue() + "\"" : e.getValue());
        }
        return b.append('}').toString();
    }

    /** Reads what toString writes: one level, texts without quotes or backslashes in them, and null. */
    public static JSONObject parse(String s) throws JSONException {
        JSONObject o = new JSONObject();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([^\"]*)\":(?:\"([^\"]*)\"|(null))").matcher(s);
        while (m.find()) o.put(m.group(1), m.group(3) != null ? NULL : m.group(2));
        return o;
    }
}
