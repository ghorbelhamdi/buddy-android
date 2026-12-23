package app.buddy.assistant;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Which of Buddy's notices get a Reply button and where what is written there goes (ReplyNotices posts and receives
 * them). No Android here: tools/notice-test.sh runs it.
 */
final class NoticeReply {
    /** What becomes of a reply. */
    enum Goes {
        /** To its question's card if that still waits, else to the chat as the user's own message. */
        CHAT,
        /** Nothing was written. */
        EMPTY,
        /** The switch was turned off after the notice came. */
        OFF,
        /** The chat was deleted, or is none that takes replies. */
        GONE
    }

    /**
     * Android cuts a notification's text after 1024 characters, at its end; what an answer comes down to, or asks, is at
     * its end.
     */
    static final int TEXT_MAX = 1000;

    /** Replies' own numbers. From the clock, as Cards.Card's: one left from an earlier process names none of these. */
    private static final AtomicLong MADE = new AtomicLong(System.currentTimeMillis());
    private static final Set<Long> USED = new HashSet<>();

    private NoticeReply() {
    }

    static long number() {
        return MADE.incrementAndGet();
    }

    /** The first reply with this number? Only the first counts. */
    static synchronized boolean first(long number) {
        return USED.add(number);
    }

    /**
     * May a chat take replies from its notices? hidden: it or the chat it belongs to is incognito. helper: a sub-agent's
     * chat, which nobody writes in.
     */
    static boolean chat(boolean hidden, boolean helper) {
        return !hidden && !helper;
    }

    /**
     * Does a card's notice get a Reply? Only a question's: an approval never, nor one that is answered in Buddy only
     * (pairing, a setting), one about money, or one with a step on the screen to do first (not open).
     */
    static boolean card(boolean chatTakes, boolean question, boolean open, boolean buddyOnly, boolean money) {
        return chatTakes && question && open && !buddyOnly && !money;
    }

    /** on: the switch, now. taken: is there a chat with its id, and may it take replies (see chat)? */
    static Goes goes(boolean on, boolean taken, String words) {
        if (!on) return Goes.OFF;
        if (!taken) return Goes.GONE;
        return words.isEmpty() ? Goes.EMPTY : Goes.CHAT;
    }

    static String words(CharSequence written) {
        return written == null ? "" : written.toString().trim();
    }

    /** The question's option these words are, or null: then they are an answer of the user's own. */
    static String option(List<String> options, String words) {
        if (options != null) for (String o : options) if (o != null && o.trim().equals(words)) return o;
        return null;
    }

    /** The ready answers: a question's own options, as they are, else the ones that suit any answer. */
    static List<String> choices(List<String> options, String... any) {
        List<String> l = new ArrayList<>();
        if (options != null) for (String o : options) if (o != null && !o.trim().isEmpty()) l.add(o);
        if (l.isEmpty()) l.addAll(java.util.Arrays.asList(any));
        return l;
    }

    /** The end of a text longer than a notice holds, from the start of a word. */
    static String end(String text, int max) {
        String t = text.trim();
        if (t.length() <= max) return t;
        int from = t.length() - max + 1; // (one for the dots)
        for (int i = from; i < from + 80 && i < t.length(); i++) {
            if (!Character.isWhitespace(t.charAt(i))) continue;
            from = i;
            break;
        }
        if (Character.isLowSurrogate(t.charAt(from))) from++; // (no word ends there: not inside an emoji)
        return "\u2026" + t.substring(from).trim();
    }
}
