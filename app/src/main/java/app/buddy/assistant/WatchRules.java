package app.buddy.assistant;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * What a watch is shown and what it may do. WatchDesk asks here twice, when it tells the watch something and again when the
 * watch answers it, as the card, the chat and the phone's lock may have changed in between. No Android here:
 * tools/watch-rules-test.sh runs it.
 */
final class WatchRules {
    /** How much a watch gets: chats in its list, messages of the open chat, and characters of one of them. */
    static final int CHATS = 20, MESSAGES = 12, MESSAGE_MAX = 4000;
    /** A longer card can't be read well enough on a wrist to say yes to it. */
    static final int CARD_MAX = 1500;

    private WatchRules() {
    }

    // ------------------------------------------------------------ cards

    /** What a watch hears of the card that waits. */
    enum Show {
        /** The card, with what it says. */
        CARD,
        /** Only that one waits on the phone. */
        ON_PHONE,
        /** Nothing: an incognito chat stays on the phone, and so does the fact that it asks. */
        NOTHING
    }

    /**
     * incognito: its chat, or the chat that one belongs to. tap: a step the user's tap on the phone starts. buddyOnly: it is
     * answered in Buddy only. hidden: the phone's only, or a private chat's, as for paired browsers. money: its text or one
     * of its answers is about money.
     */
    static Show card(boolean incognito, boolean tap, boolean buddyOnly, boolean hidden, boolean money) {
        if (incognito) return Show.NOTHING;
        return tap || buddyOnly || hidden || money ? Show.ON_PHONE : Show.CARD;
    }

    /** Whether Approve works on the watch: yes, once the phone is unlocked, or on the phone only. */
    static final String YES = "yes", UNLOCK = "unlock", PHONE = "phone";

    /**
     * smallScreen: its yes comes from a finger on the phone (Cards.Card.smallScreen). locked: the phone is, with its PIN or
     * fingerprint. whileLocked: this watch's switch for that. onScreen: the card is about a step on the phone's screen,
     * which nobody can take while it is locked.
     */
    static String approve(int length, boolean smallScreen, boolean locked, boolean whileLocked, boolean onScreen) {
        if (smallScreen || length > CARD_MAX) return PHONE;
        return !locked || whileLocked && !onScreen ? YES : UNLOCK;
    }

    /** What becomes of a watch's answer to a card. */
    enum Answer { DO, GONE, UNLOCKED_FIRST, ON_PHONE }

    /**
     * same: the card the watch answers is the one that waits now. what: "approve", "deny", "option", "words" or "hold".
     * question: it has answers to pick from. open: they may be picked (else a step on the phone comes first). approve: as
     * above, now.
     */
    static Answer answer(Show show, boolean same, String what, boolean question, boolean open, String approve) {
        if (!same || show == Show.NOTHING) return Answer.GONE;
        if (show == Show.ON_PHONE) return Answer.ON_PHONE;
        switch (what) {
            case "approve":
                if (question) return Answer.GONE; // (a question has no yes: one of its answers)
                return YES.equals(approve) ? Answer.DO : UNLOCK.equals(approve) ? Answer.UNLOCKED_FIRST : Answer.ON_PHONE;
            case "deny": return question ? Answer.GONE : Answer.DO;
            case "option":
            case "words": return !question ? Answer.GONE : open ? Answer.DO : Answer.ON_PHONE;
            case "hold": return Answer.DO;
            default: return Answer.GONE;
        }
    }

    // ------------------------------------------------------------ changes

    /** What a change from a watch needs: nothing, a yes on the phone, or it isn't made from a watch at all. */
    enum Need { FREE, CONFIRM, REFUSED }

    /** A chat's setting. on: it is switched on. weaker: approvals that ask less than before (WebPolicy.weaker). */
    static Need change(String key, boolean on, boolean weaker) {
        switch (key == null ? "" : key) {
            case "agent":
            case "model":
            case "effort":
            case "pinned":
            case "archived": return Need.FREE;
            case "approvals": return weaker ? Need.CONFIRM : Need.FREE;
            case "dev":
            case "background": return on ? Need.CONFIRM : Need.FREE;
            default: return Need.REFUSED;
        }
    }

