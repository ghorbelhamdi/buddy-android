package app.buddy.assistant;

/** The screen layer runs inside Buddy itself: its questions are decided right here. */
final class LocalApprover implements Approver {
    private final BuddyCore core;

    LocalApprover(BuddyCore core) {
        this.core = core;
    }

    @Override
    public String approve(Risk r, ScreenCall c) throws InterruptedException {
        return Approvals.decide(core, r, c);
    }
}
