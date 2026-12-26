package app.buddy.assistant;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Checks Redrawn on a computer: tools/redrawn-test.sh. */
public class RedrawnTest {
    static int bad, n;

    static void is(String what, Object got, Object want) {
        n++;
        if (got.equals(want)) return;
        bad++;
        System.out.println("FAIL " + what + ": " + got + ", " + want + " expected");
    }

    static Redrawn.Item item(int window, String app, String type, String text, String desc, String place, String state) {
        return new Redrawn.Item(window, app, type, text, desc, place, state, false);
    }

    static Redrawn.Item button(String text, String place) {
        return item(7, "com.shop", "Button", text, null, place, "click");
    }

    static Redrawn.Item field(String text) {
        return new Redrawn.Item(7, "com.shop", "EditText", text, null, "0 900 800 1000", "edit", true);
    }

    static final String AT = "10 10 90 50", BELOW = "10 60 90 100";
    static final Redrawn.Item NEXT = button("Next", AT), TITLE = button("Step 2", "0 0 100 9");

    /** NEXT was read beside others: where is it among now? */
    static void find(String what, int want, Redrawn.Item... now) {
        is(what, Redrawn.find(NEXT, Arrays.asList(TITLE, NEXT), Arrays.asList(now)), want);
    }

    static void page(String what, boolean want, List<Redrawn.Item> then, Redrawn.Item... now) {
        is(what, Redrawn.samePage(7, then, Arrays.asList(now)), want);
    }

    public static void main(String[] a) {
        find("drawn again", 1, TITLE, button("Next", AT));
        find("the rest of the page moved on", 1, button("Step 3", "0 0 100 9"), button("Next", AT));
        find("another window has the label too", 0, button("Next", AT), item(8, "com.shop", "Button", "Next", null, AT, "click"));

        // anything else about it
        find("gone", -1, TITLE);
        find("another label", -1, button("Next page", AT));
        find("another case", -1, button("NEXT", AT));
        find("another place", -1, button("Next", BELOW));
        find("another size", -1, button("Next", "10 10 90 51"));
        find("another class", -1, item(7, "com.shop", "TextView", "Next", null, AT, "click"));
        find("another app", -1, item(7, "com.evil", "Button", "Next", null, AT, "click"));
        find("another window", -1, item(8, "com.shop", "Button", "Next", null, AT, "click"));
        find("switched on meanwhile", -1, item(7, "com.shop", "Button", "Next", null, AT, "click checked"));
        find("another description", -1, item(7, "com.shop", "Button", "Next", "Next song", AT, "click"));

        // the label twice, now or then, in whatever part of whatever element
        find("twice now", -1, button("Next", AT), button("Next", BELOW));
        find("twice now, as a text", -1, button("Next", AT), item(7, "com.shop", "TextView", "Next", null, BELOW, ""));
        find("twice now, as a description", -1, button("Next", AT), item(7, "com.shop", "ImageView", null, "Next", BELOW, ""));
        Redrawn.Item delete = button("Delete", AT);
        is("the row below moved up", Redrawn.find(delete, Arrays.asList(delete, button("Delete", BELOW)),
                Collections.singletonList(button("Delete", AT))), -1);

        // nothing to tell it by, or nowhere to be seen
        Redrawn.Item blank = button(" ", AT), nowhere = button("Next", "");
        is("no label", Redrawn.find(blank, Collections.singletonList(blank), Collections.singletonList(button(" ", AT))), -1);
        is("no place", Redrawn.find(nowhere, Collections.singletonList(nowhere), Collections.singletonList(nowhere)), -1);

        // what a risky button stands beside
        Redrawn.Item what = button("Delete “Rome”?", "0 0 100 9"), icon = button(null, BELOW);
        List<Redrawn.Item> then = Arrays.asList(what, delete, icon, field("Message"));
        page("the same page", true, then, what, delete, field("Message"));
        page("text typed since", true, then, what, delete, field("Hello"));
        page("a window over it", true, then, item(8, "android", "TextView", "12:31", null, "0 0 9 9", ""), what, delete);
        page("deletes something else", false, then, button("Delete “Paris”?", "0 0 100 9"), delete);
        page("a text more", false, then, what, button("and 3 more", BELOW), delete);
        page("a text less", false, then, delete);

        System.out.println("redrawn: " + n + " cases, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
