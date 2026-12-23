package app.buddy.assistant;

/**
 * ApprovalOrder on a computer, run by tools/approvals-test.sh: who decides a risky action, in which order, and what is
 * left of a pending approval afterwards. The chat, its approval and the user are played by Chat, which keeps an approval
 * as Guard does: one approval, one action.
 */
public final class ApprovalsTest {
    static int n, failed;

    /** A chat with what the user set for it, the approval it holds and what its card and the reviewer would answer. */
    static final class Chat implements ApprovalOrder.Steps {
        /** The chat's approvals choice, and whether the app is on its own list. */
        String choice = "";
        boolean listed;
        /** The pending approval's text (null: none); sendOnly: its words are only about sending; auto: a countdown's. */
        String approved;
        boolean sendOnly, auto;
        /** Enter on a web page or in a browser. */
        boolean listedOnly;
        /** What the reviewer says, null: none is signed in; and what the user answers on a card. */
        String reviewer, answer = "DENIED";
        /** What happened. */
        int reviews, cards, byRule;
        boolean cardSends;

        @Override
        public String review() {
            reviews++;
            return reviewer;
        }

        @Override
        public boolean takeApproval(boolean send, String content, boolean otherRisk) {
            if (approved == null || otherRisk && sendOnly) return false;
            boolean ok = ApprovalOrder.covers(approved, auto, send, content);
            approved = null;
            return ok;
        }

        @Override
        public boolean runRule() {
            if (!ApprovalOrder.ruleCovers(choice, listed, listedOnly)) return false;
            byRule++;
            return true;
        }

        @Override
        public String card(boolean send) {
            cards++;
            cardSends = send;
            return answer;
        }

        Chat approved(String text, boolean sendOnly) {
            approved = text;
            this.sendOnly = sendOnly;
            return this;
        }

        Chat routine() {
            choice = "routine";
            return this;
        }

        Chat reviewer(String says) {
            reviewer = says;
            return this;
        }

        /** A tap the rules didn't catch, in an app set to Smart. */
        String smart() throws InterruptedException {
            return ApprovalOrder.decide(this, true, false, false, true, false, null);
        }

        /** A tap on Send, or Enter after typing, with text in the field. */
        String send(String text) throws InterruptedException {
            return ApprovalOrder.decide(this, false, true, false, true, true, text);
        }

        /** A tap on a button that pays, with text in some field of the page. */
        String pay(String text) throws InterruptedException {
            return ApprovalOrder.decide(this, false, false, true, false, false, text);
        }

        /** A notification rule's run opens a link. */
        String link(String url) throws InterruptedException {
            return ApprovalOrder.decide(this, false, false, false, false, true, url);
        }
    }

