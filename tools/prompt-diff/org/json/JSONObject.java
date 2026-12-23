package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

/** Stand-in for tools/prompt-diff.sh: as much of Android's as the tool lists use, keys in the order they were put. */
public class JSONObject {
    private final Map<String, Object> all = new LinkedHashMap<>();

    public JSONObject() {
    }

    public JSONObject(String json) throws JSONException {
        Reader r = new Reader(json);
        Object o = r.value();
        if (!(o instanceof JSONObject)) throw new JSONException("not an object");
        all.putAll(((JSONObject) o).all);
    }

    /** A null value takes the key away, as in Android. */
    public JSONObject put(String key, Object value) {
        if (value == null) all.remove(key);
        else all.put(key, value);
        return this;
    }

    public JSONObject put(String key, boolean value) {
        return put(key, (Object) value);
    }

    public JSONObject put(String key, int value) {
        return put(key, (Object) value);
    }

    public Object remove(String key) {
        return all.remove(key);
    }

    public boolean has(String key) {
        return all.containsKey(key);
    }

    public Object opt(String key) {
        return all.get(key);
    }

    public String optString(String key) {
        return all.get(key) == null ? "" : String.valueOf(all.get(key));
    }

    public String getString(String key) throws JSONException {
        if (!has(key)) throw new JSONException("no " + key);
        return optString(key);
    }

    public boolean optBoolean(String key) {
        return Boolean.TRUE.equals(all.get(key));
    }

    public JSONObject optJSONObject(String key) {
        return all.get(key) instanceof JSONObject ? (JSONObject) all.get(key) : null;
    }

    public JSONObject getJSONObject(String key) throws JSONException {
        if (optJSONObject(key) == null) throw new JSONException("no object " + key);
        return optJSONObject(key);
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("{");
        for (Map.Entry<String, Object> e : all.entrySet()) {
            b.append(b.length() > 1 ? "," : "").append(write(e.getKey())).append(':').append(write(e.getValue()));
        }
        return b.append('}').toString();
    }

    static String write(Object o) {
        if (!(o instanceof String)) return String.valueOf(o);
        StringBuilder b = new StringBuilder("\"");
        for (char c : ((String) o).toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < ' ') b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    /** Reads what toString writes. */
    private static final class Reader {
        private final String s;
        private int at;

        Reader(String s) {
            this.s = s;
        }

        Object value() throws JSONException {
            char c = s.charAt(at);
            if (c == '{') {
                JSONObject o = new JSONObject();
                for (at++; s.charAt(at) != '}'; ) {
                    if (s.charAt(at) == ',') at++;
                    String key = (String) value();
                    at++; // (the colon)
                    o.put(key, value());
                }
                at++;
                return o;
            }
            if (c == '[') {
                JSONArray a = new JSONArray();
                for (at++; s.charAt(at) != ']'; ) {
                    if (s.charAt(at) == ',') at++;
                    a.put(value());
                }
                at++;
                return a;
            }
            if (c == '"') {
                StringBuilder b = new StringBuilder();
                for (at++; s.charAt(at) != '"'; at++) {
                    if (s.charAt(at) != '\\') b.append(s.charAt(at));
                    else if (s.charAt(++at) != 'u') b.append(s.charAt(at));
                    else {
                        b.append((char) Integer.parseInt(s.substring(at + 1, at + 5), 16));
                        at += 4;
                    }
                }
                at++;
                return b.toString();
            }
            int from = at;
            while (",]}".indexOf(s.charAt(at)) < 0) at++;
            String word = s.substring(from, at);
            if (word.equals("true") || word.equals("false")) return Boolean.valueOf(word);
            try {
                return Integer.valueOf(word);
            } catch (NumberFormatException e) {
                throw new JSONException("what is " + word + "?");
            }
        }
    }
}
