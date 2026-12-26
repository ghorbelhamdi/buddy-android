package app.buddy.assistant;

/** The chat's page with a card that waits: Send stays on it whatever the height (tools/card-room-test.sh). */
public class CardRoomTest {
    static int n, bad;

    static void check(boolean ok, String what) {
        n++;
        if (ok) return;
        bad++;
        System.out.println("FAILED " + what);
    }

    public static void main(String[] a) {
        int least = 72, pills = 46;
        for (int over = 1; over <= 700; over += 3) for (int text : new int[]{0, 24, 72, 100, 240}) for (int line : new int[]{0, 60}) {
            int card = text + 182;
            CardRoom r = new CardRoom(over, text, least, pills, line, card);
            String what = over + " over, text " + text + ", line " + line;
            int saved = (r.noPills ? pills : 0) + (r.noLine ? line : 0)
                    + (r.card != CardRoom.ANY ? card - r.card : r.text != CardRoom.ANY ? text - r.text : 0);
            check(saved >= Math.min(over, card - Math.min(card, least) + pills + line), what + ": still over, saved " + saved);
            check(r.text == CardRoom.ANY || r.text >= Math.min(text, least), what + ": the text too low");
            check(r.card == CardRoom.ANY || r.noPills && (line == 0 || r.noLine), what + ": the card scrolls too early");
            check(!r.noLine || r.noPills, what + ": the line goes before the pills");
            check(line > 0 || !r.noLine, what + ": the line must stay");
            check(r.card == CardRoom.ANY || r.text == CardRoom.ANY, what + ": two things scroll");
        }
        CardRoom r = new CardRoom(30, 110, least, pills, 60, 292);
        check(!r.noPills && !r.noLine && r.text == 80, "a long text gives way alone");
        r = new CardRoom(35, 62, least, pills, 60, 244); // two lines, the keyboard open on a small phone
        check(r.noPills && !r.noLine && r.text == CardRoom.ANY && r.card == CardRoom.ANY, "the pills go, Stop stays");
        System.out.println(n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
