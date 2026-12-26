package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Buddy MCP's own questions to the user: may this step happen, and how agents may work in an app that is new to them.
 * They stand over the app in front, one at a time, away from what they are about, which is outlined (OverlayCard). An
 * overlay shows over the lock screen too, so there it is taken down, and a notice says that a card waits. That notice
 * can say no, but never yes: an app with notification access can press a notice's button by itself.
 */
final class McpCards extends Cards {
    static final String ACTION_DENY = "app.buddy.assistant.DENY_CARD", EXTRA_CARD = "card";
    private static final String CHANNEL = "mcp_cards";
    private static final int NOTICE_ID = 11;
    private static final long WAIT_MS = 5 * 60_000, POLL_MS = 250;

    /** One of a question's answers. */
    static final class Choice {
        final String title, info, answer;

        Choice(String title, String info, String answer) {
            this.title = title;
            this.info = info;
            this.answer = answer;
        }
    }

    /** A card that waits, and the call that waits for its answer. */
    static final class Waiting {
        final Card card;
        final ScreenCall call;
        /** In the user's language: what is asked, what it is about, and a question's own line under the title (or null). */
        final String title, body, question;
        /** Empty: Approve and Deny. */
        final List<Choice> choices;
        /** What would be touched, outlined while the card waits (or null). */
        final AccessibilityNodeInfo target;
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean yes;
        volatile String picked;
        /** The user touched the screen beside the card: what the agent read there may be old. */
        volatile boolean touched;
        /** It was answered in Buddy MCP's own screen, which is still in front of the app then. */
        volatile boolean inApp;

        Waiting(ScreenCall call, String title, String body, String question, List<Choice> choices, AccessibilityNodeInfo target) {
            this.call = call;
            this.title = SeenText.of(title);
            this.body = body == null || body.trim().isEmpty() ? null : SeenText.of(body.trim());
            this.question = question;
            this.choices = choices;
            this.target = target;
            List<String> options = null;
            if (!choices.isEmpty()) {
                options = new ArrayList<>();
                for (Choice c : choices) options.add(c.answer);
            }
            card = new Card(title, options, call.chat, (approved, words) -> {
                yes = approved;
                picked = words;
                done.countDown();
            }, true, 0);
        }
    }

    private final ScreenHost host;
    private final Context app;
    /** The first one shows (main thread). */
    private final List<Waiting> queue = new ArrayList<>();
    /** How many wait: any thread asks, and from the moment one is asked, before the main thread has it. */
    private final AtomicInteger open = new AtomicInteger();
    // what is on the screen now (main thread)
    private OverlayCard window;
    private Waiting shown, outlined, noticed;
    /** Android didn't let the overlay show: the card is in the app's own screen instead. */
    private boolean failed;
    private boolean locked, passing, atTop;

    McpCards(ScreenHost host) {
        this.host = host;
        app = host.context();
    }

    // ------------------------------------------------------------------ the tool's thread

    /** null: go ahead; else what the agent is told. */
    String approve(Risk r, ScreenCall c) throws InterruptedException {
        if (r.kind == null) return "BLOCKED: Buddy doesn't know this kind of step, so it can't ask the user about it. Don't retry it.";
        // (a link is the card's text, whole: as part of the title a long one would be cut)
        String title = r.kind == Risk.Kind.OPEN_URL ? app.getString(R.string.mcp_card_open) : words(r, R.string.mcp_card_tap_in,
                R.string.mcp_card_tap, R.string.mcp_card_tap_this_in, R.string.mcp_card_tap_this, R.string.mcp_card_enter_in, R.string.mcp_card_enter);
        Waiting w = new Waiting(c, title, r.draft, null, Collections.emptyList(), ScreenGuard.TARGET.get());
        String ended = await(w);
        if (ended != null) return ended;
        if (w.yes) {
            host.note(c, app.getString(R.string.card_note_approved, r.kind == Risk.Kind.OPEN_URL ? app.getString(R.string.tools_card_open_url, r.draft)
                    : words(r, R.string.tools_card_tap_in, R.string.tools_card_tap, R.string.tools_card_tap_this_in, R.string.tools_card_tap_this,
                    R.string.tools_card_enter_in, R.string.tools_card_enter)));
            return null;
        }
        host.note(c, app.getString(R.string.card_note_denied));
        return "DENIED: the user did not approve “" + inEnglish(r) + "”, so it was not done. Don't retry it; ask the user what they want.";
    }

