package app.buddy.assistant;

/** Cases for EndOfSpeech and ClaudePrompt (issue #118), and the composer mic's rules (MicRules). Run by tools/voice-test.sh; exits 1 when one fails. */
public final class VoiceTest {
    private static int failed, n;
    private static final int FRAME_MS = 40;

    /**
     * When listening ends (ms from its start), for a recording described as (seconds, level) stretches at one level
     * every 40 ms; -1 when it's still listening at the end.
     */
    private static long endsAt(long pauseMs, double[][] parts) {
        EndOfSpeech e = new EndOfSpeech(pauseMs, 0);
        long now = 0;
        for (double[] part : parts) {
            int frames = (int) Math.round(part[0] * 1000 / FRAME_MS);
            for (int i = 0; i < frames; i++) {
                now += FRAME_MS;
                if (e.feed((float) part[1], now)) return now;
            }
        }
        return -1;
    }

    /**
     * The same as ClaudeDictation has it: only a noise left ends it too, words(t) being when the last words came by t
     * (0: none yet).
     */
    private static long endsWithWords(long pauseMs, double[][] parts, java.util.function.LongUnaryOperator words) {
        EndOfSpeech e = new EndOfSpeech(pauseMs, 0);
        long now = 0;
        for (double[] part : parts) {
            int frames = (int) Math.round(part[0] * 1000 / FRAME_MS);
            for (int i = 0; i < frames; i++) {
                now += FRAME_MS;
                // (part[2]: how far the level goes up and down, as talking does)
                float v = (float) (part[1] + (part.length > 2 ? part[2] * Math.sin(i * 0.9) : 0));
                long at = words.applyAsLong(now);
                if (e.feed(v, now) || at > 0 && e.noiseLeft(at, now)) return now;
            }
        }
        return -1;
    }

    private static void near(String what, long got, long want) {
        n++;
        if (Math.abs(got - want) <= 3 * FRAME_MS) return;
        failed++;
        System.out.println("FAIL " + what + ": ended at " + got + " ms, expected about " + want);
    }

    private static void same(String what, String got, String want) {
        n++;
        if (want.equals(got)) return;
        failed++;
        System.out.println("FAIL " + what + ": \"" + got + "\", expected \"" + want + "\"");
    }

    private static void yes(String what, boolean ok) {
        n++;
        if (ok) return;
        failed++;
        System.out.println("FAIL " + what);
    }

    private static void near1(String what, float got, float want) {
        n++;
        if (Math.abs(got - want) <= 0.01f) return;
        failed++;
        System.out.println("FAIL " + what + ": " + got + ", expected " + want);
    }

    private static String screen(String... promptLines) {
        StringBuilder sb = new StringBuilder(" Claude Code\n\n────────────────────\n");
        for (String l : promptLines) sb.append(l).append('\n');
        return sb.append("────────────────────\n  listening…\n").toString();
    }

    /** All that was heard after these texts from the phone's recognizer, each so many ms after the one before. */
    private static String heard(Object... textsAndGaps) {
        HeardWords h = new HeardWords();
        long now = 5000;
        String all = "";
        for (int i = 0; i < textsAndGaps.length; i += 2) {
            now += (Integer) textsAndGaps[i + 1];
            all = h.hear((String) textsAndGaps[i], now);
        }
        return all;
    }

