package app.buddy.assistant;

import java.text.Normalizer;
import java.util.Locale;

/**
 * What was said to an approval card or a question that Buddy read out (Settings, Voice, "Answer cards by voice").
 * Only words that say yes and nothing else approve: with a yes looked for anywhere in it, "don't do it" (the yes words
 * have "do it") and "okay, wait" approved. With a no alone it is a no; with both ("no problem, go ahead", "don't do
 * it") or neither it is unclear: Buddy asks again and never guesses. Plain Java (tools/spoken-answer-test.sh runs it
 * with the lists of every language).
 */
final class SpokenAnswer {
    /** TRUE: approve, FALSE: deny, null: neither, or both. The lists are comma-separated words and phrases. */
    static Boolean verdict(String heard, String yesList, String noList, Locale l) {
        String h = norm(heard, l), rest = " " + h + " ";
        if (h.isEmpty()) return null;
        String[] nos = noList.split(",");
        for (int i = 0; i < nos.length; i++) nos[i] = norm(nos[i], l);
        java.util.Arrays.sort(nos, (a, b) -> b.length() - a.length()); // (a longer one whole, not a word of it)
        boolean no = false;
        for (String n : nos) {
            if (n.isEmpty()) continue;
            while (rest.contains(" " + n + " ")) {
                no = true;
                rest = rest.replace(" " + n + " ", " ");
            }
        }
        if (!no) return onlyOf(h.replace(" ", ""), yesList, l) ? true : null;
        boolean yes = false;
        for (String w : yesList.split(",")) {
            String y = norm(w, l);
            yes |= !y.isEmpty() && rest.contains(" " + y + " ");
        }
        return yes ? null : false;
    }

    /** Did they say just this option? More than its words ("don't send it" for "Send") is an answer of their own. */
    static boolean same(String heard, String option, Locale l) {
        String o = norm(option, l);
        return !o.isEmpty() && o.equals(norm(heard, l));
    }

    /** Is it made of these words alone, once or several times ("yes, approve")? Without spaces: Japanese has none. */
    private static boolean onlyOf(String said, String list, Locale l) {
        boolean[] upTo = new boolean[said.length() + 1];
        upTo[0] = true;
        for (int i = 0; i < said.length(); i++) {
            if (!upTo[i]) continue;
            for (String w : list.split(",")) {
                String y = norm(w, l).replace(" ", "");
                if (!y.isEmpty() && said.startsWith(y, i)) upTo[i + y.length()] = true;
            }
        }
        return !said.isEmpty() && upTo[said.length()];
    }

    /** Lower case, apostrophes of any shape gone ("don't", "d'accord"), other signs as spaces: both sides the same way. */
    static String norm(String s, Locale l) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFC).toLowerCase(l)
                .replaceAll("['\u2018\u2019\u02bc\u00b4`]", "").replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
    }

    private SpokenAnswer() {}
}
