package app.buddy.assistant;

import java.text.Normalizer;
import java.util.BitSet;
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
        boolean byRule = ruleEligible, blocked = false;
        if (review) {
            String said = steps.review();
            if ("allow".equals(said)) return null;
            byRule &= "ask".equals(said);
            blocked = "block".equals(said); // (its reason is for the user to see, whatever they approved before)
            send = false; // the reviewer didn't take it for a routine send, so no countdown approves it
        }
        // (one that has to name something, with nothing given to name, is covered by no approval)
        if (!blocked && (!named || draft != null) && steps.takeApproval(send, named ? draft : null, otherRisk)) return null;
        if (byRule && steps.runRule()) return null;
        String answer = steps.card(send);
        return answer.startsWith("APPROVED") ? null : answer;
    }

    /**
     * Does an approval whose confirm said approved cover this action? auto: a rule's countdown gave it, or a search went
     * ahead since, so it covers a send only. content: the message or link, which approved has to name (names); null: not known.
     */
    static boolean covers(String approved, boolean auto, boolean send, String content) {
        return (send || !auto) && (content == null || approved != null && names(approved, content));
    }

    /**
     * Does the approved text say content, as whole words? "ok" isn't named by "Look", nor a link by a longer one. In
     * doubt it isn't: that shows one more card, the other mistake sends what nobody approved.
     */
    private static boolean names(String approved, String content) {
        if (content.trim().isEmpty()) return true; // (nothing written: there is nothing to name; ApprovalWords looks at the button then)
        BitSet cuts = new BitSet();
        String in = plain(approved, cuts), what = plain(content, new BitSet());
        if (what.isEmpty()) return false; // (only quotes)
        for (int at = in.indexOf(what); at >= 0; at = in.indexOf(what, at + 1)) {
            if (edge(in, cuts, at, true, what) && edge(in, cuts, at + what.length(), false, what)) return true;
        }
        return false;
    }

    /**
     * For comparing what was approved with what's sent: case, spacing and quote styles don't matter. cuts: gets where
     * in the result a quote stood, which ends a word also in the languages that write without spaces.
     */
    private static String plain(String s, BitSet cuts) {
        s = Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (int i = 0, n; i < s.length(); i += n) {
            int c = s.codePointAt(i);
            n = Character.charCount(c);
            if (c == 0xfe0e || c == 0xfe0f) continue; // (how an emoji is drawn, not which one it is)
            if (c == 0x200b || c == 0x2060 || c == 0xfeff) continue; // (nothing to see: some editors put them into their text)
            if ("\u201c\u201d\u201e\u00ab\u00bb\u2018\u2019\"'".indexOf(c) >= 0) {
                boolean inWord = (c == '\'' || c == '\u2019') && i > 0 && i + n < s.length()
                        && apostrophe(s.codePointBefore(i)) && apostrophe(s.codePointAt(i + n));
                if (!inWord) cuts.set(b.length());
            } else if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
            } else {
                b.appendCodePoint(c);
            }
        }
        while (b.length() > 0 && b.charAt(b.length() - 1) == ' ') b.setLength(b.length() - 1);
        return b.toString();
    }

    /** Signs that hold a link, a number or a word together when no space follows them. */
    private static final String JOINS = "./\\?&=#%+@_~-$";
    /** Signs that end a sentence after a link. */
    private static final String ENDS = ".,;:!?)]}>*";

    /** Does a word begin (start) or end at this place of s, where the text what was found? */
    private static boolean edge(String s, BitSet cuts, int at, boolean start, String what) {
        if (at == 0 || at == s.length() || cuts.get(at)) return true;
        final int before = s.codePointBefore(at), after = s.codePointAt(at);
        final int in = start ? after : before, out = start ? before : after;
        // (inside one character or word: an accent or a vowel sign, a joiner of emoji or, in Persian, of a word's parts, a skin tone)
        if (mark(after) || before == 0x200c || after == 0x200c || before == 0x200d || after == 0x200d || after >= 0x1f3fb && after <= 0x1f3ff) return false;
        if (out == ' ') return true;
        final boolean link = what.contains("://");
        final boolean letterIn = Character.isLetterOrDigit(in) || mark(in), letterOut = Character.isLetterOrDigit(out) || mark(out);
        if (letterOut) {
            if (letterIn ? spaced(in) && spaced(out) : spaced(out)) return false;
            return !(link && !start) && glued(in, out, what);
        }
        if (Character.isDigit(in) && (Character.getType(out) == Character.CURRENCY_SYMBOL || "-+%\u00b0".indexOf(out) >= 0)) return false;
        if (!letterIn && (in == out || symbol(in) && symbol(out))) return false; // "!" of "!!", one emoji of several
        final int step = Character.charCount(out);
        if (link && !start) { // (what follows a link belongs to it, but for the end of a sentence or its last slash)
            int i = at;
            if (s.charAt(i) == '/') i++;
            while (i < s.length() && !cuts.get(i) && ENDS.indexOf(s.charAt(i)) >= 0) i++;
            return i == s.length() || cuts.get(i) || s.charAt(i) == ' ' || s.charAt(i) > 0x2e7f && !Character.isLetterOrDigit(s.codePointAt(i));
        }
        final int next = start ? at - step : at + step; // the far side of the sign beside it
        if (next <= 0 || next >= s.length() || cuts.get(next)) return true;
        final int far = start ? s.codePointBefore(next) : s.codePointAt(next);
        if ((out == ',' || out == ':') && Character.isDigit(in) && Character.isDigit(far)) return false; // 1,000 and 10:30
        return JOINS.indexOf(out) < 0 || !(Character.isLetterOrDigit(far) || JOINS.indexOf(far) >= 0 && far != out);
    }

    /**
     * Two characters without a space or a sign between them, at least one of a language that writes so (Chinese,
     * Japanese, Thai and its neighbours): may a word end there? Only a text that is no single short word is taken for
     * whole there; a shorter one has to stand in quotes or between signs, as it does on its own.
     */
    private static boolean glued(int in, int out, String what) {
        if (Character.isDigit(in) || Character.isDigit(out)) return false; // (3 of 3点)
        if (katakana(in) && katakana(out)) return false; // (its words are told apart by the change of script)
        int letters = 0;
        for (int i = 0, c; i < what.length(); i += Character.charCount(c)) {
            c = what.codePointAt(i);
            if (Character.isLetterOrDigit(c) || mark(c)) letters++;
        }
        boolean syllables = alphabet(in) && alphabet(out); // (Thai spells its words out: two letters are hardly one)
        return letters >= (syllables ? 5 : 2);
    }

    /** A letter or digit of a language that puts spaces between its words. */
    private static boolean spaced(int c) {
        return (Character.isLetterOrDigit(c) || mark(c)) && !Character.isIdeographic(c) && !kana(c) && !alphabet(c);
    }

    /** A letter beside which ' is an apostrophe; Korean has none, there it is a quote before a particle. */
    private static boolean apostrophe(int c) {
        return spaced(c) && Character.UnicodeScript.of(c) != Character.UnicodeScript.HANGUL;
    }

    private static boolean mark(int c) {
        int t = Character.getType(c);
        return t == Character.NON_SPACING_MARK || t == Character.COMBINING_SPACING_MARK || t == Character.ENCLOSING_MARK;
    }

    private static boolean symbol(int c) {
        int t = Character.getType(c);
        return t == Character.OTHER_SYMBOL || t == Character.SURROGATE || t == Character.UNASSIGNED;
    }

    private static boolean kana(int c) {
        return c >= 0x3040 && c <= 0x30ff || c >= 0x31f0 && c <= 0x31ff || c >= 0xff66 && c <= 0xff9f;
    }

    private static boolean katakana(int c) {
        return kana(c) && c > 0x309f;
    }

    /** Thai, Lao, Burmese and Khmer: alphabets without spaces between the words. */
    private static boolean alphabet(int c) {
        return c >= 0x0e00 && c <= 0x0eff || c >= 0x1000 && c <= 0x109f || c >= 0x1780 && c <= 0x17ff;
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
