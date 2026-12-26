package app.buddy.assistant;

/** See tools/stroke-press-test.sh. A 1080 x 2400 screen at density 3, with a button 900 wide and 150 high. */
public final class StrokePressTest {
    private static int bad;

    public static void main(String[] a) {
        StrokePress b = button();
        is("a tap", true, b.presses(500, 1000, 500, 1000, 60));
        is("a short stroke", true, b.presses(500, 1000, 515, 1000, 100));
        is("along the button", true, b.presses(200, 1000, 800, 1000, 100));
        is("up, still in it", true, b.presses(500, 1060, 500, 990, 100));
        is("ends a bit beside it", true, b.presses(200, 1000, 1000, 1000, 100));
        is("ends well beside it", false, b.presses(200, 1000, 1060, 1000, 100));
        is("leaves it upwards", false, b.presses(500, 1000, 500, 400, 350));
        is("hardly moves for long", true, b.presses(500, 1000, 500, 900, 3000));
        is("a slow drag", false, b.presses(500, 1800, 500, 400, 3000));

        b = button();
        b.vertical = true;
        is("a list moves with it", false, b.presses(500, 1070, 500, 950, 300));
        is("too little for the list", true, b.presses(500, 1060, 500, 1020, 300));
        is("sideways in a list", true, b.presses(200, 1000, 800, 1000, 300));
        is("held in a list", true, b.presses(500, 1070, 500, 1020, 1500));

        b = button();
        b.sideways = true;
        is("a button in a pager", true, b.presses(200, 1000, 800, 1000, 300));
        b.top = 200;
        b.bottom = 2200;
        is("a page in a pager", false, b.presses(900, 1000, 200, 1000, 300));
        is("up on that page", true, b.presses(500, 1600, 500, 800, 300));

        b = button();
        b.web = true;
        is("a web page's button", false, b.presses(200, 1000, 800, 1000, 100));
        is("a tap on a web page", true, b.presses(200, 1000, 205, 1000, 100));

        b = button();
        b.checkable = true;
        is("a switch dragged past its edge", true, b.presses(900, 1000, 1079, 1000, 200));
        is("a scroll from a switch", false, b.presses(900, 1000, 900, 300, 350));

        is("unread, a scroll", false, StrokePress.blind(500, 1800, 500, 700, 3));
        is("unread, sideways", true, StrokePress.blind(200, 1000, 800, 1000, 3));
        is("unread, short", true, StrokePress.blind(500, 1000, 500, 900, 3));

        BlindTaps t = new BlindTaps();
        is("not asked yet", false, t.allowed("chat|run", "app", 1000));
        t.allow("chat|run", "app", 1000);
        is("allowed", true, t.allowed("chat|run", "app", 1000 + BlindTaps.VALID_MS - 1));
        is("over", false, t.allowed("chat|run", "app", 1000 + BlindTaps.VALID_MS));
        is("another app", false, t.allowed("chat|run", "other", 2000));
        is("the next run", false, t.allowed("chat|next", "app", 2000));

        System.out.println(bad == 0 ? "stroke press: OK" : "stroke press: " + bad + " wrong");
        if (bad > 0) System.exit(1);
    }

    private static StrokePress button() {
        StrokePress p = new StrokePress();
        p.left = 90;
        p.right = 990;
        p.top = 930;
        p.bottom = 1080;
        p.slop = 24;
        p.longPressMs = 400;
        p.screenHeight = 2400;
        return p;
    }

    private static void is(String what, boolean want, boolean got) {
        if (want == got) return;
        bad++;
        System.out.println("WRONG: " + what + ": " + got);
    }
}
