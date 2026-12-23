package app.buddy.assistant;

import java.util.Arrays;

public final class TableFitTest {
    private static int n, bad;

    private static void is(String what, Object want, Object got) {
        n++;
        if (!want.equals(got)) { bad++; System.out.println("FAIL " + what + ": wanted " + want + ", got " + got); }
    }

    private static String w(int[] least, int[] natural, int room) { return Arrays.toString(TableFit.widths(least, natural, room)); }

    private static String pieces(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0, e; i < s.length(); i = e) { e = TableFit.pieceEnd(s, i); b.append('[').append(s, i, e).append(']'); }
        return b.toString();
    }

    public static void main(String[] a) {
        is("room for all: natural widths", "[30, 100, 80]", w(new int[]{30, 60, 60}, new int[]{30, 100, 80}, 300));
        is("exactly fits", "[30, 100]", w(new int[]{30, 60}, new int[]{30, 100}, 130));
        is("shared by what each would like", "[30, 90, 180]", w(new int[]{30, 60, 60}, new int[]{30, 160, 460}, 300));
        is("only the least fits", "[30, 60]", w(new int[]{30, 60}, new int[]{30, 900}, 90));
        is("can't fit", "null", w(new int[]{100, 100}, new int[]{200, 200}, 199));
        is("least above natural counts as natural", "[40, 60]", w(new int[]{64, 50}, new int[]{40, 200}, 100));
        for (int room = 200; room < 900; room += 7) {
            int[] r = TableFit.widths(new int[]{30, 70, 90}, new int[]{30, 400, 900}, room);
            int sum = r[0] + r[1] + r[2];
            is("never wider than " + room, true, sum <= room && sum > room - 3);
        }
        is("no columns", "[]", w(new int[0], new int[0], 10));
        is("huge widths", true, TableFit.widths(new int[]{10, 10}, new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE}, 1000) != null);
        is("words", "[Galaxy ][Watch8 ][40 ][mm]", pieces("Galaxy Watch8 40 mm"));
        is("an amount stays whole", "[from ][189,00 €]", pieces("from 189,00 €"));
        is("currency first", "[$ 189 ][new]", pieces("$ 189 new"));
        is("percent", "[8 % ][off]", pieces("8 % off"));
        is("hyphen between letters", "[sph-][communication]", pieces("sph-communication"));
        is("not in a range", "[24-29 ][Dec]", pieces("24-29 Dec"));
        is("lines", "[a\n][b]", pieces("a\nb"));
        is("only spaces", "[ ][ ]", pieces("  "));
        System.out.println("tablefit: " + n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
