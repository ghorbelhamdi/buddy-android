package app.buddy.assistant;

/** How wide a reply's table makes its columns, so it fits the screen when it can (TableScroll measures and applies). */
final class TableFit {
    private TableFit() {}

    /**
     * Each column's width: its natural one when they all fit in "room"; else each gets what it needs at least, and the
     * rest is shared by how much more each would like. Null: not even the least fits.
     */
    static int[] widths(int[] least, int[] natural, int room) {
        long all = 0, need = 0;
        for (int i = 0; i < natural.length; i++) {
            all += natural[i];
            need += Math.min(least[i], natural[i]);
        }
        if (all <= room) return natural.clone();
        if (need > room) return null;
        int[] w = new int[natural.length];
        long spare = room - need, wish = all - need;
        for (int i = 0; i < w.length; i++) {
            int l = Math.min(least[i], natural[i]);
            w[i] = l + (int) (spare * (natural[i] - l) / wish);
        }
        return w;
    }

    /** Where the piece of s that starts at "from" ends: the next place a line may break. An amount keeps its currency. */
    static int pieceEnd(CharSequence s, int from) {
        int n = s.length();
        for (int i = from; i < n; i++) {
            char ch = s.charAt(i);
            if (ch == '\n') return i + 1;
            if (ch == ' ' && !(i > from && i + 1 < n && amount(s.charAt(i - 1), s.charAt(i + 1)))) return i + 1;
            if ((ch == '-' || ch == '/') && i > from && i + 1 < n && Character.isLetter(s.charAt(i - 1))
                    && Character.isLetter(s.charAt(i + 1))) return i + 1;
        }
        return n;
    }

    private static boolean amount(char before, char after) {
        return Character.isDigit(before) && currency(after) || currency(before) && Character.isDigit(after);
    }

    private static boolean currency(char c) {
        return c == '%' || Character.getType(c) == Character.CURRENCY_SYMBOL;
    }
}