    private String words(Risk r, int tapIn, int tap, int thisIn, int thisOne, int enterIn, int enter) {
        if (r.kind == Risk.Kind.ENTER) return r.app == null ? app.getString(enter) : app.getString(enterIn, r.app);
        if (r.label == null) return r.app == null ? app.getString(thisOne) : app.getString(thisIn, r.app);
        return r.app == null ? app.getString(tap, r.label) : app.getString(tapIn, r.label, r.app);
    }

    private static String inEnglish(Risk r) {
        switch (r.kind) {
            case ENTER: return "Press Enter to send";
            case OPEN_URL: return "Open " + r.draft;
            default: return "Tap “" + (r.label == null ? "this" : r.label) + "”";
        }
    }

    /** "ANSWER: “…”" with the option picked, or why there is none. */
    String ask(ScreenCall c, String question, List<String> options) throws InterruptedException {
        List<Choice> choices = new ArrayList<>();
        String newApp = ScreenGuard.NEW_APP.get();
        String trust = app.getString(R.string.perms_mode_trust), hard = app.getString(R.string.perms_mode_hard);
        for (String o : options) {
            if (newApp != null && o.equals(app.getString(R.string.first_app_trust, trust)))
                choices.add(new Choice(trust, app.getString(R.string.mcp_first_trust_info), o));
            else if (newApp != null && o.equals(app.getString(R.string.first_app_hard, hard)))
                choices.add(new Choice(hard, app.getString(R.string.mcp_first_hard_info), o));
            else choices.add(new Choice(o, null, o));
        }
        Waiting w = new Waiting(c, newApp == null ? question : app.getString(R.string.mcp_first_title, newApp), null,
                newApp == null ? null : app.getString(R.string.mcp_first_question), choices, null);
        String ended = await(w);
        if (ended != null) return ended.startsWith("DENIED") ? "NO ANSWER: the user did not answer." : ended;
        host.note(c, w.picked == null ? app.getString(R.string.card_note_skipped) : app.getString(R.string.card_note_answered, w.picked));
        return w.picked == null ? "NO ANSWER: the user closed the question. Don't guess; stop and ask what they want."
                : "ANSWER: “" + w.picked + "”";
    }

    /** Shows the card and waits: null when the user answered it, else why it went without an answer. */
    private String await(Waiting w) throws InterruptedException {
        ScreenService s = ScreenService.get();
        if (s == null) throw new Tools.Disconnected();
        Tools.CARD_SHOWN.set(true); // whoever touches the screen after it looks again at what is there
        open.incrementAndGet();
        host.main().post(() -> {
            queue.add(w);
            locked = host.locked();
            update();
            if (McpTryIt.underLoad(w.call)) host.main().postDelayed(() -> answer(w, false, null), McpTryIt.CARD_MS);
        });
        long end = SystemClock.elapsedRealtime() + WAIT_MS;
        if (w.call.deadlineMs > 0) end = Math.min(end, w.call.deadlineMs);
        String ended = null;
        try {
            while (ended == null && !w.done.await(POLL_MS, TimeUnit.MILLISECONDS)) {
                ended = host.stopped(w.call);
                if (ScreenService.get() != s) throw new Tools.Disconnected();
                if (ended == null && SystemClock.elapsedRealtime() >= end) ended = "DENIED: the user did not answer in time. Do not do it.";
            }
            if (ended == null) ended = host.stopped(w.call); // (answered just as it was stopped)
        } finally {
            open.decrementAndGet();
            host.main().post(() -> {
                if (queue.remove(w)) update();
            });
        }
        if (w.touched) s.screenChangedByUser();
        // Buddy MCP's own screen goes behind the app again first, or the touch would find that instead
        for (int i = 0; w.inApp && i < 20 && app.getPackageName().equals(s.foregroundPkg()); i++) Thread.sleep(100);
        return ended;
    }