    /** A routine: "run", "on" or "off". What starts by itself from then on needs the phone, as from a paired browser. */
    static Need routine(String what) {
        switch (what == null ? "" : what) {
            case "run":
            case "off": return Need.FREE;
            case "on": return Need.CONFIRM;
            default: return Need.REFUSED;
        }
    }

    static Need rule(boolean on) {
        return on ? Need.CONFIRM : Need.FREE;
    }

    // ------------------------------------------------------------ messages, each sent once

    /** The number of a message, which the watch gives it: WatchWire.number(). */
    static boolean number(String n) {
        return n != null && n.length() == 2 * WatchWire.ID && WatchWire.bytes(n) != null;
    }

    /**
     * The last messages from a watch, by their numbers, with what it was told of each. A number is kept before its message
     * goes to the chat, so the same one never goes twice, also when Buddy was closed in the middle of it.
     */
    static final class Sent {
        static final int KEEP = 50;
        private final LinkedHashMap<String, String> kept = new LinkedHashMap<>();

        /** saved: what save() gave, or null. */
        Sent(String saved) {
            if (saved != null) for (String line : saved.split("\n")) {
                int at = line.indexOf(' ');
                if (at > 0 && number(line.substring(0, at))) kept.put(line.substring(0, at), line.substring(at + 1));
            }
        }

        /** What was answered to this number, "" when it was never known how it went, or null for a new one. */
        String answer(String n) {
            return kept.get(n);
        }

        /** answer: "" as the message goes to the chat, then what came of it. */
        void put(String n, String answer) {
            kept.put(n, answer.replace('\n', ' '));
            while (kept.size() > KEEP) kept.remove(kept.keySet().iterator().next());
        }

        /** Its message certainly didn't go: the same number may be sent again. */
        void drop(String n) {
            kept.remove(n);
        }

        String save() {
            StringBuilder b = new StringBuilder();
            for (Map.Entry<String, String> e : kept.entrySet()) b.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
            return b.toString();
        }
    }

    /** At most max characters, never half of one, with dots where something is missing. */
    static String clip(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        int end = max - 1;
        if (Character.isHighSurrogate(s.charAt(end - 1))) end--;
        return s.substring(0, end) + '\u2026';
    }

    // ------------------------------------------------------------ sound

    /**
     * The words of one dictation, which only the watch ends. The phone's recognizer ends by itself on a pause (byItself): what
     * it heard until then is kept, and it is started again, as for the microphone in the app (ManualMic).
     */
    static final class Words {
        private final boolean byItself;
        private final MicRules.Retries retries = new MicRules.Retries();
        private String heard = "", partial = "";

        Words(boolean byItself) {
            this.byItself = byItself;
        }

        /** What the engine makes so far of what goes on now. All words until here. */
        String partial(String text) {
            partial = text == null ? "" : text.trim();
            return all();
        }

        /** The engine ended with these words. ended: the watch has sent everything. True: the engine is started again. */
        boolean heard(String text, boolean ended) {
            partial = text == null ? "" : text.trim();
            heard = all();
            partial = "";
            if (ended || !byItself) return false;
            retries.reset();
            return true;
        }

        /** It ended after ranMs without words of its own: silent, or with an error. True: the engine is started again. */
        boolean nothing(boolean silent, long ranMs, boolean ended) {
            if (!byItself) return false;
            heard = all(); // (words that were shown stay)
            partial = "";
            return !ended && retries.again(silent, ranMs);
        }

        String all() {
            return heard.isEmpty() ? partial : partial.isEmpty() ? heard : heard + " " + partial;
        }
    }

