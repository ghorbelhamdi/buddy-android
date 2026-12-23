package app.buddy.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Cuts a reply into pieces for a speech server: the first is heard while the next is made, and no request is longer than
 * a server takes (OpenAI's format stops at 4,096 characters). Plain Java (tools/speech-text-test.sh runs it).
 */
final class SpeechText {
    /** About how long a piece is, and the longest a sentence may make it. */
    static final int PIECE = 600, MOST = 1200;

    private SpeechText() {
    }

    /** The text in order, every character of it but for stretches of nothing but spaces; cut at sentence ends. */
    static List<String> cut(String text) {
        List<String> out = new ArrayList<>();
        for (int from = 0; from < text.length(); ) {
            int to = end(text, from);
            String piece = text.substring(from, to);
            if (!piece.trim().isEmpty()) out.add(piece); // (nothing to say: a server may answer that with an error)
            from = to;
        }
        return out;
    }

    /** Where the piece that starts at from ends. */
    private static int end(String t, int from) {
        if (t.length() - from <= PIECE) return t.length();
        // (spaces, and the commas of scripts that put none after them)
        int full = from + PIECE, most = Math.min(t.length(), from + MOST);
        int sentence = -1, word = -1;
        for (int i = from; i < most; i++) {
            int after = afterSentence(t, i);
            if (after > 0 && after <= most) {
                if (after <= full) sentence = after;
                else return sentence > 0 ? sentence : after; // (the first one is a long sentence: kept whole)
            }
            if (i < full && (Character.isWhitespace(t.charAt(i)) || "،؛、，；：".indexOf(t.charAt(i)) >= 0)) word = i + 1;
            if (i >= full && sentence > 0) break;
        }
        if (sentence > 0) return sentence;
        return word > 0 ? word : whole(t, from, full);
    }

    /** When a sentence ends with the mark at i: where the next one starts, past closing quotes and spaces. Else -1. */
    private static int afterSentence(String t, int i) {
        char c = t.charAt(i);
        boolean always = c == '\n' || "。！？｡．؟۔।॥".indexOf(c) >= 0; // (no space follows these, or needs to)
        if (!always && ".!?…".indexOf(c) < 0) return -1;
        int j = i + 1;
        while (j < t.length() && "\"'”’»)]」』）】".indexOf(t.charAt(j)) >= 0) j++;
        if (!always && j < t.length() && !Character.isWhitespace(t.charAt(j))) return -1; // ("3.14", "buddy.app")
        while (j < t.length() && Character.isWhitespace(t.charAt(j))) j++;
        return j;
    }

    /** A cut at at, or a little before it where that would part an emoji, a flag or a letter from its accent. */
    private static int whole(String t, int from, int at) {
        int cut = at;
        while (cut > from && joined(t, from, cut)) cut -= Character.charCount(t.codePointBefore(cut));
        if (cut > from) return cut;
        return Character.isLowSurrogate(t.charAt(at)) && Character.isHighSurrogate(t.charAt(at - 1)) ? at - 1 : at;
    }

    /** Whether what stands before cut and what stands after it are one sign. */
    private static boolean joined(String t, int from, int cut) {
        if (Character.isLowSurrogate(t.charAt(cut)) && Character.isHighSurrogate(t.charAt(cut - 1))) return true;
        int next = t.codePointAt(cut), before = t.codePointBefore(cut), type = Character.getType(next);
        if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK
                || next == 0x200D || before == 0x200D || next >= 0x1F3FB && next <= 0x1F3FF
                || next >= 0xE0020 && next <= 0xE007F) return true;
        if (!flag(next)) return false;
        int flags = 0; // (a flag is two of these: a cut may stand after each second one)
        for (int i = cut; i > from && flag(t.codePointBefore(i)); i -= 2) flags++;
        return flags % 2 == 1;
    }

    private static boolean flag(int codePoint) {
        return codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF;
    }
}
