package app.buddy.assistant;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everything the phone's recognizer heard in one listening. Its partial text should be all of the speech so far, but
 * Google's starts over after a pause: "start a team for France and Germany" is followed by just "and the Netherlands",
 * and its final result is only that last part. So a text that doesn't carry on the one before begins a new part, and
 * the parts before it stay. (No Android in here: tools/voice-test.sh runs it.)
 */
final class HeardWords {
    /** A guess of one or two words is often replaced by quite another while the user goes on talking; after this long, it stood. */
    private static final long SETTLED_MS = 1000;

    private String before = ""; // the parts that are over
    private String part = "";   // the one being heard
    private long changedAt;

    /** The recognizer's text now (partial or final), and when; returns all that was heard. */
    String hear(String text, long now) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.equals(part)) return all();
        List<String> is = words(t), was = words(part);
        if (!before.isEmpty() && covers(is, words(all()))) before = ""; // (it has the whole speech again)
        else if (!was.isEmpty() && !carriesOn(is, was, now - changedAt)) before = all();
        part = t;
        changedAt = now;
        return all();
    }

    /** All that was heard so far. */
    String all() {
        return join(before, part);
    }

    /** One part after another, with no space between them in Japanese, say. */
    static String join(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return a + b;
        boolean close = unspaced(a.codePointBefore(a.length())) && unspaced(b.codePointAt(0));
        return a + (close ? "" : " ") + b;
    }

    /** The same part, longer or corrected (not the next one). */
    private static boolean carriesOn(List<String> is, List<String> was, long since) {
        if (is.isEmpty()) return true;
        if (covers(is, was)) return true;
        if (was.size() <= 2) {
            String a = was.get(0), b = is.get(0);
            return since < SETTLED_MS || a.startsWith(b) || b.startsWith(a);
        }
        // (its beginning is the same, and it didn't shrink to a few words: a correction further on)
        return is.get(0).equals(was.get(0)) && is.size() * 2 > was.size();
    }

    /** At least half of these words are in it. */
    private static boolean covers(List<String> is, List<String> was) {
        Map<String, Integer> left = new HashMap<>();
        for (String w : is) left.merge(w, 1, Integer::sum);
        int kept = 0;
        for (String w : was) {
            Integer n = left.get(w);
            if (n == null || n == 0) continue;
            left.put(w, n - 1);
            kept++;
        }
        return kept * 2 >= was.size();
    }

    /** Its words without case and punctuation; in a script written without spaces, its characters. */
    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        String t = s.toLowerCase(Locale.ROOT);
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            int type = Character.getType(c);
            boolean mark = type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
            if (Character.isLetterOrDigit(c) && !unspaced(c) || mark) {
                w.appendCodePoint(c);
                continue;
            }
            if (w.length() > 0) out.add(w.toString());
            w.setLength(0);
            if (unspaced(c)) out.add(new String(Character.toChars(c)));
        }
        if (w.length() > 0) out.add(w.toString());
        return out;
    }

    private static boolean unspaced(int c) {
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                || s == Character.UnicodeScript.KATAKANA || s == Character.UnicodeScript.THAI
                || c == 0x3001 || c == 0x3002 || c == 0x30FC; // (、。 and the long vowel ー belong to Japanese)
    }
}
