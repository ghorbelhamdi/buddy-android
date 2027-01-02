package app.buddy.assistant;

import java.util.Collection;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * How much of a long chat stays drawn in the bubble, and how far back that goes. A row is a view in the bubble's list; a
 * message can have several rows or none, and a folded turn has many messages in few rows, so the two are never counted as
 * one. Plain rules, without Android: tools/old-rows-test.sh runs them.
 */
final class OldRows {
    private OldRows() {
    }

    /**
     * How many of the oldest rows go: whole turns, as long as at least keep rows stay. One longer than that stays whole
     * until enough came after it. Only a list of more than most rows is cut inside a turn, between two messages: an agent
     * can go on by itself for days without a message of the user's.
     *
     * of: each row's message, from the top (null: a row of none, as the menu under a message); begins: a turn begins with
     * this message; held: the row at this place can't go yet.
     */
    static <M> int cut(List<M> of, int keep, int most, Predicate<M> begins, IntPredicate held) {
        int turn = 0, message = 0;
        M above = null;
        for (int i = 0; i < of.size() && of.size() - i >= keep; i++) {
            M m = of.get(i);
            if (m != null && above != null && m != above) {
                message = i;
                if (begins.test(m)) turn = i;
            }
            if (held.test(i)) break;
            if (m != null) above = m;
        }
        return turn > 0 || of.size() <= most ? turn : message;
    }

    /**
     * How many of the chat's latest messages are drawn: from its first one that has a row (drawn: the rows' messages).
     * What came since counts, what was cut or has left the chat doesn't. None has a row: none.
     */
    static <M> int back(List<M> chat, Collection<M> drawn, int none) {
        for (int i = 0; i < chat.size(); i++) if (drawn.contains(chat.get(i))) return chat.size() - i;
        return none;
    }

    /**
     * How many of the latest messages are drawn when a chat read at its end is drawn again (a picker over it closed, say):
     * as many as were (back), at least a page. So what the user brought back stays, and a turn isn't cut in the middle.
     * Not more than most messages, as drawing thousands at once is slow: then from the first turn that begins among
     * those with a page left, or that page when none does.
     */
    static <M> int again(List<M> chat, int back, int page, int most, Predicate<M> begins) {
        if (back <= most) return Math.max(page, back);
        for (int n = most; n >= page; n--) if (begins.test(chat.get(chat.size() - n))) return n;
        return page;
    }

    /**
     * The list has scrolled: is the user at its end now, or near it, so that it follows what comes (and its oldest rows
     * go)? After "Show earlier messages" (readBack) only once they go down there. Further up while still near the end
     * isn't that, nor is a list moved because the keyboard went or a card in it closed: what was just brought back would
     * go again.
     *
     * before, now: where it was scrolled to and is; end: as far as it goes; near: this close to it counts.
     */
    static boolean atEnd(boolean readBack, int before, int now, int end, int near) {
        if (now < end - near) return false;
        return !readBack || now > before && (now >= end || before < end - near);
    }
}
