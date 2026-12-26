package app.buddy.assistant;

/**
 * The texts beside a button that say what it is for: the name in the row of a Delete, the amount above a Pay. Buddy MCP
 * compares them after the user's answer (Risk.seen). They are those of the nearest part around the button that shows any
 * text besides the button's own, at most LEVELS up, and never beyond an item of a list, as the next item is about something
 * else. A part with more than MOST characters is no row but a page, whose texts change by themselves: then there are none.
 *
 * Plain Java with nothing of Android in it, so tools/risk-hold-test.sh runs it on a computer.
 */
final class RowText {
    static final int LEVELS = 3, MOST = 300;
    /** A part with more pieces than this is no row either. */
    private static final int PIECES = 400;

    /** One part of the screen. */
    interface Part {
        /** What is around it; null: nothing. */
        Part parent();

        int children();

        /** The piece inside it at this place; null: it can't be told. */
        Part child(int i);

        /** What it says itself, its text and its description; each may be null. */
        CharSequence[] says();

        /** It is one of a list's items, with others beside it. */
        boolean listItem();

        boolean same(Part other);
    }

    private RowText() {
    }

    /** The texts, a line each; "" without any. */
    static String of(Part button) {
        Part inner = button;
        for (int up = 0; up < LEVELS && !inner.listItem(); up++) {
            Part around = inner.parent();
            if (around == null) return "";
            StringBuilder beside = new StringBuilder();
            int[] left = {PIECES, MOST};
            boolean small = add(around, button, beside, left);
            if (beside.length() > 0) return small ? beside.toString() : "";
            if (!small) return "";
            inner = around;
        }
        return "";
    }

    /** Does p show two texts or more, as a row of a list does and a button doesn't? The price on a button isn't one. */
    static boolean several(Part p) {
        return several(p, new java.util.HashSet<>(), new int[]{40}, 0);
    }

    private static boolean several(Part p, java.util.Set<String> texts, int[] left, int depth) {
        if (p == null || left[0]-- <= 0 || depth > 60) return false;
        String s = p.says()[0] == null ? "" : p.says()[0].toString().trim();
        if (s.matches("(?s).*\\p{L}.*") && !s.matches("(?s).*\\p{Sc}.*")) texts.add(s); // (an icon or a counter says nothing)
        for (int i = 0; texts.size() < 2 && i < p.children() && left[0] > 0; i++) several(p.child(i), texts, left, depth + 1);
        return texts.size() > 1;
    }

    /**
     * Adds what p and its pieces say, but not what the button does, whose length counts all the same. left: how many
     * pieces and characters more there may be. False: there are more.
     */
    private static boolean add(Part p, Part button, StringBuilder beside, int[] left) {
        return add(p, button, beside, left, false, 0);
    }

    private static boolean add(Part p, Part button, StringBuilder beside, int[] left, boolean own, int depth) {
        if (p == null) return true;
        if (left[0]-- <= 0 || depth > 60) return false;
        own |= p.same(button);
        for (CharSequence says : p.says()) {
            String s = says == null ? "" : says.toString().trim();
            if (s.isEmpty()) continue;
            if (!own) beside.append(beside.length() > 0 ? "\n" : "").append(s);
            if ((left[1] -= s.length()) < 0) return false;
        }
        for (int i = 0; i < p.children(); i++) if (!add(p.child(i), button, beside, left, own, depth + 1)) return false;
        return true;
    }
}
