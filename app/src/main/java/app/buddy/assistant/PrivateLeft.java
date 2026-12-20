package app.buddy.assistant;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a deleted incognito chat still has in Buddy's Linux until its removal is confirmed: its session folder (with its
 * agents' records, ChatHub.forget) and its own folders in the workspace (the one it has, and one it made before it
 * moved to a project). Kept in Buddy's settings, outside backups: a backup leaves them out while they are listed
 * (Backup), and Buddy tries the removal again at its next start (ChatHub). An entry goes once both parts are gone.
 */
final class PrivateLeft {
    private PrivateLeft() {
    }

    private static final String KEY = "private_left";

    /** One entry: the chat's id, then its folders relative to the workspace, a line each. */
    static final class Entry {
        final String id;
        final List<String> folders = new ArrayList<>();

        Entry(String id) {
            this.id = id;
        }
    }

    private static android.content.SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("buddy", Context.MODE_PRIVATE);
    }

    static synchronized List<Entry> all(Context c) {
        List<Entry> out = new ArrayList<>();
        for (String s : sp(c).getStringSet(KEY, new HashSet<>())) {
            String[] l = s.split("\n");
            if (l.length == 0 || l[0].isEmpty()) continue;
            Entry e = new Entry(l[0]);
            for (int i = 1; i < l.length; i++) if (!l[i].isEmpty() && !l[i].startsWith("#")) e.folders.add(l[i]);
            out.add(e);
        }
        return out;
    }

    /** Listed before its removal starts. Parts done are marked by done(); "forget" and "folders". */
    static synchronized void begin(Context c, String id, List<String> folders) {
        Set<String> s = new HashSet<>(sp(c).getStringSet(KEY, new HashSet<>()));
        s.removeIf(x -> x.equals(id) || x.startsWith(id + "\n"));
        StringBuilder b = new StringBuilder(id);
        for (String f : folders) if (f != null && !f.isEmpty() && f.indexOf('\n') < 0) b.append('\n').append(f);
        if (folders.isEmpty()) b.append("\n#folders"); // (nothing to remove there: that part is done)
        s.add(b.toString());
        sp(c).edit().putStringSet(KEY, s).commit();
    }

    /** A part of its removal is confirmed; the entry goes with the second. */
    static synchronized void done(Context c, String id, String part) {
        Set<String> s = new HashSet<>(sp(c).getStringSet(KEY, new HashSet<>()));
        String found = null;
        for (String x : s) if (x.equals(id) || x.startsWith(id + "\n")) found = x;
        if (found == null) return;
        s.remove(found);
        String mark = "\n#" + part;
        String other = "forget".equals(part) ? "\n#folders" : "\n#forget";
        if (!found.contains(other)) s.add(found.contains(mark) ? found : found + mark);
        sp(c).edit().putStringSet(KEY, s).commit();
    }

    /** Whether this part of an entry's removal is confirmed. */
    static synchronized boolean isDone(Context c, String id, String part) {
        for (String x : sp(c).getStringSet(KEY, new HashSet<>()))
            if (x.equals(id) || x.startsWith(id + "\n")) return x.contains("\n#" + part);
        return true;
    }
}