    private static void heardWords() {
        String team = "start a team of 3 agents to get the current population of France Germany";
        same("words before a pause stay", heard("start", 0, "start a team", 300, team, 900, "and", 1500, "and Netherlands", 300,
                "and Netherlands", 700), team + " and Netherlands");
        same("a next part that comes at once", heard(team, 0, "and Netherlands", 100), team + " and Netherlands");
        same("only a final after the pause", heard("open the settings", 0, "turn on the light", 1400),
                "open the settings turn on the light");
        same("three parts", heard("first buy the milk", 0, "then", 1500, "then call Anna", 300, "and write it down", 1500),
                "first buy the milk then call Anna and write it down");
        same("a longer text replaces the shorter", heard("what", 0, "what is", 200, "what is the time", 200), "what is the time");
        same("a correction isn't said twice", heard("recognize beach on my phone", 0, "Recognise speech on my phone.", 200),
                "Recognise speech on my phone.");
        same("a quick first guess is replaced", heard("for", 0, "4 agents", 200), "4 agents");
        same("a first word that grows", heard("Nether", 0, "Netherlands", 1200), "Netherlands");
        same("a short part, a pause, the next", heard("hello", 0, "write a poem", 1600), "hello write a poem");
        same("the next part begins with the same word", heard("start a team of three agents for me", 0, "start", 1500, "start now", 200),
                "start a team of three agents for me start now");
        same("a final with the whole speech", heard("open the settings", 0, "turn on the light", 1500,
                "Open the settings. Turn on the light.", 300), "Open the settings. Turn on the light.");
        same("empty texts change nothing", heard("open the settings", 0, "", 500, null, 500, "  ", 500), "open the settings");
        same("nothing heard", heard("", 0), "");
        same("Japanese", heard("\u4eca\u65e5\u306e\u5929\u6c17\u306f", 0, "\u660e\u65e5\u3082", 1500),
                "\u4eca\u65e5\u306e\u5929\u6c17\u306f\u660e\u65e5\u3082");
        same("Arabic", heard("\u0627\u0641\u062a\u062d \u0627\u0644\u0628\u0627\u0628 \u0627\u0644\u0622\u0646", 0,
                "\u0645\u0646 \u0641\u0636\u0644\u0643", 1500),
                "\u0627\u0641\u062a\u062d \u0627\u0644\u0628\u0627\u0628 \u0627\u0644\u0622\u0646 \u0645\u0646 \u0641\u0636\u0644\u0643");
    }

    /** "Stops after a pause of" on Off: only the user ends it, but not one that nobody speaks in or that was forgotten. */
    private static void pauseOff() {
        double quiet = 0.05, speech = 0.6;
        long off = EndOfSpeech.OFF;
        yes("Off: 60 s of silence after speech", endsAt(off, new double[][]{{0.5, quiet}, {2, speech}, {60, quiet}}) < 0);
        near("Off: nothing said", endsAt(off, new double[][]{{60, quiet}}), 8000);
        near("Off: a knock, then nothing said", endsAt(off, new double[][]{{0.2, quiet}, {0.04, 0.30}, {20, quiet}}), 8000);
        near("Off: forgotten", endsAt(off, new double[][]{{0.5, quiet}, {2, speech}, {400, quiet}}), 2500 + 300_000);
        near("Off: said more, then forgotten", endsAt(off, new double[][]{{0.5, quiet}, {2, speech}, {200, quiet}, {2, speech},
                {400, quiet}}), 204_500 + 300_000);
        yes("Off: a steady noise", endsWithWords(off, new double[][]{{0.5, quiet}, {2, speech, 0.25}, {60, 0.35, 0.03}},
                t -> t < 1000 ? 0 : Math.min(t, 3500)) < 0);
        EndOfSpeech e = new EndOfSpeech(off, 0);
        e.feed(0.05f, 40);
        e.words(5000); // a voice too quiet for the level
        yes("Off: noise left never", !e.noiseLeft(1, 600_000));
        yes("Off: words count as said", !e.forgotten(9000) && !e.forgotten(304_000) && e.forgotten(305_000));
        e = new EndOfSpeech(off, 0); // an engine that gives no levels
        yes("Off: no levels at all", !e.forgotten(9000) && e.forgotten(300_000));
        e = new EndOfSpeech(0, 0);
        e.feed(0.05f, 40);
        yes("Auto is never forgotten: its own rules end it", !e.forgotten(900_000));

        // the phone's recognizer ends at each pause and starts again
        PhoneParts p = new PhoneParts();
        p.begin(0);
        same("first run, as it comes", p.partial("open the"), "open the");
        same("a pause", p.words("open the settings", true).name(), "AGAIN");
        p.begin(3000);
        same("a silent run", p.none(true, true, 8000).name(), "AGAIN");
        p.begin(8000);
        same("both runs", p.partial("turn on"), "open the settings turn on");
        same("the user taps", p.words("turn on the light", false).name(), "SEND");
        same("one message", p.all(), "open the settings turn on the light");
        p = new PhoneParts();
        p.begin(0);
        same("nothing heard at all", p.none(true, true, 5000).name(), "NOTHING");
        p.words("hello", true);
        p.begin(5000);
        same("tapped in the silence after the words", p.none(true, false, 7000).name(), "SEND");
        p = new PhoneParts();
        p.words("hello", true);
        PhoneParts.Next next = PhoneParts.Next.AGAIN;
        int runs = 0;
        for (; next == PhoneParts.Next.AGAIN && runs < 100; runs++) {
            p.begin(runs * 100);
            next = p.none(false, true, runs * 100 + 50);
        }
        same("a recognizer that keeps failing: the words stay, unsent", next + " " + runs, "DRAFT 6");
        p = new PhoneParts();
        p.words("hello", true);
        p.partial("there");
        same("failed after the tap", p.none(false, false, 100) + " " + p.all(), "DRAFT hello there");
    }

