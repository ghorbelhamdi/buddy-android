package app.buddy.assistant;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The user's groups of chats, as Buddy's settings keep them: each with the instructions its chats' agents get and what its
 * new chats start with. Which group a chat is in, the chat itself says (Sessions.Session.group), so a copied, a restored
 * or a deleted chat needs nothing done here. Plain Java: tools/chat-groups-test.sh.
 */
final class ChatGroups {
    /** What the instructions' box takes, in characters. */
    static final int MAX_PROMPT = 4000;
    static final int MAX_NAME = 60;
    /** What an agent gets of them, in bytes: all that the box takes, or the start of it for a small model's chat. */
    static final int BYTES = 3 * MAX_PROMPT, LITE_BYTES = 1200;
    /** Group.agent: new chats start on Auto. */
    static final String AUTO = "auto";

    static final class Group {
        final String id;
        String name, prompt = "";
        /** What a new chat in it starts with: "" as New chat does elsewhere, AUTO, or an agent with its model and effort. */
        String agent = "", model = "", effort = "";
        /** Its chats are folded away in the list. */
        boolean folded;
        /** As it was read: what a newer Buddy keeps of a group stays. */
        private final JSONObject read;

        private Group(String id, String name, JSONObject read) {
            this.id = id;
            this.name = name;
            this.read = read;
        }
    }

    private ChatGroups() {
    }

    static Group make(String name) {
        return new Group(UUID.randomUUID().toString().replace("-", "").substring(0, 12), name, new JSONObject());
    }

    static List<Group> read(String saved) {
        List<Group> out = new ArrayList<>();
        if (saved == null || saved.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(saved);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                String id = o == null ? "" : o.optString("id"), name = o == null ? "" : name(o.optString("name"));
                if (id.isEmpty() || name.isEmpty() || find(out, id) != null) continue;
                Group g = new Group(id, name, o);
                g.prompt = prompt(o.optString("prompt"));
                g.agent = o.optString("agent");
                g.model = o.optString("model");
                g.effort = o.optString("effort");
                g.folded = o.optBoolean("folded");
                out.add(g);
            }
        } catch (JSONException broken) { // (then there are no groups; their chats are all still there, under Recent)
        }
        return out;
    }

    static String write(List<Group> groups) {
        JSONArray a = new JSONArray();
        try {
            for (Group g : groups) a.put(g.read.put("id", g.id).put("name", g.name).put("prompt", g.prompt).put("agent", g.agent)
                    .put("model", g.model).put("effort", g.effort).put("folded", g.folded));
        } catch (JSONException never) {
            throw new IllegalStateException(never);
        }
        return a.toString();
    }

    /** The group with this id, or null: none, or one that was deleted. */
    static Group find(List<Group> groups, String id) {
        for (Group g : groups) if (g.id.equals(id)) return g;
        return null;
    }

    /** A group's name as typed: one line, not too long; "" when nothing is left of it. */
    static String name(String typed) {
        String s = typed.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").trim();
        return s.length() <= MAX_NAME ? s : cut(s, MAX_NAME).trim();
    }

    /** Instructions as typed, without what no program takes as an argument. */
    static String prompt(String typed) {
        String s = typed.replace("\0", "").trim();
        return s.length() <= MAX_PROMPT ? s : cut(s, MAX_PROMPT);
    }

    private static String cut(String s, int at) {
        return s.substring(0, Character.isHighSurrogate(s.charAt(at - 1)) ? at - 1 : at);
    }

    /** The instructions' start that fits into so many bytes, no character cut in two. */
    static String fit(String s, int bytes) {
        int n = 0;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i), w = Character.charCount(c);
            n += new String(Character.toChars(c)).getBytes(StandardCharsets.UTF_8).length;
            if (n > bytes) return s.substring(0, i);
            i += w;
        }
        return s;
    }
}
