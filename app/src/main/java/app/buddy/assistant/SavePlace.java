package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Where save_to_downloads puts a file: a name, and a folder inside Downloads/Buddy when the user wants one
 * ("Downloads/Buddy/Sunman"). Never outside of Downloads/Buddy, whatever the agent passes. Plain Java
 * (tools/save-place-test.sh).
 */
final class SavePlace {
    /** Folders in folders, "" for Downloads/Buddy itself. */
    final String folder;
    final String name;

    private SavePlace(String folder, String name) {
        this.folder = folder;
        this.name = name;
    }

    /** name may bring folders along ("Sunman/mod.jar"); fallback: the file's own name, when none is left of it. */
    static SavePlace of(String folder, String name, String fallback) {
        List<String> parts = parts(folder), named = parts(name);
        // (a whole path into Downloads/Buddy is a place in it, not a Download/Buddy inside it)
        String n = named.isEmpty() ? clean(fallback) : named.remove(named.size() - 1);
        parts.addAll(named);
        int from = 0;
        for (String s : new String[]{"sdcard", "storage", "emulated", "0"}) if (from < parts.size() && s.equals(parts.get(from))) from++;
        if (from < parts.size() && parts.get(from).matches("(?i)downloads?")) from++;
        if (from > 0 || !parts.isEmpty() && "Buddy".equalsIgnoreCase(parts.get(0)))
            if (from < parts.size() && "Buddy".equalsIgnoreCase(parts.get(from))) from++;
        parts = parts.subList(from, parts.size());
        if (parts.size() > 5) parts = parts.subList(0, 5);
        return new SavePlace(String.join("/", parts), n.isEmpty() ? "file" : n);
    }

    private static List<String> parts(String path) {
        List<String> out = new ArrayList<>();
        for (String s : (path == null ? "" : path).split("[/\\\\]")) {
            String c = clean(s);
            if (!c.isEmpty()) out.add(c);
        }
        return out;
    }

    /** One name: no signs Android's storage refuses, no "..", no leading dot (a hidden folder the user wouldn't find). */
    private static String clean(String s) {
        String c = (s == null ? "" : s).replaceAll("[\\p{Cntrl}\\p{Cf}:*?\"<>|/\\\\]", "_").replaceAll("^[.\\s]+", "").trim();
        if (c.codePointCount(0, c.length()) > 100) { // (its ending stays)
            int dot = c.lastIndexOf('.');
            String end = dot > 0 && c.length() - dot <= 12 ? c.substring(dot) : "";
            c = c.substring(0, c.offsetByCodePoints(0, 100 - end.length())).trim() + end;
        }
        return c;
    }
}
