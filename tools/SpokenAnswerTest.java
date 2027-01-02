package app.buddy.assistant;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs SpokenAnswer with the words of every language (tools/spoken-answer-test.sh). */
final class SpokenAnswerTest {
    static int n, bad;

    static void check(String what, Object got, Object want) {
        n++;
        if (got == null ? want == null : got.equals(want)) return;
        bad++;
        System.out.println("FAILED " + what + ": " + got + ", not " + want);
    }

    static String text(String xml, String name) {
        Matcher m = Pattern.compile("name=\"" + name + "\">([^<]*)<").matcher(xml);
        return m.find() ? m.group(1).replace("\\'", "'") : "";
    }

    public static void main(String[] a) throws Exception {
        String en = new String(Files.readAllBytes(new File("app/src/full/res/values/strings_full.xml").toPath()), StandardCharsets.UTF_8);
        String yes = text(en, "voice_card_yes"), no = text(en, "voice_card_no");
        for (String s : new String[]{"yes", "Yes.", "OK!", "okay", "approve", "Yes, approve", "Go ahead", "yes yes", "Yes, please", "do it"})
            check(s, SpokenAnswer.verdict(s, yes, no, Locale.ENGLISH), true);
        for (String s : new String[]{"no", "No!", "deny", "stop", "Don't", "don\u2019t", "no no no", "cancel that", "no, don't", "stop it now"})
            check(s, SpokenAnswer.verdict(s, yes, no, Locale.ENGLISH), false);
        // yes and no in it, or neither: asked again
        for (String s : new String[]{"No problem, go ahead", "no worries, approve", "okay, stop", "yes, no", "no, go ahead", "don't do it", "okay, wait", "what?"})
            check(s, SpokenAnswer.verdict(s, yes, no, Locale.ENGLISH), null);
        // never an approval: these had a yes word in them
        for (String s : new String[]{"don't do it", "Don\u2019t do it", "do not do it", "okay, wait", "okay stop", "yes but not now",
                "I'm not okay with that", "is that ok", "never do it", "okay let me look first", "yesterday", "", " ", "?", "yes no"})
            check(s + " isn't a yes", Boolean.TRUE.equals(SpokenAnswer.verdict(s, yes, no, Locale.ENGLISH)), false);
        check("an option", SpokenAnswer.same("send it!", "Send it", Locale.ENGLISH), true);
        check("not that option", SpokenAnswer.same("don't send it", "Send it", Locale.ENGLISH), false);
        check("part of an option", SpokenAnswer.same("send", "Send it", Locale.ENGLISH), false);
        check("an option without letters", SpokenAnswer.same("", "?", Locale.ENGLISH), false);
        int langs = 0;
        for (File d : new File("app/src/full/res").listFiles()) {
            File f = new File(d, "strings_full.xml");
            if (!d.getName().startsWith("values") || !f.isFile()) continue;
            String x = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), q = d.getName().replace("values", "").replace("-", "");
            Locale l = q.isEmpty() ? Locale.ENGLISH : new Locale(q.startsWith("zh") ? "zh" : q);
            String y = text(x, "voice_card_yes"), z = text(x, "voice_card_no");
            langs++;
            check(d + " has both lists", !y.isEmpty() && !z.isEmpty(), true);
            for (String w : y.split(",")) check(d + " " + w, SpokenAnswer.verdict(w, y, z, l), true);
            for (String w : z.split(",")) {
                check(d + " " + w, SpokenAnswer.verdict(w, y, z, l), false);
                for (String v : y.split(",")) { // a no word next to a yes word never approves
                    check(d + " " + w + " " + v, Boolean.TRUE.equals(SpokenAnswer.verdict(w + " " + v, y, z, l)), false);
                    check(d + " " + v + " " + w, Boolean.TRUE.equals(SpokenAnswer.verdict(v + ", " + w, y, z, l)), false);
                }
            }
        }
        check("languages", langs >= 20, true);
        System.out.println("spoken answers: " + n + " checks, " + bad + " failed");
        if (bad > 0) System.exit(1);
    }
}
