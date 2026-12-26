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
        words();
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

        c = new Chat().reviewer("block").approved("Send “hi” to Anna", true);
        check("  whatever they approved before", c.smart() != null && c.cards == 1 && c.approved != null);
        check("  which stays for its own step", c.send("hi") == null && c.cards == 1);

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
        // (Enter sends all the field holds: what stood there before this step's text counts, and so does not knowing it)
        c = new Chat().approved("Send “ok” to Anna", true);
        check("an approval for the last words doesn't send the whole field", c.send("Take my car, ok") != null && c.cards == 1);
        c = new Chat().approved("Send “ok” to Anna", true);
        check("  nor a field that can't be read", c.send(null) != null && c.cards == 1 && c.approved != null);
        c = new Chat().approved("Send “ok” to Anna", true);
        check("signs nobody sees don't matter", c.send("ok\u200b") == null);
        c = new Chat().approved("Delete the draft", false);
        c.auto = true;
        check("after a search or a countdown, an approval covers sends only", c.pay(null) != null && c.cards == 1);
        c = new Chat();
        c.answer = "APPROVED automatically";
        check("a yes on the card goes ahead", c.send("hi") == null && c.cards == 1);
        c.answer = "CHANGES REQUESTED: shorter";
        check("  what else the user says comes back as it is", c.answer.equals(c.send("hi")));
    }

    /** An approval names a message only as whole words: {the confirm's text, the message, "yes" or "no"}. */
    private static final String[][] WORDS = {
            {"Send “ok” to Anna", "ok", "yes"}, {"Send ok to Anna", "OK", "yes"}, {"ok", "ok", "yes"},
            {"Look at this and send it", "ok", "no"}, {"Tell her it's broken", "ok", "no"}, {"Send “okay” to Anna", "ok", "no"},
            {"Look, then send “ok”", "ok", "yes"}, // (found inside a word first)
            {"Send \"I'm coming\" to Anna", "I'm coming", "yes"}, {"Send “I’m coming”", "I'm coming", "yes"},
            {"Send “I don't”", "I don", "no"}, {"Send 'no' to Anna", "no", "yes"}, {"Send “Annas”", "Anna", "no"},
            {"Send “Hi Anna!\nSee you” by mail", "Hi Anna! See you", "yes"}, {"Reply:ok", "ok", "yes"},
            {"Send “café”", "caf", "no"}, {"Send “cafe\u0301”", "café", "yes"}, {"Send “cafe\u0301”", "cafe", "no"},
            {"Send “ça va”", "a va", "no"}, {"Send “хорошо”", "хор", "no"}, {"Send “хорошо” to Anna", "Хорошо", "yes"},
            // signs at the ends
            {"Send “See you!” to Anna", "See you!", "yes"}, {"Send See you! to Anna", "See you!", "yes"},
            {"Send “See you!” to Anna", "See you", "yes"}, {"Send (see you).", "see you", "yes"}, {"Send: ok.", "ok", "yes"},
            {"Send “What?”", "?", "no"}, {"Send “?” to Anna", "?", "yes"}, {"Send “!!!”", "!", "no"},
            {"Send “...”", "...", "yes"}, {"Send “¿Qué?”", "¿Qué?", "yes"}, {"Send “ok…”", "ok", "yes"},
            // very short ones and numbers
            {"Send “y” to Anna", "y", "yes"}, {"Reply to Anna", "y", "no"}, {"Send “5”", "5", "yes"}, {"Send “15”", "5", "no"},
            {"Send “3.5”", "3", "no"}, {"Send “1,000”", "1", "no"}, {"Send “10:30”", "30", "no"}, {"Send “$5”", "5", "no"},
            {"Send “-5”", "5", "no"}, {"Send “10:30”", "10:30", "yes"}, {"Send “well-known”", "known", "no"},
            // emoji
            {"Send “👍” to Anna", "👍", "yes"}, {"Send 👍 to Anna", "👍", "yes"}, {"Send “👍👍”", "👍", "no"},
            {"Send “👍🏽”", "👍", "no"}, {"Send “👨\u200d👩\u200d👧”", "👨", "no"}, {"Send “❤\ufe0f”", "❤", "yes"},
            {"Send “😂”", "👍", "no"}, {"Send “ok 👍”", "ok 👍", "yes"},
            // links
            {"Open https://example.com/a", "https://example.com/a", "yes"}, {"Open https://example.com/a.", "https://example.com/a", "yes"},
            {"Open (https://example.com/a), then read", "https://example.com/a", "yes"},
            {"Open https://example.com/ab", "https://example.com/a", "no"}, {"Open https://example.com/a/b", "https://example.com/a", "no"},
            {"Open https://example.com/a?x=1", "https://example.com/a", "no"}, {"Open https://example.com/a,b", "https://example.com/a", "no"},
            {"Open https://example.com.evil.org", "https://example.com", "no"}, {"Open https://example.com:81/", "https://example.com", "no"},
            {"Open https://example.com/a", "https://example.com/", "no"}, {"Open https://example.com/", "https://example.com", "yes"},
            {"Open https://a.org/?u=https://example.com/a", "https://example.com/a", "no"},
            {"打开https://example.com/a。", "https://example.com/a", "yes"},
            // Chinese and Japanese: no spaces
            {"给安娜发送“好”", "好", "yes"}, {"回复安娜：好。", "好", "yes"}, {"发送“你好吗”", "好", "no"},
            {"发送你好给安娜", "你好", "yes"}, {"发送「明天见」", "明天见", "yes"}, {"发送‘好’给安娜", "好", "yes"},
            {"发送OK给安娜", "ok", "yes"}, {"发送“3点见”", "3", "no"}, {"发送“明天见！”给安娜", "明天见！", "yes"},
            {"Annaに「了解です」と送信", "了解です", "yes"}, {"Annaに了解ですと送信", "了解です", "yes"}, {"「はい」と送信", "はい", "yes"},
            {"「ジャパン」と送信", "パン", "no"}, {"「はい」と送信", "は", "no"},
            // Thai, Korean, Hindi
            {"ส่ง “ขอบคุณ” ให้แอนนา", "ขอบคุณ", "yes"}, {"ส่งขอบคุณให้แอนนา", "ขอบคุณ", "yes"}, {"ส่ง “มาก”", "มา", "no"},
            {"ส่ง “มา”", "มา", "yes"}, {"ส่ง “ดีมาก”", "ด", "no"},
            {"안나에게 “안녕”이라고 보내기", "안녕", "yes"}, {"안나에게 '안녕'이라고 보내기", "안녕", "yes"}, {"“안녕히 가세요” 보내기", "안녕", "no"},
            {"“ठीक है” भेजें", "ठीक है", "yes"}, {"“ठीक है” भेजें", "ठीक ह", "no"},
            // right to left
            {"أرسل “حسنا” إلى آنا", "حسنا", "yes"}, {"أرسل حسنا، ثم اخرج", "حسنا", "yes"}, {"أرسل “حسناء”", "حسنا", "no"}, {"שלח “כן” לאנה", "כן", "yes"},
            {"بفرست “می\u200cخواهم”", "خواهم", "no"}, {"بفرست “می\u200cخواهم”", "می", "no"}, {"بفرست “می\u200cخواهم”", "می\u200cخواهم", "yes"},
            // a phone command is named the same way
            {"Run `pm list packages`", "pm list packages", "yes"}, {"Run rm /sdcard/ab", "rm /sdcard/a", "no"},
            {"Send the photo", "", "yes"}, {"Send “hi”", "\"", "no"},
    };

    private static void words() {
        for (String[] w : WORDS) {
            check("“" + w[1] + "” approved by “" + w[0] + "”: " + w[2],
                    ApprovalOrder.covers(w[0], false, true, w[1]) == "yes".equals(w[2]));
        }
        check("an approval without a text names nothing", !ApprovalOrder.covers(null, false, true, "ok"));
    }

    private static void check(String what, boolean ok) {
        n++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }
}
