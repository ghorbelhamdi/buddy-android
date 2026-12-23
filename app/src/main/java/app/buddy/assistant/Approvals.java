package app.buddy.assistant;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Decides a risky action on the screen: by the Smart reviewer, the approval the user gave just before, the chat's run
 * rule, or a card now (ApprovalOrder has the order). It sees only the Risk, not the screen, so it decides as well for a
 * screen layer in another app.
 */
final class Approvals {
    private Approvals() {
    }

    /**
     * null when the action may go ahead, else what the agent is told; for a link, the card's own answer. On the tool's
     * thread, as Guard and the card go by the chat that calls.
     */
    static String decide(BuddyCore core, Risk r, ScreenCall c) throws InterruptedException {
        if (r.kind == null) return "BLOCKED: Buddy doesn't know this kind of step, so it can't ask the user about it. Don't retry it.";
        String answer = ApprovalOrder.decide(new Asking(core, r, c), r.review, r.send, r.otherRisk, r.ruleEligible, r.named, r.draft);
        if (answer == null || r.kind == Risk.Kind.OPEN_URL) return answer;
        if (answer.startsWith("CHANGES")) return "Not tapped: the user wants changes first. " + answer;
        return "BLOCKED by Buddy's safety rule: the user did not approve “" + what(r) + "”. Don't retry it; "
                + "ask the user what they want.";
    }

    /** The action in English, for the agent and the reviewer. */
    private static String what(Risk r) {
        switch (r.kind) {
            case ENTER: return "Press Enter to send";
            case OPEN_URL: return "Open " + r.draft;
            default: return "Tap “" + (r.label == null ? "this" : r.label) + "”";
        }
    }

    /** The same on the card, in the user's language, with the app's name where it is known. */
    private static String onCard(BuddyCore core, Risk r) {
        switch (r.kind) {
            case ENTER: return r.app == null ? core.getString(R.string.tools_card_enter) : core.getString(R.string.tools_card_enter_in, r.app);
            case OPEN_URL: return core.getString(R.string.tools_card_open_url, r.draft);
            default:
                if (r.label == null) {
                    return r.app == null ? core.getString(R.string.tools_card_tap_this) : core.getString(R.string.tools_card_tap_this_in, r.app);
                }
                return r.app == null ? core.getString(R.string.tools_card_tap, r.label)
                        : core.getString(R.string.tools_card_tap_in, r.label, r.app);
        }
    }

    /** One action's steps through ApprovalOrder. */
    private static final class Asking implements ApprovalOrder.Steps {
        private final BuddyCore core;
        private final Risk r;
        private final ScreenCall c;
        /** Under the action on the card: the text that would be sent, or why the reviewer leaves it to the user. */
        private String detail;

        Asking(BuddyCore core, Risk r, ScreenCall c) {
            this.core = core;
            this.r = r;
            this.c = c;
            detail = r.kind == Risk.Kind.OPEN_URL ? null : r.draft; // (a link is in the action's own line)
        }

        /** A temporary session of the reviewer's looks at the user's request, the agent's note and the screen. */
        @Override
        public String review() throws InterruptedException {
            final String[][] ctx = new String[1][];
            final CountDownLatch got = new CountDownLatch(1);
            core.runOnMain(() -> {
                ctx[0] = ChatHub.get(core).reviewContext(c.chat);
                got.countDown();
            });
            got.await(2, TimeUnit.SECONDS);
            String[] cx = ctx[0];
            String harness = Reviewer.harness(core, cx == null ? null : cx[0]);
            if (harness == null) {
                detail = core.getString(R.string.tools_card_no_reviewer);
                return null;
            }
            ScreenLayer layer = core.screen();
            if (layer != null) layer.showStatus(core.getString(R.string.tools_status_checking_tap));
            Reviewer.Decision d = Reviewer.review(core, harness, cx == null ? null : cx[1], cx == null ? null : cx[2],
                    what(r) + (r.app == null ? "" : " in " + r.app), r.reviewScreen);
            String why = core.getString("block".equals(d.decision) ? R.string.tools_card_reviewer_block : R.string.tools_card_reviewer_ask,
                    d.by, d.reason);
            detail = (r.draft == null || r.draft.isEmpty() ? "" : core.getString(R.string.tools_card_quote, r.draft) + "\n") + why;
            if ("allow".equals(d.decision)) r.by = Risk.BY_REVIEWER;
            return d.decision;
        }

        @Override
        public boolean takeApproval(boolean send, String content, boolean otherRisk) {
            String how = Guard.takenApproval(send, content, otherRisk);
            if (how != null) r.by = how;
            return how != null;
        }

        @Override
        public boolean runRule() {
            if (!Guard.runRule(core, r.pkg, r.listedOnly)) return false;
            r.by = Risk.BY_RULE;
            core.tools.noteInChat(c.chat, core.getString(R.string.run_rule_approved, onCard(core, r)));
            return true;
        }

        @Override
        public String card(boolean send) throws InterruptedException {
            String action = onCard(core, r);
            String summary = detail == null || detail.trim().isEmpty() ? action
                    : core.getString(R.string.tools_card_detail, action, detail.contains("\n") || detail.startsWith("“")
                    ? detail.trim() : core.getString(R.string.tools_card_quote, detail.trim()));
            Tools.CARD_SHOWN.set(true);
            // one about money is answered on the phone only (as Tools.ask does); a link is no payment, whatever it says
            boolean money = r.kind != Risk.Kind.OPEN_URL && (r.money || WebDevices.money(what(r)) || WebDevices.money(summary));
            String answer = money ? WebDevices.askOnPhone(core, summary, send) : core.askConfirm(summary, send);
            if (answer.startsWith("APPROVED")) r.by = BuddyCore.selfApproved(answer) ? Risk.BY_COUNTDOWN : Risk.BY_USER;
            return answer;
        }
    }
}
