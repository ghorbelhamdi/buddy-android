package app.buddy.assistant;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Whose words are in the bubble's message box: the panel has one box for all chats. When another chat's card takes the
 * panel over while the user is writing, the words wait with the chat they were in and come back with it, so they never
 * go to the chat that asks. Opening another chat by hand takes the words along, except an incognito chat's, which stay
 * with it. Kept in memory only. Chats are named by their id. Plain Java, tested by tools/drafts-test.sh.
 */
final class Drafts {
    /** What the box holds: its text, and the message quoted over it (null: none). */
    static final class Words {
        final String text, quote;
        /** The chat the text was typed in, when it isn't the one the box is for (null: that one). */
        private final String owner;

        Words(String text, String quote) {
            this(text, quote, null);
        }

        private Words(String text, String quote, String owner) {
            this.text = text;
            this.quote = quote;
            this.owner = owner;
        }

        boolean none() {
            return text.trim().isEmpty() && quote == null;
        }
    }

    /** Is this chat still there (not deleted), or does this card still wait? What waits for one that's gone goes. */
    private final Predicate<String> there;
    /** Words that wait for their chat to be shown again (or for the card they were typed for: see lend). */
    private final Map<String, Words> away = new HashMap<>();
    /** The chat the box is for (null: none yet). */
    private String chat;
    /** The words in the box when that chat was shown, and the chat they were typed in. */
    private String entered = "", owner;
    /** The chat a card took the panel from while the user was writing in it: it comes back once no card waits. */
    private String from;
    /** The card (or its chat) the box answers now instead of being the shown chat's (null: none). */
    private String lent;

    Drafts(Predicate<String> there) {
        this.there = there;
    }

    /**
     * The user opened this chat, or it is drawn again: what its box holds now. incognito: the chat left is. stay: what
     * the box holds waits for the chat left, a half-typed answer to its question or words said in it (see Bubble.boxTo).
     */
    Words show(String now, boolean incognito, boolean stay, Words box) {
        if (now.equals(chat)) return lent != null ? box : hold(new Words(box.text, box.quote, owner(box)));
        from = null; // (the user went on by hand: no chat comes back by itself any more)
        return move(now, stay, incognito, box);
    }

    /** A card shows the chat that asks. writing: the box is in use though it's empty (the mic's bar is up). */
    Words card(String now, boolean writing, Words box) {
        if (from == null && (writing || !box.none())) from = chat;
        return move(now, true, false, box);
    }

    /** Does a chat come back once no card waits? */
    boolean leadsBack() {
        return from != null && !from.equals(chat) && there.test(from);
    }

    /**
     * No card waits any more: the chat that comes back now (see back), or null. shown: the chat selected; when it isn't
     * the one the box is for, the user picked it meanwhile and it stays.
     */
    String home(String shown) {
        String f = leadsBack() && shown.equals(chat) ? from : null;
        from = null;
        return f;
    }

    /** That chat is shown again: its words come back, and what was typed for the card's chat stays with that one. */
    Words back(String home, Words box) {
        return move(home, true, false, box);
    }

    /** The box answers a card now, and not in the chat that asks: the shown chat's words are put away till giveBack. */
    boolean hasParked() { return !away.isEmpty() || lent != null; }

    boolean lent() {
        return lent != null;
    }

    /**
     * key: the card, or its chat. What was half typed for it before comes back into the box. A quote waiting with it is
     * that chat's own and waits on: in the box, it would stay there for the shown chat once the card is over.
     */
    Words lend(String key, Words box) {
        park(chat, new Words(box.text, box.quote, owner(box)));
        lent = key;
        Words w = away.remove(key);
        if (w == null) return new Words("", null);
        if (w.quote != null) away.put(key, new Words("", w.quote, key));
        return new Words(w.text, null);
    }

    /** The box is the shown chat's again. What was half typed for the card waits, unless the card is gone. */
    Words giveBack(Words box) {
        park(lent, new Words(box.text, null, lent));
        lent = null;
        forgetGone();
        Words w = away.remove(chat);
        return hold(w != null ? w : new Words("", box.quote));
    }

    private Words move(String now, boolean stay, boolean incognito, Words box) {
        if (lent != null) { // (the words in it are the card's, whichever chat shows; that chat's own were put away)
            chat = now;
            return new Words(box.text, null);
        }
        String whose = owner(box);
        Words in = new Words(box.text, null, whose); // (a quote belongs to the chat it was taken from)
        if (chat != null && (stay || incognito && chat.equals(whose))) {
            park(chat, new Words(box.text, stay ? box.quote : null, whose));
            in = new Words("", null);
        }
        chat = now;
        forgetGone();
        // (only when nothing else came along: with other words in the box, the chat's own wait for the next time)
        if (in.text.isEmpty() && away.containsKey(now)) in = away.remove(now);
        return hold(in);
    }

    /** The chat the words in the box were typed in. */
    private String owner(Words box) {
        if (box.text.isEmpty()) return null;
        return chat == null || box.text.equals(entered) ? owner : chat;
    }

    private Words hold(Words w) {
        entered = w.text;
        owner = w.text.isEmpty() ? null : w.owner != null ? w.owner : chat;
        return w;
    }

    private void park(String key, Words w) {
        if (w.text.isEmpty() && w.quote == null || !there.test(key)) return;
        Words was = away.get(key);
        if (was != null) { // (words that already waited there aren't lost: these go under them)
            w = new Words(was.text.isEmpty() ? w.text : w.text.isEmpty() ? was.text : was.text + "\n" + w.text,
                    w.quote != null ? w.quote : was.quote, key);
        }
        away.put(key, w);
    }

    private void forgetGone() {
        away.keySet().removeIf(k -> !there.test(k));
    }
}
