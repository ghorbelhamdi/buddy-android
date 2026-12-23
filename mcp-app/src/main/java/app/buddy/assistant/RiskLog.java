package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The last risky steps Buddy MCP did because Buddy Code said yes, for the user to look over: whether they were really asked
 * is something only Buddy Code knows. Each has its time, the app, the button and how Buddy Code says it was approved.
 * What was typed is never kept, and nothing of an incognito chat. Any thread.
 *
 * Plain Java with nothing of Android in it, so tools/risk-log-test.sh runs it on a computer.
 */
final class RiskLog {
    static final int MOST = 50;
    /** Entry.kind: Risk.Kind's names. */
    static final String TAP = "TAP", ENTER = "ENTER", OPEN_URL = "OPEN_URL";

    static final class Entry {
        /** When (the wall clock). */
        final long at;
        final String kind;
        /** The app's name, and the button's label or the link's host; "" when it isn't known. */
        final String app, what;
        /** One of Risk's BY_ names, or whatever another version of Buddy Code said. */
        final String by;

        private Entry(long at, String kind, String app, String what, String by) {
            this.at = at;
            this.kind = kind;
            this.app = app;
            this.what = what;
            this.by = by;
        }
    }

    private final Supplier<String> load;
    private final Consumer<String> save;

    /** load, save: the one text it is kept in; load gives "" at first. */
    RiskLog(Supplier<String> load, Consumer<String> save) {
        this.load = load;
        this.save = save;
    }

    /** A step went ahead. label, draft: the Risk's; any of the texts may be null. */
    synchronized void add(long at, boolean incognito, String kind, String app, String label, String draft, String by) {
        if (incognito) return;
        String what = OPEN_URL.equals(kind) ? host(draft) : TAP.equals(kind) && !typed(label, draft) ? label : "";
        List<String> lines = lines();
        lines.add(at + "\t" + plain(kind) + "\t" + plain(app) + "\t" + plain(what) + "\t" + plain(by));
        save.accept(String.join("\n", lines.subList(Math.max(0, lines.size() - MOST), lines.size())));
    }

    /** The newest first. */
    synchronized List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        for (String line : lines()) {
            String[] p = line.split("\t", -1);
            if (p.length == 5) out.add(new Entry(Long.parseLong(p[0]), p[1], p[2], p[3], p[4]));
        }
        Collections.reverse(out);
        return out;
    }

    synchronized void clear() {
        save.accept("");
    }

    private List<String> lines() {
        String all = load.get();
        List<String> out = new ArrayList<>();
        if (all != null) for (String line : all.split("\n")) if (!line.isEmpty()) out.add(line);
        return out;
    }

    /** The label is what stands in the field (a tap on the field itself): what the user or the agent wrote. */
    private static boolean typed(String label, String draft) {
        if (label == null || draft == null) return false;
        String d = draft.replaceAll("\\s+", " ").trim();
        return label.endsWith("…") ? d.startsWith(label.substring(0, label.length() - 1).trim()) : d.equals(label.trim());
    }

    /** example.com of https://me@example.com:80/a?b; of a link without a host only its kind ("tel:"), as the rest may be private. */
    private static String host(String link) {
        String l = link == null ? "" : link.trim();
        int colon = l.indexOf(':');
        if (colon < 0) return "";
        if (!l.startsWith("//", colon + 1)) return l.substring(0, colon + 1);
        String h = l.substring(colon + 3).split("[/?#\\\\]", 2)[0];
        h = h.substring(h.lastIndexOf('@') + 1).replaceFirst(":[0-9]*$", "");
        return h.isEmpty() ? l.substring(0, colon + 1) : h;
    }

    /** On one line, and without the tab that parts the fields. */
    private static String plain(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }
}
