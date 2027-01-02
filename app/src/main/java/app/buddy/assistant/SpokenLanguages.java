package app.buddy.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The languages voice input is offered in, and their names. Plain Java (tools/voice-test.sh runs it on a computer). */
final class SpokenLanguages {
    private SpokenLanguages() {
    }

    /** {BCP-47 tag, name}. */
    static final String[][] ALL = {
            {"en-US", "English"}, {"fr-FR", "Français"}, {"de-DE", "Deutsch"}, {"ar-TN", "العربية · تونس"},
            {"ar-SA", "العربية"}, {"es-ES", "Español"}, {"it-IT", "Italiano"}, {"pt-PT", "Português"},
            {"pt-BR", "Português · Brasil"}, {"nl-NL", "Nederlands"}, {"tr-TR", "Türkçe"}, {"pl-PL", "Polski"},
            {"cs-CZ", "Čeština"}, {"uk-UA", "Українська"}, {"ru-RU", "Русский"}, {"hi-IN", "हिन्दी"},
            {"ne-NP", "नेपाली"}, {"si-LK", "සිංහල"}, {"id-ID", "Bahasa Indonesia"}, {"vi-VN", "Tiếng Việt"},
            {"fil-PH", "Filipino"}, {"zh-CN", "中文"}, {"ja-JP", "日本語"}, {"ko-KR", "한국어"},
    };

    /** A language in its own words; one that isn't in the list (the phone's own) as Android names it. */
    static String name(String tag) {
        Locale l = Locale.forLanguageTag(tag).stripExtensions();
        boolean known = false; // (then its country is what tells it apart: "English (United Kingdom)")
        for (String[] o : ALL) {
            if (o[0].equals(l.toLanguageTag())) return o[1];
            known |= o[0].startsWith(l.getLanguage() + "-");
        }
        String name = known ? l.getDisplayName(l) : l.getDisplayLanguage(l);
        return name.isEmpty() ? tag : name.substring(0, 1).toUpperCase(l) + name.substring(1);
    }

    /**
     * The languages to choose from: first the phone's own (also after the user picked others, so it can be picked
     * again), then others of the user's (chosen, comma-separated) that aren't in the list.
     */
    static String[][] offered(String chosen, String phone) {
        List<String> more = new ArrayList<>();
        List<String> mine = Arrays.asList(chosen.split(","));
        if (!listed(phone) && (mine.contains(phone) || !sameAsListed(phone))) more.add(phone);
        for (String tag : mine) if (!listed(tag) && !more.contains(tag)) more.add(tag);
        List<String[]> all = new ArrayList<>();
        for (String tag : more) all.add(new String[]{tag, name(tag)});
        all.addAll(Arrays.asList(ALL));
        return all.toArray(new String[0][]);
    }

    /** The code Claude Code's dictation has for a language: a Norwegian phone says nb-NO (or nn-NO), Claude knows "no". */
    static String claudeCode(String tag) {
        String l = tag.split("-")[0].toLowerCase(Locale.ROOT);
        return l.equals("nb") || l.equals("nn") ? "no" : l;
    }

    private static boolean listed(String tag) {
        for (String[] l : ALL) if (l[0].equals(tag)) return true;
        return false;
    }

    /** The list has it under a shorter tag: a Chinese phone says zh-Hans-CN. */
    private static boolean sameAsListed(String tag) {
        Locale l = Locale.forLanguageTag(tag);
        for (String[] o : ALL) {
            Locale x = Locale.forLanguageTag(o[0]);
            if (x.getLanguage().equals(l.getLanguage()) && x.getCountry().equals(l.getCountry())) return true;
        }
        return l.getLanguage().isEmpty();
    }
}
