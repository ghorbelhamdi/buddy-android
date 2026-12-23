package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Stand-in for tools/prompt-diff.sh: as much of Android's as the tool lists use. */
public class JSONArray {
    final List<Object> all = new ArrayList<>();

    public JSONArray() {
    }

    public JSONArray(Collection<?> c) {
        all.addAll(c);
    }

    public JSONArray put(Object o) {
        all.add(o);
        return this;
    }

    public int length() {
        return all.size();
    }

    public Object opt(int i) {
        return i < 0 || i >= all.size() ? null : all.get(i);
    }

    public String optString(int i) {
        return opt(i) == null ? "" : String.valueOf(opt(i));
    }

    public JSONObject optJSONObject(int i) {
        return opt(i) instanceof JSONObject ? (JSONObject) opt(i) : null;
    }

    public JSONObject getJSONObject(int i) throws JSONException {
        if (optJSONObject(i) == null) throw new JSONException("no object at " + i);
        return optJSONObject(i);
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("[");
        for (Object o : all) b.append(b.length() > 1 ? "," : "").append(JSONObject.write(o));
        return b.append(']').toString();
    }
}
