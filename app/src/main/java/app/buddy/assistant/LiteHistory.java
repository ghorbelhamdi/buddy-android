package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * A lite chat's conversation so far, in words only (see ChatHub.liteHistory). Each message of a lite chat (a small
 * model, see Lite) is an OpenCode conversation of its own: given the earlier tasks with their steps and tool results,
 * an on-phone model tapped old element ids and lost the request it was on; given nothing, it couldn't follow "and
 * tomorrow?". So it gets what the user said and what the agent answered, and nothing of the screens and steps. The
 * agent's answer to a message is its words after that task's last step: what it said before a step narrates the step,
 * often with the element ids of a screen that is gone. Plain Java (tools/lite-history-test.sh runs it on a computer).
 */
final class LiteHistory {
    /** At most this many earlier exchanges (a user's message and what came of it), the latest ones. */
    static final int MAX_EXCHANGES = 10;
    /**
     * And at most about this many bytes in UTF-8 (some 5k tokens in English): older exchanges go first. Bytes, not
     * characters: a Korean or Hindi character is one token or more, and in lite nothing sums up a run that overflows.
     */
    static final int MAX_BYTES = 20_000;
    /** One message's most, cut with a mark (the user's keeps its start, an answer its end, where it concludes). */
    static final int MAX_MESSAGE = 3_000;

    enum Kind {
        /** The user's message (who: "" or the members it went to, in a chat with a team). */
        USER,
        /** The user's message added while the agent worked (a note): part of the exchange it came in. */
        NOTE,
        /**
         * A notification rule's run (someone else's message, shown in the chat as Buddy's line): an exchange whose
         * message is left out, as it holds that other person's words; only what the agent answered to it is kept.
         */
        RULE,
        /** The chat's own agent said it. */
        AGENT,
        /** A team member's answer (who: its name). */
        MEMBER,
        /**
         * A step of the agent (a tool call, as the chat shows it), or a line that cut its work off (an error, Buddy's
         * Stopped): what the agent said before it narrates a step, often with element ids, and isn't an answer.
         */
        STEP,
        /** Anything else in the chat (Buddy's notes): never in the history, and no end of what was said before it. */
        OTHER
    }

    static final class Item {
        final Kind kind;
        final String who, text, files;
        final int sourceIndex;

        /** files: names of what came with it ("" none): named only, their contents aren't in the history. */
        Item(Kind kind, String who, String text, String files) {
            this(kind, who, text, files, -1);
        }

        Item(Kind kind, String who, String text, String files, int sourceIndex) {
            this.kind = kind;
            this.who = who == null ? "" : who;
            this.text = text == null ? "" : text.trim();
            this.files = files == null ? "" : files;
            this.sourceIndex = sourceIndex;
        }
    }

    /** Result of slicing a lite chat history, including any older exchanges that were dropped. */
    static final class Slice {
        final String text;
        final int droppedExchanges;
        final List<Item> droppedItems;
        final int droppedEndIndex;

        Slice(String text, int droppedExchanges, List<Item> droppedItems, int droppedEndIndex) {
            this.text = text;
            this.droppedExchanges = droppedExchanges;
            this.droppedItems = droppedItems;
            this.droppedEndIndex = droppedEndIndex;
        }
    }

    private LiteHistory() {
    }

    /** The history to put before the new message, or "" when there is none. screen: the agent can use the phone's screen. */
    static String of(List<Item> items, boolean screen) {
        return slice(items, screen).text;
    }