    private static void languages() {
        java.util.Set<String> tags = new java.util.HashSet<>(), names = new java.util.HashSet<>();
        for (String[] l : SpokenLanguages.ALL) {
            same("tag " + l[0], java.util.Locale.forLanguageTag(l[0]).toLanguageTag(), l[0]);
            yes("once: " + l[0], tags.add(l[0]));
            yes("a name of its own: " + l[0], !l[1].trim().isEmpty() && names.add(l[1]));
            same("name of " + l[0], SpokenLanguages.name(l[0]), l[1]);
        }
        yes("Sinhala on an English phone (#222)",
                java.util.Arrays.stream(SpokenLanguages.offered("en-US", "en-US")).anyMatch(l -> l[0].equals("si-LK")));
        same("Norwegian, as Claude knows it", SpokenLanguages.claudeCode("nb-NO") + " " + SpokenLanguages.claudeCode("nn-NO"), "no no");
        same("the others by their own code", SpokenLanguages.claudeCode("pt-BR") + " " + SpokenLanguages.claudeCode("fil-PH"), "pt fil");
        yes("a name, not a code", !SpokenLanguages.name("sv-SE").isEmpty() && !SpokenLanguages.name("sv-SE").equals("sv-SE"));
        yes("its country tells it apart", !SpokenLanguages.name("en-GB").equals("English"));
        int all = SpokenLanguages.ALL.length;
        String[][] o = SpokenLanguages.offered("fr-FR", "sv-SE");
        yes("the phone's own first, also when another is chosen", o.length == all + 1 && o[0][0].equals("sv-SE"));
        o = SpokenLanguages.offered("en-GB,sv-SE", "sv-SE");
        yes("then the user's others", o.length == all + 2 && o[0][0].equals("sv-SE") && o[1][0].equals("en-GB"));
        yes("nothing twice", SpokenLanguages.offered("fr-FR", "de-DE").length == all);
        yes("a Chinese phone's tag isn't a second Chinese", SpokenLanguages.offered("fr-FR", "zh-Hans-CN").length == all);
        yes("but stays while it is chosen", SpokenLanguages.offered("zh-Hans-CN", "zh-Hans-CN").length == all + 1);
    }

