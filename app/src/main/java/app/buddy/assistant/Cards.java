package app.buddy.assistant;

import java.util.List;

/** Both presentations answer the same waiting calls. All changes to the queue run on the main thread. */
abstract class Cards {
    interface ConfirmCallback {
        /**
         * change: what the user wants changed first (approved is then false), or null.
         * For a question (ask): change is the answer, and approved says it's one of the buttons (not typed).
         */
        void onAnswer(boolean approved, String change);

        /** A notification rule's countdown ran out: approved without the user. */
        default void onAutoApproved() {
            onAnswer(true, null);
        }
    }

    /** A card that waits its turn behind the one shown (another chat asked meanwhile). */
    static final class Card {
        /** Cards made so far. It starts from the clock: a notice left from an earlier process names none of this one's. */
        private static final java.util.concurrent.atomic.AtomicLong MADE =
                new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
        /** This card's own number: its notice carries it, so a button answers the card it was made for and no other. */
        final long id = MADE.incrementAndGet();
        final String text, chat;
        /** Answered in Buddy's own screens only (money, letting a device in, a setting): its notice has no answer buttons. */
        boolean inBuddyOnly;
        /**
         * It asks for a step on a screen that another app lends, or for what covers the next such step (the agent's
         * confirm): the user has to see that screen, so the card is answered on the phone, also one about money, and
         * the small screen its notice opens (ScreenApprovalActivity) leaves half of that app in sight.
         */
        boolean smallScreen;
        /**
         * Not a question but a step the user's tap starts (BuddyCore.handOff): the screen that does it. The card has
         * Continue, which opens this, and Cancel. It approves nothing, so it leaves no note in the chat. Null: a card
         * to answer.
         */
        android.content.Intent handOff;
        /** It is for a tap or another step on a screen, which nobody can take while the phone is locked (see WatchRules.approve). */
        boolean onScreen;
        /** The yes came from a watch while the phone was locked: the agent hears that, and it covers no later tap. */
        volatile boolean whileLocked;
        /** For a card from outside Buddy: the session's key (OutsideSessions.outside) and, from a paired computer, its name. */
        String key, from;
        final java.util.List<String> options;
        final ConfirmCallback cb;
        final boolean open;
        int countdown;
        long deadline;
        /** It was in front of the user in a chat screen once: its notification comes back without a second alert. */
        boolean seen;
        /** Its notification went up on an unlocked phone already, for the user's watch (WatchDesk.asksWrist). */
        boolean onWrist;
        /** A question whose own options say "not now" (More time): it shows no Skip beside them, which would do the same. */
        boolean noSkip;
        /** It came while the phone was locked, so its notification is up already (a card the bubble shows later). */
        boolean noticed;

        long startCountdown() {
            if (deadline == 0) deadline = android.os.SystemClock.elapsedRealtime() + countdown * 1000L;
            return deadline;
        }

        /** OpenCode already shows the answer on the approval step. Outside cards stay out of chat history. */
        void note(android.content.Context c, Sessions.Session s, boolean approved, String answer, boolean auto) {
            if (s == null || chat == null || "opencode".equals(s.backend)) return;
            String line;
            if (auto) line = c.getString(R.string.card_note_auto_approved, text.trim());
            else if (answer != null) line = c.getString(options != null ? R.string.card_note_answered
                    : R.string.card_note_change_requested, ChatHub.clip(answer, 80));
            else if (options != null) line = c.getString(R.string.card_note_skipped);
            else line = approved ? c.getString(R.string.card_note_approved, text.trim()) : c.getString(R.string.card_note_denied);
            ChatHub.get(c).note(s, Kind.STEP, line);
        }

        Card(String text, java.util.List<String> options, String chat, ConfirmCallback cb, boolean open, int countdown) {
            this.text = SeenText.of(text);
            if (options != null) {
                options = new java.util.ArrayList<>(options);
                options.replaceAll(SeenText::of);
            }
            this.options = options;
            this.chat = chat;
            this.cb = cb;
            this.open = open;
            this.countdown = countdown;
        }
    }