    /** A card waits for the user (any thread). */
    boolean waiting() {
        return open.get() > 0;
    }

    // ------------------------------------------------------------------ the main thread

    /** The user's answer on the card. */
    void answer(Waiting w, boolean yes, String picked) {
        if (!queue.remove(w)) return; // (a second tap, or it ended just now)
        // (Buddy MCP's own test is about that very screen)
        if (failed && !McpScreenHost.test(w.call)) w.inApp = McpMainActivity.leave();
        w.card.cb.onAnswer(yes, picked);
        update();
    }

    /** They touched the screen beside the card. */
    void touched() {
        if (!queue.isEmpty()) queue.get(0).touched = true;
    }

    void setLocked(boolean on) {
        if (locked == on) return;
        locked = on;
        update();
    }

    /** Buddy MCP's own gesture or screenshot runs: nothing of the card is in its way, and it can't press it. */
    void passThrough(boolean on) {
        passing = on;
        if (window != null) window.passThrough(on);
    }

    /** The screen turned or its colours changed: the card is made again for it. */
    void remake() {
        shown = null;
        update();
    }

    /** The service connected or goes: its windows with it. */
    void setService(ScreenService s) {
        if (window != null) window.hide();
        window = s == null ? null : new OverlayCard(s);
        passing = false; // (the gesture that wanted it went with the old one)
        shown = outlined = null;
        update();
    }

    /** At which end of the screen a card stands: the pill goes to the other. Null: none is up. */
    Boolean cardAtTop() {
        return window != null && window.up() ? atTop : null;
    }

    /** What is on the screen follows the queue, the lock screen and the service. */
    void update() {
        Waiting w = queue.isEmpty() ? null : queue.get(0);
        McpAccessService s = McpAccessService.on();
        boolean wasFailed = failed;
        if (w == null || s == null || window == null || locked) {
            if (window != null) window.hide();
            shown = null;
            failed = false;
        } else if (shown != w) {
            Theme.load(s);
            atTop = away(w, s);
            failed = !window.show(OverlayCard.view(s, w, this), atTop);
            shown = w;
        }
        if (s != null) {
            s.marks().setPanelOpen(locked); // (an outline shows over the lock screen too)
            if (outlined != w) {
                if (outlined != null) s.marks().clear();
                outlined = w;
                outline(w, s);
            }
            s.updatePill();
        }
        if (w != null && s != null && (locked || failed)) notice(w);
        else clearNotice();
        if (failed || wasFailed) McpScreen.changed();
    }

    /** Away from what it is about: at the top, unless that is in the upper half of the screen. */
    private static boolean away(Waiting w, ScreenService s) {
        if (w.target == null) return true;
        Rect r = new Rect();
        w.target.getBoundsInScreen(r);
        return r.centerY() > s.getResources().getDisplayMetrics().heightPixels / 2;
    }

    private static void outline(Waiting w, ScreenService s) {
        if (w == null || w.target == null) return;
        Rect r = new Rect();
        w.target.getBoundsInScreen(r);
        if (r.isEmpty()) return;
        s.marks().show(Collections.singletonList(new Marks.Mark(w.target, null, r, null)), "box", 0, null);
    }

    /** The card for Buddy MCP's own screen, when the overlay can't show it; else null. */
    Waiting inApp() {
        return failed && !queue.isEmpty() ? queue.get(0) : null;
    }

    /** Does this card wait, and show by itself over the app in front, or once the phone is unlocked? */
    boolean overOtherApps(long card) {
        return !failed && !queue.isEmpty() && queue.get(0).card.id == card;
    }

    // ------------------------------------------------------------------ the notice

