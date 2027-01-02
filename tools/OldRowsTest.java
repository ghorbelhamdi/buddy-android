package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/** What goes from the top of the bubble's list, when, and how far back it is drawn then (OldRows), run by tools/old-rows-test.sh. */
public final class OldRowsTest {
    static final int KEEP = 150, MOST = 600;
    static int checks;

    static void ok(boolean b, String what) {
        checks++;
        if (!b) throw new AssertionError(what);
    }

    /** A message: "u…" is the user's and begins a turn. A row is its message. */
    static int cut(List<String> rows, int keep, int most, int heldFrom) {
        return OldRows.cut(rows, keep, most, m -> m.startsWith("u"), i -> i >= heldFrom);
    }

    static int cut(int keep, int most, int heldFrom, String... rows) {
        return cut(Arrays.asList(rows), keep, most, heldFrom);
    }

    static int again(List<String> chat, int back, int page, int most) {
        return OldRows.again(chat, back, page, most, m -> m.startsWith("u"));
    }

    static boolean at(boolean readBack, int before, int now) {
        return OldRows.atEnd(readBack, before, now, 1000, 160);
    }

    static int back(List<String> chat, List<String> rows) {
        return OldRows.back(chat, new HashSet<>(rows), KEEP);
    }

    public static void main(String[] a) {
        int none = Integer.MAX_VALUE;
        // whole turns only: the answer never stays without its question and its card
        ok(cut(3, 99, none, "u1", "c1", "a1", "u2", "c2", "a2") == 3, "the first turn goes");
        ok(cut(4, 99, none, "u1", "c1", "a1", "u2", "c2", "a2") == 0, "not when too few would stay");
        ok(cut(2, 99, none, "u1", "c1", "a1", "u2", "c2", "a2") == 3, "not into the second");
        ok(cut(1, 99, none, "u1", "a1", "u2", "a2", "u3") == 4, "two turns at once");
        ok(cut(2, 99, none, "u1", "u1", "u1") == 0, "a message with several rows is one");
        ok(cut(1, 99, none, "a1", "u2", "u2", "a2") == 1, "a page that began inside a turn");
        ok(cut(1, 99, none, "a1", null, "u2", "a2") == 2, "the menu under a message goes with it");
        ok(cut(1, 99, none, null, "u1", "a1") == 0, "a row over the first message is no turn");
        ok(cut(9, 99, none) == 0 && cut(1, 99, none, "u1") == 0, "a short list");
        // a turn that still changes stays, with all that is under it
        ok(cut(1, 99, 3, "u1", "a1", "u2", "c2", "u3", "a3") == 2, "up to the turn that works");
        ok(cut(1, 99, 0, "u1", "a1", "u2") == 0, "not from it on");
        // no message of the user's for very long: the list doesn't grow without an end
        ok(cut(2, 5, none, "u1", "c1", "a1", "b1", "d1") == 0, "a long turn stays whole");
        ok(cut(2, 5, none, "u1", "c1", "a1", "b1", "d1", "e1") == 4, "a much longer one doesn't");
        ok(cut(2, 5, none, "u1", "c1", "a1", "b1", "d1", "d1", "d1") == 4, "between two messages all the same");
        ok(cut(2, 5, 1, "u1", "c1", "a1", "b1", "d1", "e1") == 1, "nor what still changes");
        ok(cut(2, 5, none, "u1", "a1", "u2", "c2", "a2", "b2", "d2", "e2") == 2, "a whole turn first");

        // back: messages, not rows
        List<String> chat = Arrays.asList("u1", "s1", "s2", "s3", "a1", "u2", "s4", "a2");
        ok(back(chat, Arrays.asList("u2", "s4", "a2")) == 3, "from the first one left");
        ok(back(chat, Arrays.asList("s2", "s1", "a1", null, "u2", "s4", "a2")) == 7, "a card stands over words said before it");
        ok(back(chat, Arrays.asList("gone", "a1", "u2")) == 4, "one that left the chat doesn't count");
        ok(back(chat, Collections.<String>emptyList()) == KEEP && back(Collections.<String>emptyList(), Arrays.asList("gone")) == KEEP, "none");

        // drawn again at its end: from where it was
        ok(again(chat, 3, 2, 5) == 3 && again(chat, 5, 2, 5) == 5, "from the same message");
        ok(again(chat, 2, 4, 5) == 4, "a page at least");
        ok(again(chat, 8, 2, 5) == 3, "too many: from a turn's begin");
        ok(again(chat, 8, 4, 5) == 4, "none begins there with a page left: that page");
        ok(again(chat, 8, 2, 7) == 3 && again(chat, 8, 2, 8) == 8, "as far back as most allows");

        // the list goes 1000 far, and 160 before that is near its end
        ok(at(false, 500, 840) && at(false, 1000, 990) && !at(false, 1000, 839), "near its end or not");
        // "Show earlier messages" was pressed there
        ok(!at(true, 950, 940) && !at(true, 1000, 999), "reading further up, still near the end");
        ok(!at(true, 940, 945), "a finger that goes back a little");
        ok(!at(true, 1300, 1000), "the keyboard went: the list is moved to its end, not by the user");
        ok(!at(true, 300, 700) && at(true, 700, 850), "down there from further up");
        ok(at(true, 990, 1000), "down to the very end");
        ok(at(false, 1300, 1000), "without it, moved to its end is at its end");

        for (int seed = 0; seed < 300; seed++) use(new Random(seed));
        System.out.println("OldRows: " + checks + " checks ok");
    }