    /** The card this thread asks for is one of Card.smallScreen's, if another app lends the screen by then. */
    private static final ThreadLocal<Boolean> SCREEN_STEP = new ThreadLocal<>();

    static boolean screenStep() {
        return Boolean.TRUE.equals(SCREEN_STEP.get());
    }

    /** The card this thread asks for is about a step on a screen (Card.onScreen). */
    private static final ThreadLocal<Boolean> ON_SCREEN = new ThreadLocal<>();

    static boolean onScreen() {
        return Boolean.TRUE.equals(ON_SCREEN.get());
    }

    /** Asks for the user's yes in ask, whose card is about a step on a screen (the tool's own thread). */
    static String forScreen(Asks ask) throws InterruptedException {
        ON_SCREEN.set(true);
        try {
            return ask.ask();
        } finally {
            ON_SCREEN.remove();
        }
    }

    /** Asks for the user's yes in ask, whose card is one of those (the tool's own thread). */
    static String forScreenStep(Asks ask) throws InterruptedException {
        SCREEN_STEP.set(true);
        try {
            return ask.ask();
        } finally {
            SCREEN_STEP.remove();
        }
    }

    interface Asks {
        String ask() throws InterruptedException;
    }

    String label(String label) {
        return label;
    }

    /** The same for this card: says so when a session outside Buddy asks. */
    String label(Card c, String label) {
        return label;
    }

    /**
     * True for a host that shows its cards over any app, the bubble: a card's notification is then posted only while
     * the phone is locked (Triggers.approvalShown) and taken down once the card is answered from it (approvalDone),
     * and a waiting card opens in the host itself (expand). False for InlineCards, which shows cards in the chat
     * screens and posts and takes down each card's notification itself.
     */
    abstract boolean ownsNotices();

    /**
     * Opens the host over the app in front, where its waiting card is: the bubble's panel (see ownsNotices).
     * InlineCards' cards are in the chats, so it does nothing.
     */
    void expand() {
    }

    /**
     * The phone was locked with a card waiting here: its notification goes up now. For a host whose cards have one only
     * on a locked phone (see ownsNotices); InlineCards' have theirs already, so it does nothing.
     */
    void noticeWaitingCard() {
    }

    /**
     * The step waiting for the user's tap in this chat's screen (Card.handOff), or null. Such cards wait beside the ones
     * to answer, not behind them: one chat's step holds up no other chat's. Only InlineCards has any: a host over other
     * apps comes with the accessibility service, and with it Buddy opens every screen itself.
     */
    Card handOff(Sessions.Session s) {
        return null;
    }

    /** Does a step wait for the user's tap, in any chat? */
    boolean handOffWaits() {
        return false;
    }

    /** The user closed that step's card: nothing is started. */
    void cancelHandOff(Card c) {
    }

    abstract Card currentCard();
    abstract void showFrom(Card card, String key, String from);
    abstract void moveTo(Cards next);
    abstract void denyFrom(String key);
    abstract void cancelConfirm(ConfirmCallback cb);
    abstract boolean confirming();
    abstract String pendingConfirmText();
    abstract List<String> pendingOptions();
    abstract Sessions.Session pendingChat();
    abstract boolean waitingIn(Sessions.Session s);
    abstract List<String[]> openCards();
    abstract void bringForward(String chat, String text);
    abstract void pickFromApp(String option);
    abstract void answerFromApp(boolean approved);
    abstract void changeFromApp(String change);
    /**
     * An answer to one card: a watch's Approve, Deny or option, or the Deny of its notice. card: the number of the card it
     * was made for (Card.id). False when that isn't the one showing now: nothing is answered then.
     */
    abstract boolean answerFromNotice(long card, boolean approved, String option);
    /**
     * What the user wrote or picked in the Reply of a question's notice (ReplyNotices). It answers that question while it
     * waits, also behind another card, and never an approval. False when it doesn't wait any more.
     */
    abstract boolean answerQuestion(long card, String words);
    abstract long[] countdown();
    abstract void stopCountdown();
}