    private void notice(Waiting w) {
        if (noticed == w) return;
        noticed = w;
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, app.getString(R.string.approvals_channel), NotificationManager.IMPORTANCE_HIGH));
        // each card's own: an earlier card's Deny still names that one
        String own = "card-" + w.card.id;
        PendingIntent deny = PendingIntent.getBroadcast(app, 0, new Intent(app, McpNotice.class).setAction(ACTION_DENY)
                .setIdentifier(own).putExtra(EXTRA_CARD, w.card.id), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent see = PendingIntent.getActivity(app, 0, new Intent(app, McpMainActivity.class).setIdentifier(own)
                .putExtra(EXTRA_CARD, w.card.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_mcp_monochrome)
                .setContentTitle(app.getString(R.string.mcp_waiting_title))
                .setContentText(w.title)
                .setContentIntent(see)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setLocalOnly(true) // (read and answered on this phone)
                .setTimeoutAfter(WAIT_MS)
                // a lock screen that hides what is private shows this
                .setPublicVersion(new Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_mcp_monochrome)
                        .setContentTitle(app.getString(R.string.mcp_waiting_title)).build())
                .addAction(new Notification.Action.Builder(null, app.getString(w.choices.isEmpty() ? R.string.card_deny : R.string.mcp_not_now), deny).build())
                .addAction(new Notification.Action.Builder(null, app.getString(R.string.conn_open), see).build());
        try {
            nm.notify(NOTICE_ID, b.build());
        } catch (SecurityException ignored) { // notifications off: the card waits for the unlocked phone
        }
    }

    private void clearNotice() {
        if (noticed == null) return;
        noticed = null;
        app.getSystemService(NotificationManager.class).cancel(NOTICE_ID);
    }

    // ------------------------------------------------------------------ Cards

    /** Only a no comes from a notice, and only for the card it was made for. */
    @Override
    boolean answerFromNotice(long card, boolean approved, String option) {
        if (approved || option != null || queue.isEmpty() || queue.get(0).card.id != card) return false;
        answer(queue.get(0), false, null);
        return true;
    }

    /** No notice of Buddy MCP's takes an answer in words. */
    @Override
    boolean answerQuestion(long card, String words) {
        return false;
    }

    @Override
    boolean ownsNotices() {
        return true;
    }

    @Override
    Card currentCard() {
        return queue.isEmpty() ? null : queue.get(0).card;
    }

    /** Every card here belongs to a call that waits in this app, so none comes from elsewhere. */
    @Override
    void showFrom(Card card, String key, String from) {
        throw new IllegalStateException("not in Buddy MCP");
    }

    /** There is no other place for them. */
    @Override
    void moveTo(Cards next) {
    }

    @Override
    void denyFrom(String key) {
        for (Waiting w : new ArrayList<>(queue)) if (key.equals(w.call.key)) answer(w, false, null);
    }

    @Override
    void cancelConfirm(ConfirmCallback cb) {
        if (queue.removeIf(w -> w.card.cb == cb)) update();
    }

    @Override
    boolean confirming() {
        return waiting();
    }

    @Override
    String pendingConfirmText() {
        return queue.isEmpty() ? null : queue.get(0).title;
    }

    @Override
    List<String> pendingOptions() {
        return queue.isEmpty() ? null : queue.get(0).card.options;
    }

    /** There are no chats in Buddy MCP. */
    @Override
    Sessions.Session pendingChat() {
        return null;
    }

    @Override
    boolean waitingIn(Sessions.Session s) {
        return false;
    }

    @Override
    List<String[]> openCards() {
        List<String[]> out = new ArrayList<>();
        for (Waiting w : queue) out.add(new String[]{w.card.chat, w.title, w.choices.isEmpty() ? "" : "ask", null});
        return out;
    }

    @Override
    void bringForward(String chat, String text) {
    }

    @Override
    void pickFromApp(String option) {
        if (!queue.isEmpty()) answer(queue.get(0), true, option);
    }

    @Override
    void answerFromApp(boolean approved) {
        if (!queue.isEmpty()) answer(queue.get(0), approved, null);
    }

    /** A card here has no field for what the user wants changed. */
    @Override
    void changeFromApp(String change) {
    }

    /** No card here approves itself. */
    @Override
    long[] countdown() {
        return null;
    }

    @Override
    void stopCountdown() {
    }
}
