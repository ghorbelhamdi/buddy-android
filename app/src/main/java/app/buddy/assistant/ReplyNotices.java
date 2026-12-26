package app.buddy.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import java.util.List;

/**
 * Reply on a chat's notices (Settings: Reply from notifications, off by default), and so on a paired watch, which shows
 * the same notices with their buttons. What is written there goes to the chat as if typed in it. It approves nothing:
 * approval cards' notices have no Reply, and a card that waits goes on waiting. What decides is in NoticeReply.
 */
final class ReplyNotices {
    static final String ACTION = "app.buddy.assistant.REPLY";
    /**
     * Answers to such replies: a channel that vibrates, so that the watch the user wrote on does. The other notices stay
     * on their quiet one (RunNotices.CHANNEL).
     */
    static final String CHANNEL = "replies";
    private static final String WORDS = "words";
    /** Android woke Buddy for the reply: its accessibility service gets this long to connect (a receiver may take 10 s). */
    private static final long SCREEN_MS = 8000;

    private ReplyNotices() {
    }

    static void channel(Context c) {
        NotificationChannel ch = new NotificationChannel(CHANNEL, c.getString(R.string.notice_reply_channel),
                NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription(c.getString(R.string.notice_reply_channel_description));
        ch.setSound(null, null);
        ch.enableVibration(true);
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    /** Does this chat take replies from its notices? Main thread. */
    static boolean takes(Context c, Sessions.Session s) {
        return Prefs.noticeReply(c) && may(c, s);
    }

    /** Is it a chat the user may write in from elsewhere: not incognito, nor a sub-agent's? */
    static boolean may(Context c, Sessions.Session s) {
        return s != null && NoticeReply.chat(s.incognito || ChatHub.get(c).topChat(s).incognito,
                !s.parent.isEmpty() && s.member.isEmpty());
    }

    /** Does this card's notice get a Reply? s: its chat, or null. Main thread. */
    static boolean takes(Context c, Sessions.Session s, Cards.Card card) {
        return NoticeReply.card(takes(c, s), card.options != null && card.handOff == null, card.open, card.inBuddyOnly,
                WebDevices.money(card.text) || card.options != null && WebDevices.money(String.join("\n", card.options)));
    }

    /**
     * The Reply button. card: the question it answers, or null. Its intent is the only one of Buddy's that Android may add
     * to (the words); it names its receiver and its chat, which what is added can't change, and works once.
     */
    static Notification.Action action(Context c, Sessions.Session s, Cards.Card card) {
        long number = NoticeReply.number();
        PendingIntent send = PendingIntent.getBroadcast(c, 0, new Intent(c, CoreNotice.class).setAction(ACTION)
                        .setIdentifier("reply-" + number).putExtra("number", number).putExtra("chat", s.id)
                        .putExtra("card", card == null ? 0 : card.id),
                PendingIntent.FLAG_ONE_SHOT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        List<String> choices = NoticeReply.choices(card == null ? null : card.options, c.getString(R.string.notice_reply_yes),
                c.getString(R.string.notice_reply_no), c.getString(R.string.notice_reply_go_on),
                c.getString(R.string.notice_reply_explain));
        String label = c.getString(R.string.notice_reply);
        return new Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ms_arrow_upward), label, send)
                .addRemoteInput(new RemoteInput.Builder(WORDS).setLabel(label).setAllowFreeFormInput(true)
                        .setChoices(choices.toArray(new CharSequence[0])).build())
                .setAllowGeneratedReplies(false) // (so no other service reads the answer to guess replies)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                .build();
    }

    /** A reply arrived (CoreNotice). over: to be finished once it is where it goes. Main thread. */
    static void received(Context c, Intent intent, BroadcastReceiver.PendingResult over) {
        final Context app = c.getApplicationContext();
        Bundle in = RemoteInput.getResultsFromIntent(intent);
        final String words = NoticeReply.words(in == null ? null : in.getCharSequence(WORDS));
        final String chat = String.valueOf(intent.getStringExtra("chat"));
        final long card = intent.getLongExtra("card", 0);
        final long until = SystemClock.elapsedRealtime() + SCREEN_MS;
        BuddyCore.get().keepRunning(); // (a tap on a notification lets Buddy start its service)
        if (!NoticeReply.first(intent.getLongExtra("number", 0))) {
            over.finish();
            return;
        }
        new Runnable() {
            @Override
            public void run() {
                if (Schedules.noScreen(app) && SystemClock.elapsedRealtime() < until) {
                    BuddyCore.get().mainHandler().postDelayed(this, 300);
                    return;
                }
                try {
                    deliver(app, chat, card, words);
                } finally {
                    over.finish();
                }
            }
        }.run();
    }

    private static void deliver(Context app, String chat, long card, String words) {
        BuddyCore core = BuddyCore.get();
        Sessions.Session s = ChatHub.get(app).sessions.find(chat);
        switch (NoticeReply.goes(Prefs.noticeReply(app), may(app, s), words)) {
            case OFF:
                failed(app, chat, may(app, s) ? s : null, app.getString(R.string.notice_reply_off), words);
                break;
            case GONE:
                failed(app, chat, null, app.getString(R.string.notice_reply_gone), words);
                break;
            case EMPTY:
                failed(app, chat, s, null, words);
                break;
            default:
                String err = null;
                if (card == 0 || !core.cards().answerQuestion(card, words)) err = send(app, s, words);
                if (err != null) {
                    failed(app, chat, s, err, words);
                    break;
                }
                s.answerNotice = true;
                if (s.autoWaitAt != 0 && !s.running) RunNotices.notifyWaiting(app, s, last(s, Kind.NOTE)); // (no free agent: it says when)
                else sent(app, s, words);
        }
        if (card == 0) return;
        // the question's own notice still says that it is sending: it goes, or shows the card that waits now
        if (BuddyCore.cardWaiting(chat)) core.cards().noticeWaitingCard();
        else Triggers.approvalDone(app, chat);
    }

    /** As the user's message, the way one typed in the chat goes (also a watch's). An error text, or null when sent. */
    static String send(Context app, Sessions.Session s, String words) {
        if (!s.running && !Auto.applies(app, s) && !SetupState.signedIn(app, s.backend))
            return app.getString(R.string.rules_log_not_signed_in, s.brainName());
        ChatHub hub = ChatHub.get(app);
        if (s.running || Schedules.noScreen(app)) return hub.sendFromUser(s, words, null, null, null); // (which says what is missing)
        if (!Edition.ON_DEMAND_SERVICE) {
            // (with the accessibility service, that is what keeps Buddy)
            if (BuddyCore.get().localScreen() == null && !CoreService.coming()) return app.getString(R.string.notice_reply_background);
            return hub.sendFromUser(s, words, null, null, null);
        }
        final String hold = "reply " + s.id;
        CoreService.need(app, CoreService.Why.RUN, hold, null); // (the run takes its own as it starts)
        try {
            if (!CoreService.coming()) return app.getString(R.string.notice_reply_background);
            return hub.sendFromUser(s, words, null, null, null);
        } finally {
            CoreService.release(app, CoreService.Why.RUN, hold);
        }
    }

    /** The chat's newest line of that kind, or "". */
    static String last(Sessions.Session s, Kind kind) {
        synchronized (s.messages) {
            for (int i = s.messages.size() - 1; i >= 0; i--) if (s.messages.get(i).kind == kind) return s.messages.get(i).text;
        }
        return "";
    }

    /** In the place of the chat's notice, which stops waiting with it: what was sent. The answer takes its place. */
    private static void sent(Context c, Sessions.Session s, String words) {
        RunNotices.channel(c);
        RunNotices.post(c, s.id, base(c, RunNotices.CHANNEL, s, c.getString(R.string.notice_reply_sent, s.label()), words)
                .setOnlyAlertOnce(true).build());
    }

    /** It didn't get there: why. The words wait in the chat's message box, or are here when there is no chat (s null). */
    private static void failed(Context c, String chat, Sessions.Session s, String why, String words) {
        StringBuilder b = new StringBuilder(why == null ? "" : why);
        if (s != null && !words.isEmpty()) {
            ChatActivity.keepUnsent(s, words);
            b.append('\n').append(c.getString(R.string.notice_reply_kept));
        } else if (!words.isEmpty()) {
            b.append("\n\u201c").append(words).append('\u201d');
        }
        channel(c);
        RunNotices.post(c, chat,
                base(c, CHANNEL, s, c.getString(R.string.notice_reply_failed), b.toString().trim()).build());
    }

    /** A reply that waited for the chat's run to end couldn't be sent after it: told, if it came from a notice. */
    static void notStarted(Context c, Sessions.Session s, String why) {
        if (!s.answerNotice) return;
        s.answerNotice = false;
        channel(c);
        RunNotices.post(c, s.id, base(c, CHANNEL, s, c.getString(R.string.notice_reply_failed), why).build());
    }

    private static Notification.Builder base(Context c, String channel, Sessions.Session s, String title, String text) {
        Intent to = s == null ? new Intent(c, MainActivity.class) : new Intent(c, ChatActivity.class).putExtra("id", s.id);
        return new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, s == null ? 13 : s.id.hashCode(),
                        to.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true);
    }
}