    /** Slices the history to the lite window and returns both the formatted text and any dropped exchanges. */
    static Slice slice(List<Item> items, boolean screen) {
        // exchanges: each user's message with what follows it, up to the next one (anything before the first is
        // Buddy's own and stays out)
        List<List<Item>> ex = new ArrayList<>();
        for (Item it : items) {
            if (it.kind == Kind.RULE || it.kind == Kind.USER) {
                if (it.kind == Kind.USER && it.text.isEmpty() && it.files.isEmpty()) continue;
                ex.add(new ArrayList<>());
            }
            if (!ex.isEmpty() && !(it.kind == Kind.NOTE && it.text.isEmpty())) ex.get(ex.size() - 1).add(it);
        }
        List<String> parts = new ArrayList<>();
        for (List<Item> e : ex) parts.add(exchange(e));
        int total = parts.size(), from = Math.max(0, total - MAX_EXCHANGES), bytes = 0;
        for (int i = from; i < total; i++) bytes += utf8(parts.get(i));
        while (from < total - 1 && bytes > MAX_BYTES) bytes -= utf8(parts.get(from++));
        List<Item> dropped = new ArrayList<>();
        int droppedEndIndex = 0;
        for (int i = 0; i < from; i++) {
            for (Item it : ex.get(i)) {
                dropped.add(it);
                if (it.sourceIndex >= droppedEndIndex) droppedEndIndex = it.sourceIndex + 1;
            }
        }
        if (from >= total) return new Slice("", from, dropped, droppedEndIndex);
        StringBuilder b = new StringBuilder("[Earlier in this chat, oldest first: the user's messages and your answers, "
                + "in words only");
        if (from > 0) b.append(" (the last ").append(total - from).append(" of ").append(total)
                .append(" exchanges: the older ones are left out)");
        // ("done: don't do them again": without it, an on-phone model given "You have browser" after a question went
        // back to the task before it 7 times in 20, with it once; measured on the investigation's replays)
        b.append(". Those tasks are done: don't do them again. " + (screen ? "Their steps, screens and tool results are not here, and "
                + "the screen has changed since, so read it again before you act on it."
                : "Their steps and tool results are not here.") + " Use this to understand the new "
                + "message (what \"it\", \"her\" or \"tomorrow\" refer to); the new message is your task now.]\n\n");
        for (int i = from; i < total; i++) b.append(parts.get(i));
        b.append("[End of the earlier conversation. The new message follows.]\n\n");
        return new Slice(b.toString(), from, dropped, droppedEndIndex);
    }

    /** One exchange: the user's message, then the members' answers and the agent's own, as the chat had them. */
    private static String exchange(List<Item> e) {
        Item user = e.get(0);
        int lastStep = -1;
        for (int i = 1; i < e.size(); i++) if (e.get(i).kind == Kind.STEP) lastStep = i;
        StringBuilder b = new StringBuilder();
        if (user.kind == Kind.RULE) {
            b.append("(A notification rule of the user's ran here, on a message someone else sent: that message is left out.)\n");
        } else {
            b.append("User").append(user.who.isEmpty() ? "" : " (to " + user.who + ")").append(": ")
                    .append(words(head(user.text), user.files)).append("\n");
        }
        for (int i = 1; i < e.size(); i++) {
            if (e.get(i).kind == Kind.NOTE) b.append("User (added while you worked): ").append(head(e.get(i).text)).append("\n");
        }
        StringBuilder said = new StringBuilder();
        String saidFiles = "";
        boolean answered = false;
        for (int i = 1; i < e.size(); i++) {
            Item it = e.get(i);
            if (it.kind == Kind.MEMBER && (!it.text.isEmpty() || !it.files.isEmpty())) {
                b.append(it.who.isEmpty() ? "A team member" : it.who).append(" (team member): ")
                        .append(words(head(it.text), it.files)).append("\n");
                answered = true;
            } else if (it.kind == Kind.AGENT && i > lastStep && (!it.text.isEmpty() || !it.files.isEmpty())) {
                if (!it.text.isEmpty()) said.append(said.length() > 0 ? "\n" : "").append(it.text);
                if (!it.files.isEmpty()) saidFiles = saidFiles.isEmpty() ? it.files : saidFiles + ", " + it.files;
            }
        }
        if (said.length() > 0 || !saidFiles.isEmpty()) {
            b.append("You: ").append(words(end(said.toString()), saidFiles)).append("\n");
        } else if (!answered) {
            b.append("You: (no answer: that task ended without one)\n");
        }
        return b.append("\n").toString();
    }

    /** Its length in UTF-8 bytes. */
    private static int utf8(String s) {
        return s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    /** A message's words, and the names of what came with it (not their contents). */
    private static String words(String text, String files) {
        if (files.isEmpty()) return text;
        return text + (text.isEmpty() ? "" : " ") + "(attached: " + files + "; not shown here)";
    }

    /** The start of a long message. */
    private static String head(String s) {
        if (s.length() <= MAX_MESSAGE) return s;
        int n = MAX_MESSAGE;
        if (Character.isHighSurrogate(s.charAt(n - 1))) n--;
        return s.substring(0, n) + " […]";
    }

    /** The end of a long message. */
    private static String end(String s) {
        if (s.length() <= MAX_MESSAGE) return s;
        int n = s.length() - MAX_MESSAGE;
        if (Character.isLowSurrogate(s.charAt(n))) n++;
        return "[…] " + s.substring(n);
    }
}
