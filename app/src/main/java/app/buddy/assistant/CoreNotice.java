package app.buddy.assistant;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The buttons on Buddy's notices about its work: an approval card's Approve, Deny or answer, Cancel on a step that waits
 * for the user's tap, Stop on the working notice, Cancel on files sent to Linux and End on live voice, and the Reply on
 * a chat's notice (ReplyNotices). Every app has
 * these notices, so their receiver is apart from the full Buddy's HiddenNotice, which keeps the bubble's, the pause's
 * and the control chip's buttons.
 */
public final class CoreNotice extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (ReplyNotices.ACTION.equals(intent.getAction())) ReplyNotices.received(c, intent, goAsync());
        else handle(c, intent);
    }

    /**
     * Does what a button asks; false when the action isn't one of these. HiddenNotice passes its broadcasts here too:
     * notices posted before these buttons had their own receiver still name HiddenNotice.
     */
    static boolean handle(Context c, Intent intent) {
        if (Triggers.ACTION_CARD.equals(intent.getAction())) {
            // the user's tap on a notification lets Buddy start its foreground service: the run goes on after the answer
            BuddyCore.get().keepRunning();
            final Context app = c.getApplicationContext();
            final long card = intent.getLongExtra("card", 0);
            final String chat = intent.getStringExtra("chat"), option = intent.getStringExtra("option");
            final boolean ok = intent.getBooleanExtra("ok", false);
            final KeyguardManager lock = app.getSystemService(KeyguardManager.class);
            if (!ok && option == null || !lock.isDeviceLocked()) {
                answer(app, card, chat, ok, option); // (Deny works on a locked phone)
                return true;
            }
            // Approve and a question's answers need the phone unlocked. Right after the user's fingerprint Android can
            // still say it's locked, so it gets a moment; after that the card and its notice stay as they are.
            new Thread(() -> {
                if (NoticeAnswer.unlocks(lock::isDeviceLocked, UNLOCK_MS, Thread::sleep))
                    BuddyCore.get().runOnMain(() -> answer(app, card, chat, ok, option));
            }, "card-answer").start();
            return true;
        }
        if (WorkNotice.ACTION_STOP.equals(intent.getAction())) { // Stop on "working in the background"
            // only the outside sessions when they were all it named (a chat on the real screen has its own Stop)
            if (!intent.getBooleanExtra(WorkNotice.EXTRA_OUTSIDE_ONLY, false)) ChatHub.get(c).stopAll();
            BuddyCore s = BuddyCore.get(); // and the sessions from outside Buddy working on the phone
            String[] named = intent.getStringArrayExtra(WorkNotice.EXTRA_OUTSIDE); // the ones it named
            if (s != null && named != null) for (String k : named) OutsideSessions.stopOutside(s, k);
            return true;
        }
        if (LinuxFiles.ACTION_CANCEL.equals(intent.getAction())) { // Cancel on "Sending … to Linux tools"
            LinuxFiles.cancel(null);
            return true;
        }
        if (CodexLive.ACTION_END.equals(intent.getAction())) { // the live voice notification's End
            CodexLive.end(null);
            return true;
        }
        return false;
    }

    /** How long Android gets to say the phone is unlocked after a fingerprint or PIN. */
    private static final long UNLOCK_MS = 2000;

    /** Answers the card the notice was made for, on the main thread; another card waiting now isn't touched. */
    private static void answer(Context c, long card, String chat, boolean ok, String option) {
        Cards cards = BuddyCore.get().cards();
        // whoever sent it: a yes for a step on the screen comes from the user's finger on a card, never from a notice
        Cards.Card now = cards.currentCard();
        if (ok && now != null && now.id == card && now.smallScreen) return;
        boolean answered = cards.answerFromNotice(card, ok, option);
        // InlineCards replaces the notice itself when the next card is in the same chat. A button of a card that is gone
        // takes the notice down only when none waits in that chat: else it is the next card's.
        if (cards.ownsNotices() && (answered || !BuddyCore.cardWaiting(chat))) Triggers.approvalDone(c, chat);
    }
}