    private static void keepsWords() {
        yes("Off, an error after words: kept", MicRules.keepsWords(true, "No network", "a long talk"));
        yes("not when cancelled", !MicRules.keepsWords(true, null, "a long talk"));
        yes("nothing heard: the error alone", !MicRules.keepsWords(true, "No network", " "));
        yes("with a pause that ends it, as before", !MicRules.keepsWords(false, "No network", "one sentence"));
    }

    private static void micServer() {
        yes("failed while wanted: opens again", MicRules.opensAgain(true, false, 1, 1));
        yes("not after stop or release", !MicRules.opensAgain(false, false, 1, 1));
        yes("not beside one that is open", !MicRules.opensAgain(true, true, 1, 1));
        yes("not for an earlier start", !MicRules.opensAgain(true, false, 1, 2));
    }

    public static void main(String[] a) {
        heardWords();
        pauseOff();
        languages();
        micServer();
        keepsWords();
        double quiet = 0.05, speech = 0.6;

        // the pause is the chosen one: 3 s, 1 s, and 1.8 s on Auto
        near("3 s pause", endsAt(3000, new double[][]{{0.5, quiet}, {2, speech}, {10, quiet}}), 2500 + 3000);
        near("1 s pause", endsAt(1000, new double[][]{{0.5, quiet}, {2, speech}, {10, quiet}}), 2500 + 1000);
        near("Auto", endsAt(0, new double[][]{{0.5, quiet}, {2, speech}, {10, quiet}}), 2500 + 1800);
        // a 2 s breath in mid-sentence doesn't end a 3 s pause
        near("mid-sentence pause", endsAt(3000, new double[][]{{0.5, quiet}, {2, speech}, {2, quiet}, {2, speech}, {10, quiet}}),
                6500 + 3000);

        // one loud level at 0.2 s (a knock, a click) isn't speech: nothing said, so it waits the 8 s out
        near("knock, then nothing said", endsAt(3000, new double[][]{{0.2, quiet}, {0.04, 0.30}, {20, quiet}}), 8000);
        near("knock on Auto", endsAt(0, new double[][]{{0.2, quiet}, {0.04, 0.30}, {20, quiet}}), 8000);
        // ... nor does it start the pause before the user speaks: 5 s of thinking, then a sentence
        near("knock, then speech after 5 s", endsAt(3000, new double[][]{{0.2, quiet}, {0.04, 0.30}, {5, quiet}, {2, speech}, {10, quiet}}),
                7240 + 3000);
        // a knock that falls across two levels
        near("knock across two levels", endsAt(3000, new double[][]{{0.2, quiet}, {0.08, 0.30}, {20, quiet}}), 8000);
        // three loud levels in a row are speech
        near("a short word", endsAt(1000, new double[][]{{0.5, quiet}, {0.12, speech}, {10, quiet}}), 620 + 1000);
        // with noise around, speech over it still ends at the pause
        near("noise around", endsAt(2000, new double[][]{{1, 0.35}, {2, 0.75}, {10, 0.35}}), 3000 + 2000);

        // a noise that begins while the user talks, the last words 1 s after them: by the level alone it ends 9 s after the talking
        double[][] fan = {{0.5, quiet}, {2, speech, 0.25}, {30, 0.35, 0.03}};
        near("a noise after the words", endsWithWords(0, fan, t -> t < 1000 ? 0 : Math.min(t, 3500)), 3500 + 3000);
        near("a noise after the words, 5 s pause", endsWithWords(5000, fan, t -> t < 1000 ? 0 : Math.min(t, 3500)), 3500 + 5000);
        long level = endsWithWords(0, fan, t -> 0);
        yes("a noise, no words: the level alone, " + level + " ms", level > 10000);
        yes("a noise, words still coming: it goes on", endsWithWords(0, new double[][]{{0.5, quiet}, {9, 0.4, 0.03}}, t -> t) < 0);
        // talking on while no words come (a slow network) isn't cut off, nor is a talker the noise is under
        yes("words that come late", endsWithWords(0, new double[][]{{0.5, quiet}, {20, speech, 0.25}}, t -> t < 1000 ? 0 : 1000) < 0);
        yes("words that come late, with noise", endsWithWords(0, new double[][]{{0.5, quiet}, {20, 0.55, 0.12}}, t -> t < 1000 ? 0 : 1000) < 0);

        // Claude Code's prompt: the loudness mark it draws at the cursor while recording is not a word
        same("only the mark", ClaudePrompt.text(screen("❯ ▁")), "");
        same("a loud mark", ClaudePrompt.text(screen("❯ █")), "");
        same("words and the mark", ClaudePrompt.text(screen("❯ check the weather▃")), "check the weather");
        same("the same words, another mark", ClaudePrompt.text(screen("❯ check the weather ▇")), "check the weather");
        same("words on two lines", ClaudePrompt.text(screen("❯ check the weather in", "  Rome tomorrow▂")), "check the weather in Rome tomorrow");
        same("words alone", ClaudePrompt.text(screen("❯ check the weather")), "check the weather");
        same("empty prompt", ClaudePrompt.text(screen("❯ ")), "");
        same("no prompt", ClaudePrompt.text("starting…\n"), "");
        same("status line", ClaudePrompt.text(screen("❯ keep holding…")), "");
        // a long text scrolls the box, its ❯ line hidden: the command above isn't the words (#122)
        same("long text, box scrolled", ClaudePrompt.text(" Claude Code\n\n❯ /voice hold\n  ⎿  Turned on voice mode (hold).\n\n"
                + "─── ↑ 1 more ───────\n  of the weather in\n  Rome tomorrow\n────────────────────\n  listening…\n"),
                "of the weather in Rome tomorrow");
        same("the command above, box below", ClaudePrompt.text(" Claude Code\n\n❯ /voice hold\n  ⎿  Turned on voice mode (hold).\n\n"
                + "────────────────────\n❯ check the weather\n────────────────────\n  listening…\n"), "check the weather");

        // the key is held once Claude Code says voice mode is on: no sooner than 1.5 s, no later than 6 s
        String sent = " Claude Code\n\n❯ /voice hold\n", box = "────────────────────\n❯ \n────────────────────\n  ? for shortcuts\n";
        String on1 = sent + "  ⎿  Turned on voice mode (hold).\n\n" + box;
        yes("no answer yet, 1.5 s", ClaudePrompt.voiceStarting(sent + box, 1500));
        yes("no answer yet, 5.9 s", ClaudePrompt.voiceStarting(sent + box, 5900));
        yes("never an answer", !ClaudePrompt.voiceStarting(sent + box, 6000));
        yes("voice mode on", !ClaudePrompt.voiceStarting(on1, 1500));
        yes("voice mode on at once", ClaudePrompt.voiceStarting(on1, 300));
        yes("the hint about the key", !ClaudePrompt.voiceStarting(sent + box + "  Hold space to record\n", 3000));
        yes("the command itself is no answer", !ClaudePrompt.voiceOn("❯ /voice hold\n"));
        yes("nor are words in the box", !ClaudePrompt.voiceOn("──────\n❯ I turned on voice mode\n──────\n"));

        // the manual mic (MicRules): the phone's recognizer started again on silence, however long the user thinks...
        MicRules.Retries r = new MicRules.Retries();
        boolean on = true;
        for (int i = 0; i < 40 && on; i++) on = r.again(true, 5000);
        yes("40 silent runs in a row go on", on);
        // ... but runs that fail (an error, or ending at once) end it, the 6th in a row (it then pauses)
        r.reset();
        int runs = 0;
        while (r.again(false, 4000) && runs < 100) runs++;
        same("errors in a row before giving up", String.valueOf(runs), "5");
        r.reset();
        runs = 0;
        while (r.again(true, 200) && runs < 100) runs++; // "no match" at once, over and over: a failure too
        same("instant no-match runs before giving up", String.valueOf(runs), "5");
        // a long silent run (or words: reset) between failures starts the count over
        r.reset();
        for (int i = 0; i < 4; i++) r.again(false, 300);
        r.again(true, 6000);
        on = true;
        for (int i = 0; i < 5; i++) on &= r.again(false, 300);
        yes("failures counted again after a real run", on);
        yes("the next one gives up", !r.again(false, 300));

        // a recording by hand pauses after 15 minutes, not before; none started: never
        yes("14:59 goes on", !MicRules.tooLong(1000, 1000 + 15 * 60_000L - 1000));
        yes("15:00 pauses", MicRules.tooLong(1000, 1000 + 15 * 60_000L));
        yes("no recording", !MicRules.tooLong(0, 99 * 60_000L));
        // one capture's audio is bounded: past the 15 minutes, under 31 MB
        yes("capture bound past the limit", MicRules.CAPTURE_MAX_BYTES > MicRules.HELD_MAX_MS / 1000 * MicRules.BYTES_PER_SECOND);
        yes("capture bound under 31 MB", MicRules.CAPTURE_MAX_BYTES < 31_000_000L);

        // Send: let go of the held mic with nothing said, the typed text stays unsent; the bar's Send sends it
        yes("let go, nothing said, text typed: kept", !MicRules.sends(true, "hello there", "hello there", false));
        yes("let go, nothing said, with attachments: kept", !MicRules.sends(true, "", "", true));
        yes("let go, words dictated after the text: sent", MicRules.sends(true, "hello there how are you", "hello there", false));
        yes("let go, words into an empty box: sent", MicRules.sends(true, "call me", "", false));
        yes("bar's Send, typed text only: sent", MicRules.sends(false, "hello there", "hello there", false));
        yes("bar's Send, attachments only: sent", MicRules.sends(false, "", "", true));
        yes("bar's Send, nothing at all: not sent", !MicRules.sends(false, "  ", "", false));

        // slide to cancel: left in a left-to-right layout, right in Arabic (the mic at the left edge)
        near1("LTR slid left 55 of 110", MicRules.towardCancel(500, 445, 110, false), 0.5f);
        near1("LTR slid right: nothing", MicRules.towardCancel(500, 560, 110, false), 0f);
        near1("RTL slid right 110 of 110", MicRules.towardCancel(100, 210, 110, true), 1f);
        near1("RTL slid left: nothing", MicRules.towardCancel(100, 40, 110, true), 0f);
        near1("RTL past the end", MicRules.towardCancel(100, 400, 110, true), 1f);

        // the mic's and Send's symbol reads on every accent, in both themes (4.5:1 at least)
        int[] accents = {0xFFD97757, 0xFF4F8BFF, 0xFF3FB98A, 0xFF9A7CFF, 0xFFE5678F, 0xFFE0A43A};
        String[] names = {"Coral", "Ocean", "Mint", "Violet", "Rose", "Amber"};
        for (int i = 0; i < accents.length; i++) {
            for (boolean dark : new boolean[]{false, true}) {
                double c = MicRules.contrast(MicRules.symbolOn(accents[i], dark), accents[i]);
                yes(names[i] + (dark ? " dark" : " light") + " contrast " + String.format(java.util.Locale.ROOT, "%.2f", c), c >= 4.5);
            }
        }
        // white where it reads (a dark accent, say from the wallpaper), as the design wants in the light theme
        same("white on a dark accent", Integer.toHexString(MicRules.symbolOn(0xFF1F4E99, false)), "ffffffff");
        same("black on Mint, dark theme", Integer.toHexString(MicRules.symbolOn(0xFF3FB98A, true)), "ff000000");
        // the measured ratio of white on Mint (the light theme's failure before)
        near1("white on Mint", (float) MicRules.contrast(0xFFFFFFFF, 0xFF3FB98A), 2.47f);

        System.out.println(n + " cases, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
