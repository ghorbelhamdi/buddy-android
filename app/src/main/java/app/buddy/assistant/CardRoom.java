package app.buddy.assistant;

/**
 * How the chat's page finds room for a card that waits for the user when all of it is higher than the page (the keyboard
 * open, a small screen, large text): first the card's text gets lower and scrolls, then the pills under the title go,
 * then the line over the message box (only where the caller lets it), and only then the card scrolls as a whole. So the
 * message box and Send never leave the page. Heights in pixels.
 */
final class CardRoom {
    static final int ANY = Integer.MAX_VALUE;

    /** Not shown for now. */
    final boolean noPills, noLine;
    /** The highest the card's text and the card may be; ANY: as high as they are. */
    final int text, card;

    /**
     * over: how much higher than the page everything is, without the messages. text: the card's text as it is; least:
     * how low it may get before the rest gives way. line: 0 where it has to stay. card: the whole card.
     */
    CardRoom(int over, int text, int least, int pills, int line, int card) {
        int give = Math.max(0, text - least), left = over;
        noPills = pills > 0 && left > give;
        if (noPills) left -= pills;
        noLine = line > 0 && left > give;
        if (noLine) left -= line;
        boolean whole = left > give; // (one thing to scroll, not a text that scrolls inside a card that does)
        this.text = left <= 0 || whole ? ANY : text - left;
        this.card = whole ? Math.max(Math.min(card, least), card - left) : ANY; // (never out of sight itself)
    }
}