    /** As loud as this, of MicServer.loudness's 0 to 1, is a voice near the wrist, and so many pieces of it are more than a click. */
    private static final float VOICE = 0.15f;
    private static final int WORD = 10;

    /**
     * An engine ended by itself on a pause: did the user go on speaking in the sound it hasn't read? loud: how loud each piece
     * of that is (Pieces.SIZE).
     */
    static boolean spoken(float[] loud) {
        int n = 0;
        for (float l : loud) if (l >= VOICE) n++;
        return n >= WORD;
    }

    /** Cuts what comes over Bluetooth into the pieces the phone's own microphone gives (MicServer). */
    static final class Pieces {
        /** 40 ms. */
        static final int SIZE = 1280;
        private byte[] part = new byte[SIZE];
        private int have;
        private long total;

        /** The pieces that are full now. Nothing more is taken once the longest recording is reached: see full(). */
        List<byte[]> add(byte[] data) {
            List<byte[]> out = new ArrayList<>();
            int length = (int) Math.min(data.length, WatchWire.TALK_MAX_BYTES - total);
            total += length;
            for (int at = 0; at < length; ) {
                int n = Math.min(SIZE - have, length - at);
                System.arraycopy(data, at, part, have, n);
                at += n;
                have += n;
                if (have < SIZE) break;
                out.add(part);
                part = new byte[SIZE];
                have = 0;
            }
            return out;
        }

        /** What is left at the end, in whole samples; null when nothing is. */
        byte[] rest() {
            int n = have & ~1;
            have = 0;
            return n == 0 ? null : java.util.Arrays.copyOf(part, n);
        }

        long total() {
            return total;
        }

        boolean full() {
            return total >= WatchWire.TALK_MAX_BYTES;
        }
    }

    // ------------------------------------------------------------ connections

    /** The connections that haven't proven who they are: a few at a time, and one from each address. */
    static final class Door {
        static final int MOST = 3;
        private final Set<String> in = new HashSet<>();

        synchronized boolean enter(String address) {
            return in.size() < MOST && in.add(address);
        }

        synchronized void leave(String address) {
            in.remove(address);
        }
    }

    /**
     * What waits to be sent to one watch. Answers go in order; of the chats and the open chat only that they changed is
     * noted, and what is sent is made when the connection is free, so a slow watch gets the newest and nothing piles up.
     */
    static final class Outbox {
        /** More answers waiting than this: the watch doesn't read them, and its connection is closed. */
        static final int MOST = 32;
        /** Changes come in bursts: the state goes out this long after the first of them. */
        static final long GATHER_MS = 300;

        enum What { ANSWER, HEARD, STATE, CHAT, NONE, CLOSED }

        static final class Item {
            final What what;
            final Object body;

            Item(What what, Object body) {
                this.what = what;
                this.body = body;
            }
        }

        private final ArrayDeque<Object> answers = new ArrayDeque<>();
        private final LongSupplier clock;
        /** When the state and the open chat are due; 0: nothing changed. */
        private long state, chat;
        private Object heard;
        private boolean closed, last;

        Outbox(LongSupplier clock) {
            this.clock = clock;
        }

        /** False: too many wait, the watch is gone or stuck. */
        synchronized boolean answer(Object body) {
            if (closed || last) return true; // (nobody waits for it any more)
            if (answers.size() >= MOST) return false;
            answers.add(body);
            notifyAll();
            return true;
        }

        /** The words of what the user says so far: only the newest are of use. Null: they are over. */
        synchronized void heard(Object body) {
            heard = body;
            notifyAll();
        }

        /** now: at once (the watch asked), else with what else changes in a moment. */
        synchronized void changed(boolean stateToo, boolean chatToo, boolean now) {
            long due = Math.max(1, clock.getAsLong() + (now ? 0 : GATHER_MS));
            if (stateToo && (state == 0 || due < state)) state = due;
            if (chatToo && (chat == 0 || due < chat)) chat = due;
            notifyAll();
        }

