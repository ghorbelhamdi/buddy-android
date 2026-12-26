package app.buddy.assistant;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * What the user reads before a yes says what will happen: a card's text, a command on it and a button's name. Characters
 * that nobody sees, or that change the order of what stands beside them, are left out or shown by their number,
 * "[U+202E]". What people really write stays as it is: Arabic, Hebrew, Persian and Urdu with the marks they use, the
 * joiners of Persian and of India's scripts, and emoji made of several.
 *
 * Plain Java: tools/seen-text-test.sh runs it.
 */
final class SeenText {
    private enum How { TEXT, COMMAND, LABEL }

    private static final int ZWNJ = 0x200c, ZWJ = 0x200d;
    private static final int LRE = 0x202a, RLE = 0x202b, PDF = 0x202c, LRO = 0x202d, RLO = 0x202e;
    private static final int LRI = 0x2066, RLI = 0x2067, FSI = 0x2068, PDI = 0x2069;

    private SeenText() {
    }

    /** A card's text. Each line by itself, as text is laid out. Doing it again changes nothing. */
    static String of(String s) {
        if (s == null || plain(s)) return s;
        return lines(s.replace("\r\n", "\n").replaceAll("[\\r\\u000b\\f\\u0085\\u2028\\u2029]", "\n"), How.TEXT, false);
    }

    /**
     * A command on a card: nothing in it stays unseen, as a shell reads all of it. rtl: the app's language is written from
     * right to left; the command isn't.
     */
    static String command(String s, boolean rtl) {
        if (plain(s) && !rtl) return s;
        return lines(s.replace("\r\n", "\n"), How.COMMAND, rtl);
    }

    /** A button's name: only what is seen of it, in the order it is written, for its words and for the card. */
    static String label(String s) {
        return s == null || plain(s) ? s : line(s, How.LABEL);
    }