    public static void main(String[] args) throws Exception {
        smart();
        runRule();
        links();
        approvals();
        System.out.println(n + " checks, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void smart() throws Exception {
        Chat c = new Chat().reviewer("allow").approved("Send “hi” to Anna", true);
        check("Smart: allow goes ahead", c.smart() == null && c.cards == 0);
        check("Smart: allow leaves the pending approval", c.approved != null);
        check("  which then covers the send it was for", c.send("hi") == null && c.cards == 0 && c.approved == null);

        c = new Chat().reviewer("ask").approved("Turn on Bluetooth", false);
        check("Smart: the approval given before covers what the reviewer asks about", c.smart() == null && c.cards == 0);
        check("  and is used up", c.approved == null);

        c = new Chat().reviewer("ask");
        check("Smart: ask shows a card", "DENIED".equals(c.smart()) && c.cards == 1);
        c = new Chat().reviewer("block");
        c.answer = "APPROVED";
        check("Smart: after a block the user may still approve", c.smart() == null && c.cards == 1);

        c = new Chat().reviewer("ask");
        String said = ApprovalOrder.decide(c, true, true, false, false, false, "hi");
        check("Smart: Enter after an ask counts as no send", said != null && c.cards == 1 && !c.cardSends);
        c = new Chat().reviewer("ask").approved("Send “hi”", true);
        c.auto = true;
        ApprovalOrder.decide(c, true, true, false, false, false, "hi");
        check("  so a countdown's approval doesn't cover it", c.cards == 1);

        c = new Chat();
        c.send("hi");
        check("no reviewer for what the rules caught", c.reviews == 0);
    }

    private static void runRule() throws Exception {
        Chat c = new Chat().routine().reviewer("block");
        check("Routine allowed: Smart block shows a card", c.smart() != null && c.cards == 1 && c.byRule == 0);
        c = new Chat().routine().reviewer("ask");
        check("Routine allowed: Smart ask goes by the run rule", c.smart() == null && c.cards == 0 && c.byRule == 1);
        c = new Chat().routine(); // (nobody signed in)
        check("Routine allowed: without a reviewer a card asks", c.smart() != null && c.cards == 1 && c.byRule == 0);

        c = new Chat().routine();
        check("Routine allowed: a send goes by the run rule", c.send("hi") == null && c.byRule == 1);
        c = new Chat().routine().approved("Send “hi” to Anna", true);
        check("  the approval comes before the rule", c.send("hi") == null && c.byRule == 0 && c.approved == null);

        c = new Chat().routine();
        c.listedOnly = true;
        check("Routine allowed: Enter in a browser shows a card", c.send("hi") != null && c.cards == 1);
        c = new Chat();
        c.listed = c.listedOnly = true;
        check("  not in one on the chat's own list", c.send("hi") == null && c.cards == 0);
        c = new Chat();
        c.choice = "strict";
        c.listed = true;
        check("Always ask is over the chat's own list", c.send("hi") != null && c.cards == 1);
        c = new Chat().routine();
        check("Routine allowed: paying shows a card", c.pay(null) != null && c.cards == 1 && c.byRule == 0);
    }

    private static void links() throws Exception {
        Chat c = new Chat().approved("Reply “on my way” to Anna", true);
        check("a rule run's link: an approval that doesn't name it doesn't cover it",
                c.link("https://example.com/a") != null && c.cards == 1);
        c = new Chat().approved("Open HTTPS://example.com/a in the browser", false);
        check("  one that names it does", c.link("https://example.com/a") == null && c.cards == 0);
        c = new Chat().approved("Open https://example.com/a", false);
        c.auto = true;
        check("  but not one a countdown gave", c.link("https://example.com/a") != null && c.cards == 1);
        c = new Chat().approved("Open the link", false);
        check("one that has to name something and has nothing to name is covered by none",
                c.link(null) != null && c.cards == 1);
    }

    private static void approvals() throws Exception {
        Chat c = new Chat().approved("Send “hi” to Anna", true);
        check("an approval for sending doesn't cover Pay", c.pay(null) != null && c.cards == 1);
        check("  and stays for its send", c.send("hi") == null && c.cards == 1);
        c = new Chat().approved("Pay 20 € to the shop", false);
        check("an approval for paying covers Pay, whatever stands in a field", c.pay("a note") == null && c.cards == 0);
        check("  once", c.pay(null) != null && c.cards == 1);
        c = new Chat().approved("Send ‘Hi  there’ to Anna", true);
        check("case, spacing and quotes don't matter", c.send("hi there") == null);
        c = new Chat().approved("Send “hi” to Anna", true);
        check("an approval for one text doesn't send another", c.send("bye") != null && c.cards == 1 && c.cardSends);
        c = new Chat().approved("Delete the draft", false);
        c.auto = true;
        check("after a search or a countdown, an approval covers sends only", c.pay(null) != null && c.cards == 1);
        c = new Chat();
        c.answer = "APPROVED automatically";
        check("a yes on the card goes ahead", c.send("hi") == null && c.cards == 1);
        c.answer = "CHANGES REQUESTED: shorter";
        check("  what else the user says comes back as it is", c.answer.equals(c.send("hi")));
    }

    private static void check(String what, boolean ok) {
        n++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }
}