        /** The last thing this watch hears; what else waits is dropped. */
        synchronized void last(Object body) {
            answers.clear();
            answers.add(body);
            heard = null;
            state = chat = 0;
            last = true;
            notifyAll();
        }

        synchronized void close() {
            closed = true;
            notifyAll();
        }

        /** The next thing to send, as soon as there is one; NONE after wait ms without. */
        synchronized Item take(long wait) throws InterruptedException {
            long end = clock.getAsLong() + wait;
            while (true) {
                if (closed) return new Item(What.CLOSED, null);
                if (!answers.isEmpty()) return new Item(What.ANSWER, answers.poll());
                if (last) return new Item(What.CLOSED, null);
                if (heard != null) {
                    Object h = heard;
                    heard = null;
                    return new Item(What.HEARD, h);
                }
                long now = clock.getAsLong();
                if (state != 0 && state <= now) {
                    state = 0;
                    return new Item(What.STATE, null);
                }
                if (chat != 0 && chat <= now) {
                    chat = 0;
                    return new Item(What.CHAT, null);
                }
                long until = end;
                if (state != 0) until = Math.min(until, state);
                if (chat != 0) until = Math.min(until, chat);
                if (until <= now) return new Item(What.NONE, null);
                wait(until - now);
            }
        }
    }

    // ------------------------------------------------------------ runs that end

    /**
     * Follows the chats' runs: which of them just ended, and whether someone who started one from a watch has to be told by
     * a notice. For one thread.
     */
    static final class Runs {
        /** The run that goes on in each chat that works. */
        private final Map<String, Integer> working = new HashMap<>();
        /** The chats whose task was started from a watch, with the run the owner has seen the end of (-1: none). */
        private final Map<String, Integer> started = new HashMap<>();
        /** The chats whose run ended while their task goes on: a team still works, or a free agent is waited for. */
        private final Set<String> held = new HashSet<>();

        /** The chat as it is now: true when it worked at the last look and doesn't any more. */
        boolean ended(String chat, boolean running, int run) {
            Integer was = working.get(chat);
            if (running) {
                held.remove(chat);
                working.put(chat, run);
                return false; // (a run right after another: the task goes on)
            }
            working.remove(chat);
            return was != null; // (also when it was a later run than the one last seen: that one is over too)
        }

        boolean works(String chat) {
            return working.containsKey(chat);
        }

        /** That run's end wasn't the task's: another one is expected. Whoever saw it hasn't seen how the task ends. */
        void hold(String chat) {
            held.add(chat);
            if (started.containsKey(chat)) started.put(chat, -1);
        }

        boolean held(String chat) {
            return held.contains(chat);
        }

        /** No other run comes: the one that ended was the last. */
        void letGo(String chat) {
            held.remove(chat);
        }

        /** The chats that work, to look at again when they are gone from the list. */
        Set<String> working() {
            return new HashSet<>(working.keySet());
        }

        /** A message from a watch went to this chat. */
        void fromWatch(String chat) {
            started.put(chat, -1);
        }

        boolean startedOnWatch(String chat) {
            return started.containsKey(chat);
        }

        boolean any() {
            return !started.isEmpty();
        }

        /** The chats whose task was started from a watch. */
        Set<String> started() {
            return new HashSet<>(started.keySet());
        }

        /** The watch showed the end of that run. */
        void seen(String chat, int run) {
            if (started.containsKey(chat) && !held.contains(chat)) started.put(chat, Math.max(started.get(chat), run));
        }

        /**
         * That run's end is the task's: does it need a notice? Not when the watch showed it, nor when the task wasn't
         * started from a watch. The chat's next task starts anew.
         */
        boolean notice(String chat, int run) {
            Integer seen = started.remove(chat);
            return seen != null && seen < run;
        }

        /** The user stopped it, a notice told it already, or the chat is gone: nothing more to tell. */
        void forget(String chat) {
            started.remove(chat);
            held.remove(chat);
        }
    }
}
