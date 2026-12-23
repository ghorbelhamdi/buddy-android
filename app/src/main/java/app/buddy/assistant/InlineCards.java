package app.buddy.assistant;

import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** ChatActivity renders the card. Its lifetime and countdown are independent of any open activity. */
final class InlineCards extends Cards {
    private final BuddyCore core;
    private final List<Card> waiting = new ArrayList<>();
    private Card shown;
    /** The shown card has its notification up (it was out of the user's sight). */
    private boolean noticed;
    private Sessions.Session chat;
    private long end;
    /** The steps that wait for the user's tap (Card.handOff), each on its own: they aren't in the queue above. */
    private final List<Card> handOffs = new ArrayList<>();
    /** The ones of them with their notification up. */
    private final List<Card> handOffNotices = new ArrayList<>();

    InlineCards(BuddyCore core) {
        this.core = core;
    }

    boolean ownsNotices() {
        return false; // (refresh posts and takes down the notification of the card it shows)
    }

    void showFrom(Card c, String key, String from) {
        if (key != null && OutsideSessions.outsideStopped(key) != null) {
            c.cb.onAnswer(false, null);
            return;
        }
        c.key = key;
        c.from = from;
        if (c.handOff != null) {
            ScreenLayer screen = core.screen();
            if (screen != null && screen.local()) { // (connected just now: see handOffsGo)
                c.cb.onAnswer(true, null);
                return;
            }
            handOffs.add(c);
            recheckSoon();
            ChatHub.get(core).changed();
            return;
        }
        waiting.add(c);
        refresh();
    }

    // ------------------------------------------------------------------ steps that wait for the user's tap

    Card handOff(Sessions.Session s) {
        for (Card c : handOffs) if (s.id.equals(c.chat)) return c;
        ChatHub hub = ChatHub.get(core);
        for (Card c : handOffs) if (c.chat == null || hub.sessions.find(c.chat) == null) return c; // (no chat's: any shows it)
        return null;
    }

    boolean handOffWaits() {
        return !handOffs.isEmpty();
    }

    void cancelHandOff(Card c) {
        if (!handOffs.contains(c)) return;
        drop(c);
        c.cb.onAnswer(false, null);
    }

    private void drop(Card c) {
        handOffs.remove(c);
        if (handOffNotices.remove(c)) Triggers.handOffDone(core, c);
        ChatHub.get(core).changed();
    }

    /** The accessibility service connected: Buddy opens these screens itself from here on. */
    void handOffsGo() {
        for (Card c : new ArrayList<>(handOffs)) {
            drop(c);
            c.cb.onAnswer(true, null);
        }
    }

    /** As recheck, for these: each has its own notification while its chat isn't in front of the user. */
    private void recheckHandOffs() {
        ChatHub hub = ChatHub.get(core);
        boolean locked = Triggers.locked(core);
        for (Card c : handOffs) {
            Sessions.Session s = c.chat == null ? null : hub.sessions.find(c.chat);
            boolean front = !locked && (s != null ? hub.viewing(s) : hub.viewingAny());
            if (front) {
                c.seen = true;
                if (handOffNotices.remove(c)) Triggers.handOffDone(core, c);
            } else if (!handOffNotices.contains(c)) {
                handOffNotices.add(c);
                Triggers.handOffShown(core, c, s, !locked && c.seen); // (seen in the chat: no second alert)
            }
        }
    }

    private final Runnable expire = this::autoApprove;

    private void autoApprove() {
        if (shown != null && end != 0) {
            Card c = shown;
            waiting.remove(c);
            c.note(core, chat, true, null, true);
            refresh();
            c.cb.onAutoApproved();
        }
    }

    private void refresh() {
        ChatHub hub = ChatHub.get(core);
        Card first = waiting.isEmpty() ? null : waiting.get(0);
        if (first != shown) {
            core.mainHandler().removeCallbacks(expire);
            if (shown != null) Triggers.approvalDone(core, shown.chat);
            shown = first;
            chat = null;
            end = 0;
            noticed = false; // (the earlier card's notification was taken down above)
            if (first != null) {
                // Pairing, settings and outside sessions have no chat: such a card shows in whichever chat screen is
                // open and in the main screen's Waiting list, without becoming one chat's (no waiting dot there).
                chat = first.chat == null ? null : hub.sessions.find(first.chat);
                if (first.countdown > 0) {
                    end = first.startCountdown();
                    core.mainHandler().postDelayed(expire, Math.max(0, end - SystemClock.elapsedRealtime()));
                }
                // (a moment later: a tap on it in the main screen's Waiting list opens its chat right after this)
                recheckSoon();
            }
        }
        hub.changed();
    }

    /**
     * Is the card in front of the user: the phone unlocked and a chat screen open that shows it? As with the bubble's
     * cards, no notification pops up over a card the user is looking at.
     */
    private boolean inFront() {
        if (Triggers.locked(core)) return false;
        ChatHub hub = ChatHub.get(core);
        return chat != null ? hub.viewing(chat) : hub.viewingAny();
    }

    /** The page of the card's chat is in front in Buddy's browser (the guided page of a question with a step on it). */
    private boolean pageInFront() {
        return Screen.foreground instanceof BrowserActivity && Browser.key(shown.chat).equals(BrowserActivity.front);
    }

