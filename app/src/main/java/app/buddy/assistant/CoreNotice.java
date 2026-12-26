package app.buddy.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The buttons on Buddy's notices about its work: an approval card's Deny (its Approve opens a screen:
 * ScreenApprovalActivity), Cancel on a step that waits for the user's tap, Stop on the working notice, Cancel on files sent
 * to Linux and End on live voice, and the Reply on a chat's notice (ReplyNotices). Every app has these notices, so their
 * receiver is apart from the full Buddy's HiddenNotice, which keeps the bubble's, the pause's and the control chip's
 * buttons.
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
            // (a notice an earlier version posted may still send a yes or an option: those are given on the card only)
            if (!intent.getBooleanExtra("ok", false) && intent.getStringExtra("option") == null)
                deny(c.getApplicationContext(), intent.getLongExtra("card", 0), intent.getStringExtra("chat"));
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

    /** Denies the card the notice was made for, on a locked phone too; another card waiting now isn't touched. */
    private static void deny(Context c, long card, String chat) {
        Cards cards = BuddyCore.get().cards();
        boolean answered = cards.answerFromNotice(card, false, null);
        // InlineCards replaces the notice itself when the next card is in the same chat. A button of a card that is gone
        // takes the notice down only when none waits in that chat: else it is the next card's.
        if (cards.ownsNotices() && (answered || !BuddyCore.cardWaiting(chat))) Triggers.approvalDone(c, chat);
    }
}