    /** Nothing to look at: the usual text. */
    private static boolean plain(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 ? c != '\n' && c != '\t' : c >= 0x7f) return false;
        }
        return true;
    }

    private static String lines(String s, How how, boolean rtl) {
        String[] all = s.split("\n", -1);
        for (int i = 0; i < all.length; i++) {
            all[i] = line(all[i], how);
            if (how == How.COMMAND && !all[i].isEmpty() && (rtl || hasRtl(all[i])))
                all[i] = new String(Character.toChars(LRI)) + all[i] + new String(Character.toChars(PDI));
        }
        return String.join("\n", all);
    }

    private static String line(String l, How how) {
        int[] c = l.codePoints().toArray();
        boolean[] keep = how == How.TEXT ? directions(c) : new boolean[c.length];
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < c.length; i++) {
            int x = c[i];
            if (x < 0x20 || x >= 0x7f && x < 0xa0 || x == 0x2028 || x == 0x2029) {
                if (x == '\t') out.append('\t');
                else if (how == How.LABEL) out.append(' ');
                else mark(out, x);
            } else if (directs(x) || unseen(x) || x == ZWNJ || x == ZWJ || selects(x) || tag(x)) {
                if (keep[i] || (x == ZWNJ || x == ZWJ) && joins(c, i) || selects(x) && drawn(c, i) || tag(x) && flag(c, i)) out.appendCodePoint(x);
                else if (how == How.COMMAND || how == How.TEXT && (x == LRO || x == RLO)) mark(out, x);
            } else {
                out.appendCodePoint(x);
            }
        }
        return out.toString();
    }

    private static void mark(StringBuilder out, int x) {
        out.append(String.format(java.util.Locale.ROOT, "[U+%04X]", x));
    }

    // ------------------------------------------------------------ the order

    private static boolean directs(int x) {
        return x == 0x200e || x == 0x200f || x == 0x61c || x >= LRE && x <= RLO || x >= LRI && x <= PDI;
    }

    /**
     * Which of the marks for the writing direction stay: a pair around words, unless it turns words round that aren't
     * written from right to left, and a single one beside a right-to-left word, as in "+972" after Hebrew. Never one that
     * overrides the order of the letters.
     */
    private static boolean[] directions(int[] c) {
        boolean[] keep = new boolean[c.length];
        Deque<Integer> open = new ArrayDeque<>();
        for (int i = 0; i < c.length; i++) {
            int x = c[i];
            if (x == 0x200e || x == 0x200f || x == 0x61c) keep[i] = strong(c, i, -1) == 1 || strong(c, i, 1) == 1;
            else if (x >= LRE && x <= RLO && x != PDF || x >= LRI && x <= FSI) open.push(i);
            else if (x == PDF) {
                if (!open.isEmpty() && c[open.peek()] < LRI) pair(c, keep, open.pop(), i);
            } else if (x == PDI) {
                while (!open.isEmpty() && c[open.peek()] < LRI) open.pop(); // (ends with what is around it)
                if (!open.isEmpty()) pair(c, keep, open.pop(), i);
            }
        }
        return keep;
    }

    private static void pair(int[] c, boolean[] keep, int from, int to) {
        int x = c[from];
        keep[from] = keep[to] = x != LRO && x != RLO && (x != RLE && x != RLI || strong(c, from, 1) == 1);
    }

    /** The direction of the next letter from i on that way: 1 from right to left, -1 from left to right, 0 none. */
    private static int strong(int[] c, int i, int way) {
        for (i += way; i >= 0 && i < c.length; i += way) {
            if (directs(c[i])) continue;
            byte d = Character.getDirectionality(c[i]);
            if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return 1;
            if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return -1;
        }
        return 0;
    }

    private static boolean hasRtl(String l) {
        return l.codePoints().anyMatch(x -> strong(new int[]{x}, -1, 1) == 1);
    }

    // ------------------------------------------------------------ what nobody sees

    /** Spaces without width, invisible operators, a hyphen that shows only at a line's end. */
    private static boolean unseen(int x) {
        return x == 0xad || x == 0x34f || x == 0x180e || x == 0x200b || x >= 0x2060 && x <= 0x2064 || x >= 0x206a && x <= 0x206f || x == 0xfeff
                || x >= 0xfff9 && x <= 0xfffb;
    }

    /** Does the joiner at i shape the letters beside it, or make one emoji of two? */
    private static boolean joins(int[] c, int i) {
        int before = i - 1, after = i + 1;
        while (before >= 0 && selects(c[before])) before--;
        if (before >= 0 && (c[before] == ZWNJ || c[before] == ZWJ)) return false;
        int a = before < 0 ? ' ' : c[before], b = after < c.length ? c[after] : ' ';
        if (c[i] == ZWJ && emoji(a) && emoji(b)) return true;
        while (before > 0 && Character.UnicodeScript.of(c[before]) == Character.UnicodeScript.INHERITED) before--; // (an accent: whose?)
        return shapes(before < 0 ? ' ' : c[before]) || shapes(b);
    }

    /** A letter of a script whose letters change their shape beside others. */
    private static boolean shapes(int x) {
        if (!Character.isLetter(x) && Character.getType(x) != Character.NON_SPACING_MARK && Character.getType(x) != Character.COMBINING_SPACING_MARK) return false;
        switch (Character.UnicodeScript.of(x)) {
            case LATIN:
            case GREEK:
            case CYRILLIC:
            case HAN:
            case HIRAGANA:
            case KATAKANA:
            case HANGUL:
            case COMMON:
            case INHERITED: return false;
            default: return true;
        }
    }

    private static boolean emoji(int x) {
        return x >= 0x1f000 && x < 0x1fc00 || x >= 0x2190 && x < 0x2c00;
    }

    /** Says how the sign before it is drawn. */
    private static boolean selects(int x) {
        return x >= 0xfe00 && x <= 0xfe0f || x >= 0xe0100 && x <= 0xe01ef;
    }

    private static boolean drawn(int[] c, int i) {
        if (i == 0) return false;
        int x = c[i - 1];
        return x >= 0x80 ? !selects(x) && !directs(x) && !unseen(x) && x != ZWJ && x != ZWNJ : x >= '0' && x <= '9' || x == '#' || x == '*';
    }

    /** The letters of a flag, as Scotland's: unseen behind a black one, and closed. */
    private static boolean tag(int x) {
        return x >= 0xe0000 && x <= 0xe007f;
    }

    private static boolean flag(int[] c, int i) {
        int from = i, to = i;
        while (from > 0 && tag(c[from - 1])) from--;
        while (to + 1 < c.length && tag(c[to + 1])) to++;
        return from > 0 && c[from - 1] == 0x1f3f4 && c[to] == 0xe007f && to - from <= 6;
    }
}