    /** quiet: the same card again (its countdown stopped), updated without a second alert. */
    private void notifyCard(boolean quiet) {
        if (inFront()) {
            shown.seen = true;
            noticed = false;
            Triggers.approvalDone(core, shown.chat);
            return;
        }
        noticed = true;
        // With the phone in use, a card the user has already seen in the chat, or whose step they are doing on its
        // page, goes to the shade without popping up again. A locked phone alerts, as the bubble's cards did.
        if (!Triggers.locked(core) && (shown.seen || pageInFront())) quiet = true;
        int seconds = end == 0 ? 0 : (int) Math.max(1, (end - SystemClock.elapsedRealtime() + 999) / 1000);
        // a question with a step to do first (marks on a page) isn't answered from the shade: no answer buttons
        Triggers.inlineApproval(core, shown, chat == null ? null : chat.id, seconds,
                shown.options == null, shown.open ? shown.options : null, quiet);
    }

    /** The notification follows where the card is: up while it is out of the user's sight, else down. */
    private final Runnable recheck = () -> {
        if (shown != null && inFront() == noticed) notifyCard(false);
        recheckHandOffs();
    };

    /**
     * Looked at a second later: a chat screen that pauses and resumes at once (turned, recreated for a new theme,
     * another of Buddy's screens opening over it on its way back) doesn't post a notification and take it down again.
     */
    private void recheckSoon() {
        core.mainHandler().removeCallbacks(recheck);
        core.mainHandler().postDelayed(recheck, 1000);
    }

    /** A chat screen opened or closed (or the phone locked, which closes it): the notification follows. */
    void viewChanged() {
        recheckSoon();
    }

    void moveTo(Cards next) {
        if (shown == null) return;
        List<Card> cards = new ArrayList<>(waiting);
        waiting.clear();
        refresh();
        for (Card c : cards) next.showFrom(c, c.key, c.from);
    }

    void denyFrom(String key) {
        for (Card c : new ArrayList<>(handOffs)) if (key.equals(c.key)) cancelHandOff(c);
        waiting.removeIf(c -> {
            if (!key.equals(c.key)) return false;
            c.cb.onAnswer(false, null);
            return true;
        });
        refresh();
    }

    void cancelConfirm(ConfirmCallback cb) {
        for (Card c : new ArrayList<>(handOffs)) if (c.cb == cb) drop(c);
        if (waiting.removeIf(c -> c.cb == cb)) refresh();
    }

    boolean confirming() {
        return shown != null;
    }

    Card currentCard() {
        return shown;
    }

    String pendingConfirmText() {
        return shown == null ? null : shown.text;
    }

    List<String> pendingOptions() {
        return shown == null ? null : shown.options;
    }

    Sessions.Session pendingChat() {
        return chat;
    }

    boolean waitingIn(Sessions.Session s) {
        if (chat == s) return true;
        for (Card c : waiting) if (s.id.equals(c.chat)) return true;
        for (Card c : handOffs) if (s.id.equals(c.chat)) return true;
        return false;
    }

    List<String[]> openCards() {
        List<String[]> out = new ArrayList<>();
        for (Card c : waiting) out.add(new String[]{c.chat, c.text, c.options == null ? "" : "ask", c.from});
        for (Card c : handOffs) out.add(new String[]{c.chat, c.text, "ask", c.from}); // (no approval either)
        return out;
    }

    void bringForward(String id, String text) {
        if (end != 0) return;
        for (Card c : waiting) if (Objects.equals(id, c.chat) && text.equals(c.text)) {
            waiting.remove(c);
            waiting.add(0, c);
            refresh();
            return;
        }
    }

    String label(String label) {
        return shown == null ? label : label(shown, label);
    }

    String label(Card c, String label) {
        if (c.chat != null) return label;
        return c.from == null ? core.getString(R.string.card_label_other_session, label)
                : core.getString(R.string.card_label_from, label, c.from);
    }

    private void answer(boolean approved, String text) {
        if (shown == null) return;
        Card c = waiting.remove(0);
        c.note(core, chat, approved, text, false);
        refresh();
        c.cb.onAnswer(approved, text);
    }

    void pickFromApp(String option) {
        if (pendingOptions() != null && pendingOptions().contains(option)) answer(true, option);
    }

    void answerFromApp(boolean approved) {
        if (!approved || pendingOptions() == null) answer(approved, null);
    }

    void changeFromApp(String change) {
        answer(false, change);
    }

    boolean answerFromNotice(long card, boolean approved, String option) {
        for (Card c : handOffs) if (c.id == card) { // its Cancel; what goes on with it is a tap that opens its screen
            if (approved || option != null) return false;
            cancelHandOff(c);
            return true;
        }
        if (shown == null || shown.id != card) return false;
        if (option != null) {
            if (!shown.open || shown.options == null || !shown.options.contains(option)) return false;
            pickFromApp(option);
        } else {
            if (shown.options != null) return false;
            answerFromApp(approved);
        }
        return true;
    }

    boolean answerQuestion(long card, String words) {
        for (Card c : waiting) {
            if (c.id != card || c.options == null || !c.open) continue;
            String option = NoticeReply.option(c.options, words);
            if (c == shown) {
                answer(option != null, option != null ? option : words);
                return true;
            }
            waiting.remove(c);
            Sessions.Session s = c.chat == null ? null : ChatHub.get(core).sessions.find(c.chat);
            c.note(core, s, option != null, option != null ? option : words, false);
            ChatHub.get(core).changed();
            c.cb.onAnswer(option != null, option != null ? option : words);
            return true;
        }
        return false;
    }

    long[] countdown() {
        return new long[]{end, end == 0 ? 0 : shown.countdown * 1000L};
    }

    void stopCountdown() {
        if (end == 0) return;
        end = 0;
        shown.countdown = 0;
        core.mainHandler().removeCallbacks(expire);
        ChatHub hub = ChatHub.get(core);
        if (chat != null) hub.note(chat, Kind.STEP, core.getString(R.string.card_note_countdown_stopped));
        notifyCard(true);
        hub.changed();
    }
}