    /** The rows of the chat's messages from one on, as the bubble draws them: a turn's steps are a card and a box. */
    static List<String> draw(List<String> chat, int from) {
        List<String> rows = new ArrayList<>();
        String before = "";
        for (String m : chat.subList(from, chat.size())) {
            boolean step = m.startsWith("s");
            if (m.startsWith("u")) rows.addAll(Arrays.asList(m, m));
            else if (!step) rows.add(m);
            else if (!before.startsWith("s")) rows.addAll(Arrays.asList(m, m));
            before = m;
        }
        return rows;
    }

    /** A chat in use: turns of all lengths come, read at its end or further up, and "Show earlier messages" is pressed. */
    static void use(Random r) {
        List<String> chat = new ArrayList<>(), rows = new ArrayList<>();
        int id = 0;
        for (int turn = 0; turn < 120; turn++) {
            int was = chat.size();
            chat.add("u" + id++);
            for (int i = r.nextInt(4); i > 0; i--) {
                for (int k = r.nextInt(r.nextInt(10) == 0 ? 200 : 12); k > 0; k--) chat.add("s" + id++);
                chat.add("a" + id++);
            }
            rows.addAll(draw(chat, was));
            if (r.nextInt(3) > 0) { // read at its end: the oldest go
                int old = cut(rows, KEEP, MOST, works(rows, chat.get(was)));
                rows = new ArrayList<>(rows.subList(old, rows.size()));
                if (old > 0) ok(rows.size() >= KEEP && rows.get(0).startsWith("u"), "a whole turn on top, and enough of them");
                ok(cut(rows, KEEP, MOST, works(rows, chat.get(was))) == 0, "nothing more at once");
            }
            if (r.nextInt(12) == 0) {
                int first = chat.indexOf(rows.get(0)), from = Math.max(0, chat.size() - back(chat, rows) - KEEP);
                List<String> now = draw(chat, from);
                ok(from == Math.max(0, first - KEEP), "a page more than was there");
                ok(now.size() >= rows.size(), "never fewer rows");
                int whole = 0; // (a page that began inside a turn's steps: those now begin further up)
                while (!rows.get(whole).startsWith("u")) whole++;
                rows = rows.subList(whole, rows.size());
                ok(now.subList(now.size() - rows.size(), now.size()).equals(rows), "what was there is under it as it was");
                rows = now;
            }
            if (r.nextInt(8) == 0) { // drawn again at its end, as when a picker over it closes
                int first = chat.size() - back(chat, rows), n = again(chat, chat.size() - first, KEEP, MOST);
                List<String> now = draw(chat, Math.max(0, chat.size() - n));
                now = now.subList(cut(now, KEEP, MOST, Integer.MAX_VALUE), now.size());
                List<String> before = rows.subList(cut(rows, KEEP, MOST, Integer.MAX_VALUE), rows.size());
                if (chat.size() - first <= MOST) ok(now.size() >= before.size() && now.subList(now.size() - before.size(), now.size()).equals(before),
                        "all that was there still is, and whole turns");
                else ok(n <= MOST && n >= KEEP && (n == KEEP || now.get(0).startsWith("u")), "a long one from a turn's begin");
                rows = new ArrayList<>(now);
            }
        }
    }

    /** The turn that began with this message still changes: its first row under the message. */
    static int works(List<String> rows, String begins) {
        int i = rows.indexOf(begins);
        return i < 0 ? Integer.MAX_VALUE : i + 2;
    }
}
