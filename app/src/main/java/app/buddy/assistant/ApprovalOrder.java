package app.buddy.assistant;

import java.util.Locale;

/**
 * In which order a risky action is decided, and what an approval or a run rule covers. Approvals does the asking.
 * Plain Java that names no other class of Buddy, so tools/approvals-test.sh runs it on a computer.
 */
final class ApprovalOrder {
    private ApprovalOrder() {
    }

    /** What the order asks; each is asked only when it is its turn. */
    interface Steps {
        /** The Smart reviewer's look at the screen: "allow", "ask" or "block"; null when none is signed in. */
        String review() throws InterruptedException;

        /** Uses the approval the user gave just before, if it covers this. content: what it has to name, or null. */
        boolean takeApproval(boolean send, String content, boolean otherRisk);

        /** Does the chat's run rule cover this? Then it is noted in the chat. */
        boolean runRule();

        /** The user's card and its answer, which starts with APPROVED for a yes. send: a rule's countdown may answer. */
        String card(boolean send) throws InterruptedException;
    }

    /**
     * null when the action may go ahead, else the card's answer. The reviewer comes first, and only for what the rules
     * didn't catch: its "allow" leaves a pending approval for the action it was given for, and only its "ask" may go by
     * the run rule. The other flags are Risk's.
     */
    static String decide(Steps steps, boolean review, boolean send, boolean otherRisk, boolean ruleEligible, boolean named,
                         String draft) throws InterruptedException {
        boolean byRule = ruleEligible;
        if (review) {
            String said = steps.review();
            if ("allow".equals(said)) return null;
            byRule &= "ask".equals(said);
            send = false; // the reviewer didn't take it for a routine send, so no countdown approves it
        }
        // (one that has to name something, with nothing given to name, is covered by no approval)
        if ((!named || draft != null) && steps.takeApproval(send, named ? draft : null, otherRisk)) return null;
        if (byRule && steps.runRule()) return null;
        String answer = steps.card(send);
        return answer.startsWith("APPROVED") ? null : answer;
    }

    /**
     * Does an approval whose confirm said approved cover this action? auto: a rule's countdown gave it, or a search went
     * ahead since, so it covers a send only. content: the message or link, which approved has to name; null: not known.
     */
    static boolean covers(String approved, boolean auto, boolean send, String content) {
        return (send || !auto) && (content == null || approved != null && plain(approved).contains(plain(content)));
    }

    /** For comparing what was approved with what's sent: case, spacing and quote styles don't matter. */
    private static String plain(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[\u201c\u201d\u201e\u00ab\u00bb\u2018\u2019\"']", "")
                .replaceAll("\\s+", " ").trim();
    }

    /**
     * Does a chat's run rule cover an app it may cover at all? choice: the chat's approvals ("", "routine" or "strict");
     * listed: the app is on the chat's own list; listedOnly: only that list counts.
     */
    static boolean ruleCovers(String choice, boolean listed, boolean listedOnly) {
        if ("strict".equals(choice)) return false; // "Always ask" is over the chat's own list of allowed apps too
        return (!listedOnly && "routine".equals(choice)) || listed;
    }
}
