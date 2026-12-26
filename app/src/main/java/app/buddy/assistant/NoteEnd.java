package app.buddy.assistant;

/**
 * What becomes of the messages the user added while the agent worked, and which it never got, when its run is over
 * (ChatHub.settleNotes), and on which of them "Send now" is offered. Plain Java, so tools/noteend-test.sh runs it on a
 * computer.
 */
final class NoteEnd {
    enum To {
        /** Auto hands the task on: the next agent gets them with it. */
        NEXT_AGENT,
        /** The next message, sent by itself: the run is over and nobody stopped it. */
        MESSAGE,
        /** The next message, sent at once: the user stopped the run for them. */
        SEND_NOW,
        /** Back into the message box: the user stopped the run, and Stop means stop. */
        BOX
    }

    private NoteEnd() {
    }

    /**
     * outcome: how the run ended ("stopped" for the user's Stop, whatever the agent still said). run: its number;
     * sendNow: that of the run the user stopped with Send now, 0 for none (a plain Stop after it makes it 0 again).
     */
    static To of(boolean handed, String outcome, int run, int sendNow) {
        if (handed) return To.NEXT_AGENT;
        if (!"stopped".equals(outcome)) return To.MESSAGE;
        return sendNow != 0 && sendNow == run ? To.SEND_NOW : To.BOX;
    }

    /**
     * Send now on a message that still waits. Not where the Stop in it means more than this chat's one run: a team's
     * leader (its members stop too), a member or helper (the leader waits for it), a notification rule's run (its
     * limits end with it), and while Auto is handing the task on or trying an agent for it.
     */
    static boolean offered(boolean member, boolean team, boolean rule, boolean handingOn) {
        return !member && !team && !rule && !handingOn;
    }

    /** What the agent is told before the words. */
    static final String ADDED = "(Added while you were working; if it asks something, answer it:) ";
    static final String STOPPED_FOR = "(The user stopped your last step to say this. Unless it says otherwise, go on with "
            + "the task with it in mind; if it asks something, answer it too:) ";

    /**
     * Does the next run get what this one was for again (its message and files)? Only when it showed nothing: its agent
     * may have been stopped before it had them, and would know nothing of the task. anew: the next run starts a
     * conversation of its own (another agent took the chat over, a fork, an edited message), so it knows nothing either.
     */
    static boolean again(To to, boolean showedSomething, boolean anew) {
        return !showedSomething && (to == To.SEND_NOW || to == To.MESSAGE && anew);
    }

    /** What the agent is told before the words; task: what the run before was for, when it gets that again, else null. */
    static String lead(To to, String task) {
        String lead = to == To.SEND_NOW ? STOPPED_FOR : ADDED;
        if (task == null || task.trim().isEmpty()) return lead;
        return "(The user's message before this one, in case it didn't reach you:)\n" + task.trim() + "\n\n" + lead;
    }
}
